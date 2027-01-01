package io.github.theword.queqiao.core.utils;

import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.constant.WebsocketConstantMessage;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.websocket.ConnectionAnnouncements;
import io.github.theword.queqiao.core.websocket.ReconnectPolicy;
import io.github.theword.queqiao.core.websocket.WebSocketUrlNormalizer;
import io.github.theword.queqiao.core.websocket.WsClient;
import io.github.theword.queqiao.core.websocket.WsServer;
import com.google.gson.Gson;
import org.slf4j.Logger;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * WebSocket 生命周期管理器，独占共享重连调度器。Client 拥有重连任务与代次；底层连接由 Java-WebSocket 管理。仅永久 stop 销毁调度器，暂停和重启保留。
 *
 * @since 0.6.11
 */
public class WebsocketManager {

    /** 重连调度器核心线程数。使用两个 worker，避免单个阻塞重连拖住全部客户端。 */
    private static final int RECONNECT_SCHEDULER_CORE_POOL_SIZE = 2;

    /** 正常关闭使用的关闭码 */
    private static final int CLOSE_CODE_NORMAL = 1000;

    /** 重连调度器线程名前缀 */
    private static final String RECONNECT_THREAD_NAME_PREFIX = "QueQiao-WebSocket-Reconnect-";

    /** 首次等待 selector 线程退出的预算（毫秒），避免无限 join；超时后 stopBounded 另有中断宽限时间。 */
    private static final int SERVER_STOP_JOIN_TIMEOUT_MILLIS = 1_000;

    private final Object lifecycleLock = new Object();
    private final List<WsClient> wsClientList;
    private volatile WsServer wsServer;
    private final Logger logger;
    private final Gson gson;

    /** Runtime 注入并由所有 Client 与 Server 共用的协议分发入口。 */
    private final HandleProtocolMessage handleProtocolMessage;

    /** 当前 Config 引用；restart 可替换，volatile 保证跨线程可见。 */
    private volatile Config config;

    /**
     * Runtime 作用域辅助能力，由 QueQiaoRuntime 注入
     *
     * <p>本类与 {@link WsClient} 的 debug 日志统一通过它输出，
     * 不再依赖任何静态全局状态。
     */
    private final RuntimeUtils utils;

    /** 共享重连调度器：本 Manager 独占持有，Client 只使用不销毁 */
    private final ScheduledThreadPoolExecutor reconnectScheduler;

    // 隔离重连与声明。队列满时拒绝，不在握手线程执行。端点只持有创建时的投递器。
    private final ThreadPoolExecutor noticeExecutor;
    private final Supplier<String> capabilityNotice;
    private ConnectionAnnouncements announcements;

    /** 是否已启动（保证 {@link #start()} 幂等） */
    private boolean started = false;

    /** 是否已永久销毁（保证 {@link #stop(int, String)} 幂等） */
    private boolean destroyed = false;

    /**
     * 连接关闭监听器
     *
     * <p>由 Runtime 注入，用于清理连接级状态（如动态命令）。只通知连接标识，
     * 不向上抛出任何异常。
     */
    private volatile Consumer<String> connectionCloseListener;

    /** 停止/重启期间暂缓关闭通知；由 deferredConnectionCloseIds 监视器保护。 */
    private boolean deferConnectionCloseNotifications = false;

    /** 暂缓期间的连接关闭标识队列 */
    private final java.util.concurrent.ConcurrentLinkedQueue<String> deferredConnectionCloseIds =
            new java.util.concurrent.ConcurrentLinkedQueue<>();

    /**
     * 设置连接关闭监听器
     *
     * @param listener 监听器，可为 null
     */
    public void setConnectionCloseListener(Consumer<String> listener) {
        this.connectionCloseListener = listener;
    }

    private void notifyConnectionClosed(String connectionId) {
        if (connectionId == null) {
            return;
        }
        synchronized (deferredConnectionCloseIds) {
            if (deferConnectionCloseNotifications) {
                deferredConnectionCloseIds.add(connectionId);
                return;
            }
        }
        invokeConnectionCloseListener(connectionId);
    }

    private void invokeConnectionCloseListener(String connectionId) {
        Consumer<String> listener = this.connectionCloseListener;
        if (listener == null) {
            return;
        }
        try {
            listener.accept(connectionId);
        } catch (RuntimeException e) {
            this.logger.warn("处理连接关闭回调失败：{}", e.getMessage());
        }
    }

    /** 停止连接前暂缓关闭通知 */
    private void beginDeferConnectionCloseNotifications() {
        synchronized (deferredConnectionCloseIds) {
            deferConnectionCloseNotifications = true;
        }
    }

    /** 每个连接有独立归属；队列判空与恢复直发必须原子完成，回调在锁外执行。 */
    private void drainDeferredConnectionCloseNotifications() {
        while (true) {
            String connectionId;
            synchronized (deferredConnectionCloseIds) {
                connectionId = deferredConnectionCloseIds.poll();
                if (connectionId == null) {
                    deferConnectionCloseNotifications = false;
                    return;
                }
            }
            invokeConnectionCloseListener(connectionId);
        }
    }

    /**
     * 构造 WebSocket 生命周期管理器
     *
     * @param logger                          日志实现
     * @param gson                            Gson 实例
     * @param handleProtocolMessage           协议分发入口（由 QueQiaoRuntime 创建并注入）
     * @param config                          配置快照（由 QueQiaoRuntime 注入）
     * @param utils                           Runtime 作用域辅助能力（由 QueQiaoRuntime 注入）
     */
    public WebsocketManager(
                    Logger logger,
                    Gson gson,
                    HandleProtocolMessage handleProtocolMessage,
                    Config config,
                    RuntimeUtils utils) {
        this(logger, gson, handleProtocolMessage, config, utils, null);
    }

    /** Runtime 可提供连接级能力通知。未提供时沿用旧的静默握手。 */
    public WebsocketManager(Logger logger, Gson gson, HandleProtocolMessage handleProtocolMessage,
                            Config config, RuntimeUtils utils, Supplier<String> capabilityNotice) {
        this.logger = logger;
        this.gson = gson;
        this.utils = Objects.requireNonNull(utils, "utils");
        // 装配时检查必需依赖。
        this.handleProtocolMessage = Objects.requireNonNull(handleProtocolMessage, "handleProtocolMessage");
        this.config = Objects.requireNonNull(config, "config");
        this.wsClientList = new ArrayList<>();
        this.reconnectScheduler = createReconnectScheduler();
        this.capabilityNotice = capabilityNotice;
        this.noticeExecutor = capabilityNotice == null ? null : new ThreadPoolExecutor(
                0, 1, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(128), runnable -> {
                    Thread thread = new Thread(runnable, "QueQiao-WebSocket-Capabilities");
                    thread.setDaemon(true);
                    return thread;
                });
        this.announcements = newAnnouncements();
    }

    private ConnectionAnnouncements newAnnouncements() {
        return noticeExecutor == null ? null : new ConnectionAnnouncements(noticeExecutor, capabilityNotice, logger);
    }

    private void invalidateAnnouncements() {
        if (announcements != null) {
            announcements.invalidate();
        }
    }

    /**
     * 获取共享重连调度器
     *
     * <p>包级可见：仅供同包测试断言其生命周期（已关闭 / 未关闭），
     * 避免测试使用反射读取私有字段。生产代码不应调用。
     *
     * @return 共享重连调度器
     */
    ScheduledThreadPoolExecutor reconnectSchedulerForTest() {
        return this.reconnectScheduler;
    }

    /**
     * 创建共享重连调度器
     *
     * @return 已配置好的调度器
     */
    private static ScheduledThreadPoolExecutor createReconnectScheduler() {
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(
                RECONNECT_SCHEDULER_CORE_POOL_SIZE, new ReconnectThreadFactory());
        // 取消的任务立即从延迟队列移除，避免已取消任务继续占位
        executor.setRemoveOnCancelPolicy(true);
        // 关闭时不再执行已排队的延迟任务
        executor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return executor;
    }

    public List<WsClient> getWsClientList() {
        synchronized (lifecycleLock) {
            return new ArrayList<>(wsClientList);
        }
    }

    public WsServer getWsServer() {
        synchronized (lifecycleLock) {
            return wsServer;
        }
    }

    /**
     * 启动所有 endpoint
     *
     * <p>每个 URL 独立启动：单个 endpoint 失败不得阻断其它 endpoint。
     *
     */
    private void startClients(List<String> messages) {
        messages.add(WebsocketConstantMessage.Client.LAUNCHING);

        WebSocketUrlNormalizer.Result normalized =
                WebSocketUrlNormalizer.normalize(this.config.get(ConfigKeys.WebSocketClient.URL_LIST));

        for (String rejectedUrl : normalized.getRejected()) {
            this.logger.warn("WebSocket URL scheme 不受支持（仅支持 ws:// 与 wss://），已跳过：{}", rejectedUrl);
            messages.add(buildUriErrorMessage(rejectedUrl));
        }

        ReconnectPolicy reconnectPolicy = new ReconnectPolicy(
                this.config.get(ConfigKeys.WebSocketClient.RECONNECT_INTERVAL),
                this.config.get(ConfigKeys.WebSocketClient.RECONNECT_MAX_TIMES));
        if (!reconnectPolicy.isAutoReconnectEnabled()) {
            this.logger.warn("WebSocket 自动重连未启用（reconnect_max_times <= 0），连接断开后不会自动重连");
        }

        for (String websocketUrl : normalized.getAccepted()) {
            startClient(websocketUrl, reconnectPolicy, messages);
        }
    }

    /**
     * 启动单个 endpoint
     *
     * @param websocketUrl    已归一化的 URL
     * @param reconnectPolicy 退避策略
     */
    private void startClient(String websocketUrl, ReconnectPolicy reconnectPolicy, List<String> messages) {
        WsClient wsClient = null;
        try {
            URI uri = new URI(websocketUrl);
            wsClient = new WsClient(
                    uri,
                    this.logger,
                    this.reconnectScheduler,
                    reconnectPolicy,
                    this.handleProtocolMessage,
                    this.config.get(ConfigKeys.SERVER_NAME),
                    this.config.get(ConfigKeys.ACCESS_TOKEN),
                    this.config.get(ConfigKeys.ENABLE),
                    this.utils,
                    announcements
            );
            wsClient.setConnectionCloseListener(this::notifyConnectionClosed);
            // 先纳入管理列表：保证 connect() 同步抛异常时该实例仍能被回收，Manager 始终拥有 Client 生命周期
            this.wsClientList.add(wsClient);
            wsClient.connect();
        } catch (URISyntaxException e) {
            discardFailedClient(wsClient);
            this.logger.warn("WebSocket URL 格式错误，无法连接：{}", WebSocketUrlNormalizer.sanitizeForLog(websocketUrl));
            messages.add(buildUriErrorMessage(websocketUrl));
        } catch (RuntimeException e) {
            discardFailedClient(wsClient);
            this.logger.warn(
                    "WebSocket 客户端启动失败，url={}，error={}", WebSocketUrlNormalizer.sanitizeForLog(websocketUrl), e.getMessage());
            messages.add(buildUriErrorMessage(websocketUrl));
        }
    }

    /**
     * 回收启动失败的 Client
     *
     * @param wsClient 可能为 null
     */
    private void discardFailedClient(WsClient wsClient) {
        if (wsClient == null) {
            return;
        }
        this.wsClientList.remove(wsClient);
        try {
            wsClient.stopWithoutReconnect(CLOSE_CODE_NORMAL, WebsocketConstantMessage.CLOSE_BY_RELOAD);
        } catch (RuntimeException e) {
            utils.debugLog("清理启动失败的 WebSocket 客户端时出现异常：{}", e.getMessage());
        }
    }

    /**
     * 构造 URL 错误提示（遮蔽 query 与 userinfo）
     *
     * @param websocketUrl 原始 URL
     * @return 可直接返回给命令执行者的文本
     */
    private static String buildUriErrorMessage(String websocketUrl) {
        String sanitizedUrl = WebSocketUrlNormalizer.sanitizeForLog(websocketUrl);
        return Tool.format(WebsocketConstantMessage.Client.URI_SYNTAX_ERROR, sanitizedUrl);
    }

    /**
     * 停止全部 Client 并禁止重连，保留共享调度器。reason 为直接发送的纯文本关闭原因。
     *
     * @param code            关闭码
     * @param reason          关闭原因（纯文本，不作为格式模板使用）
     */
    private void stopClients(int code, String reason, List<String> messages) {
        for (WsClient wsClient : wsClientList) {
            stopClient(wsClient, code, reason, messages);
        }
        wsClientList.clear();
        messages.add(WebsocketConstantMessage.Client.CLEAR_WEBSOCKET_CLIENT_LIST);
    }

    private static void stopClient(WsClient client, int code, String reason, List<String> messages) {
        client.stopWithoutReconnect(code, reason);
        messages.add(Tool.format(WebsocketConstantMessage.Client.CLOSING_CONNECTION, client.getURI(), code, reason));
    }

    /** 先停止旧 Client，再按新配置逐个尝试启动，失败记录日志且不回滚旧配置；启动不等于已握手。 */
    private void restartClients(List<String> messages) {
        messages.add(WebsocketConstantMessage.Client.RELOADING);
        stopClients(CLOSE_CODE_NORMAL, WebsocketConstantMessage.CLOSE_BY_RELOAD, messages);
        if (this.config.get(ConfigKeys.WebSocketClient.ENABLE)) {
            startClients(messages);
        }
        messages.add(WebsocketConstantMessage.Client.RELOADED);
    }

    private void startServer(List<String> messages) {
        WsServer server = new WsServer(
                new InetSocketAddress(
                        this.config.get(ConfigKeys.WebSocket.HOST),
                        this.config.get(ConfigKeys.WebSocket.PORT)
                ),
                logger,
                handleProtocolMessage,
                this.config.get(ConfigKeys.SERVER_NAME),
                this.config.get(ConfigKeys.ACCESS_TOKEN),
                this.config.get(ConfigKeys.ENABLE),
                this::onServerFailure,
                announcements
        );
        wsServer = server;
        server.setConnectionCloseListener(this::notifyConnectionClosed);
        server.start();
        messages.add(Tool.format(
                        WebsocketConstantMessage.Server.SERVER_STARTING,
                        this.config.get(ConfigKeys.WebSocket.HOST),
                        this.config.get(ConfigKeys.WebSocket.PORT)
                )
        );
    }

    /**
     * 服务端级异常只记录，不摘除引用；异常并不证明 selector 已退出或端口已释放。
     *
     * @param failedServer 报告异常的服务端实例
     */
    private void onServerFailure(WsServer failedServer) {
        utils.debugLog("WebSocket Server 报告服务端级异常，保留实例引用等待停止确认：{}:{}",
                failedServer.getAddress().getHostString(), failedServer.getPort());
    }

    /**
     * 有界等待并尝试中断 selector。仅确认线程退出后清除 Server 引用，否则保留供后续停止。
     *
     * @param messages 进度消息收集器
     * @param reason   关闭原因
     * @return true 表示没有 Server，或已确认 selector 线程退出（端口已释放）；
     * false 表示已中断但仍未确认线程退出，<b>引用被保留</b>，端口可能仍在监听
     */
    private boolean stopServer(List<String> messages, String reason) {
        WsServer current = wsServer;
        if (current == null) {
            return true;
        }
        boolean terminated = current.stopBounded(SERVER_STOP_JOIN_TIMEOUT_MILLIS, reason);
        messages.add(reason);
        if (!terminated) {
            logger.warn(
                    "WebSocket Server 未在 {} ms 内确认停止，selector 线程可能仍阻塞在协议回调中；"
                            + "已发出中断，但端口可能仍在监听（保留旧实例以便再次停止）",
                    SERVER_STOP_JOIN_TIMEOUT_MILLIS);
            messages.add(Tool.format(
                    WebsocketConstantMessage.Server.STOP_TIMEOUT, SERVER_STOP_JOIN_TIMEOUT_MILLIS));
            return false;
        }
        // 身份检查：只清除本次停止的实例，避免迟到的停止流程误清掉新 Server
        if (wsServer == current) {
            wsServer = null;
        }
        return true;
    }

    /** 按新配置重建 Server；旧实例未确认终止时不启动新实例，保留引用并报告失败。 */
    private void restartServer(List<String> messages) {
        if (!stopServer(messages, WebsocketConstantMessage.Server.RELOADING)) {
            messages.add(WebsocketConstantMessage.Server.RESTART_SKIPPED);
            return;
        }
        if (this.config.get(ConfigKeys.WebSocket.ENABLE)) {
            startServer(messages);
        }
        messages.add(WebsocketConstantMessage.Server.RELOADED);
    }

    /**
     * 幂等启动，不重复创建 Client 或调度器；返回进度消息供调用方展示。
     *
     * @return 本应展示给用户的进度消息，按发生顺序排列
     */
    public List<String> start() {
        synchronized (lifecycleLock) {
            List<String> messages = new ArrayList<>();
            if (destroyed) {
                utils.debugLog("WebsocketManager 已销毁，忽略启动请求");
                return messages;
            }
            if (started) {
                // 确认旧 selector 已退出后才清除引用并允许重新绑定。
                if (wsServer != null && wsServer.isTerminated()) {
                    stopServer(messages, WebsocketConstantMessage.Server.STALE_SERVER_CLEANED);
                }
                // Client 已启动时保持幂等；Server 不存在（或刚被清理）时允许单独重试。
                if (wsServer == null && this.config.get(ConfigKeys.WebSocket.ENABLE)) {
                    startServer(messages);
                } else {
                    utils.debugLog("WebsocketManager 已启动，忽略重复启动");
                }
                return messages;
            }
            started = true;
            if (this.config.get(ConfigKeys.WebSocketClient.ENABLE)) {
                startClients(messages);
            }
            if (this.config.get(ConfigKeys.WebSocket.ENABLE)) {
                startServer(messages);
            }
            return messages;
        }
    }

    /**
     * 永久停止并销毁共享调度器。若上次未确认 Server 终止，再次调用会重试停止。
     *
     * @param code   关闭码
     * @param reason 关闭原因
     * @return 本应展示给用户的进度消息，按发生顺序排列
     */
    public List<String> stop(int code, String reason) {
        return stopWithResult(code, reason).messages();
    }

    /**
     * 永久停止并报告 Server 是否确认终止。Client 只发出关闭请求并禁止重连，不等待握手完成。
     * 保留停止抛错的 Client 和未确认终止的 Server 供重试。各项均尝试后抛出首个异常，后续异常附加到首个异常。
     *
     * @param code   关闭码
     * @param reason 关闭原因
     * @return 停止结果，包含"WebSocket Server 是否确认终止"与进度消息
     */
    public StopResult stopWithResult(int code, String reason) {
        synchronized (lifecycleLock) {
            List<String> messages = new ArrayList<>();
            if (destroyed && wsServer == null && wsClientList.isEmpty() && reconnectScheduler.isShutdown()
                    && (noticeExecutor == null || noticeExecutor.isShutdown())) {
                utils.debugLog("WebsocketManager 已销毁，忽略重复停止");
                return new StopResult(true, messages);
            }
            destroyed = true;
            started = false;
            invalidateAnnouncements();
            handleProtocolMessage.closeDispatch();
            beginDeferConnectionCloseNotifications();
            try {
                // 永久关闭时隔离各端点故障，暂停和重载仍沿用原有异常路径。
                Throwable failure = null;
                if (noticeExecutor != null) {
                    try {
                        noticeExecutor.shutdownNow();
                    } catch (RuntimeException | Error e) {
                        failure = collectFailure(failure, e);
                    }
                }
                Iterator<WsClient> clients = wsClientList.iterator();
                while (clients.hasNext()) {
                    WsClient client = clients.next();
                    try {
                        stopClient(client, code, reason, messages);
                        clients.remove();
                    } catch (RuntimeException | Error e) {
                        failure = collectFailure(failure, e);
                    }
                }
                if (wsClientList.isEmpty()) {
                    messages.add(WebsocketConstantMessage.Client.CLEAR_WEBSOCKET_CLIENT_LIST);
                }
                boolean serverStopped = false;
                try {
                    serverStopped = stopServer(messages, reason);
                } catch (RuntimeException | Error e) {
                    failure = collectFailure(failure, e);
                }
                try {
                    shutdownReconnectScheduler();
                } catch (RuntimeException | Error e) {
                    failure = collectFailure(failure, e);
                }
                if (failure instanceof Error) {
                    throw (Error) failure;
                }
                if (failure != null) {
                    throw (RuntimeException) failure;
                }
                return new StopResult(serverStopped, messages);
            } finally {
                drainDeferredConnectionCloseNotifications();
            }
        }
    }

    private static Throwable collectFailure(Throwable first, Throwable next) {
        if (first == null) {
            return next;
        }
        if (first != next) {
            first.addSuppressed(next);
        }
        return first;
    }

    /** 本次停止观察到的 Server 状态与进度消息，不包含异步关闭的 Client 状态。 */
    public static final class StopResult {

        private final boolean serverStopped;
        private final List<String> messages;

        private StopResult(boolean serverStopped, List<String> messages) {
            this.serverStopped = serverStopped;
            this.messages = Collections.unmodifiableList(new ArrayList<>(messages));
        }

        /**
         * Server 不存在或 selector 已退出；不代表全部 Client 已关闭。
         *
         * @return true 表示没有 Server，或已确认 selector 线程退出（端口已释放）
         */
        public boolean isServerStopped() {
            return serverStopped;
        }

        /**
         * @return 本应展示给用户的进度消息（不可修改）
         */
        public List<String> messages() {
            return messages;
        }
    }

    /**
     * 暂停 endpoint 并关闭分发门控，保留 Manager 与共享调度器；已进入的请求不等待完成。Server 停止使用首次等待预算与额外中断宽限，超时返回进度消息。
     * 调用方应在 finally 中尝试 restart。
     *
     * @return 本应展示给用户的进度消息，按发生顺序排列
     */
    public List<String> suspend() {
        synchronized (lifecycleLock) {
            List<String> messages = new ArrayList<>();
            if (destroyed) {
                utils.debugLog("WebsocketManager 已销毁，忽略暂停请求");
                return messages;
            }
            invalidateAnnouncements();
            // 先关闭分发门控，再停止连接：门控关闭后到达的报文不再进入协议处理
            handleProtocolMessage.closeDispatch();
            beginDeferConnectionCloseNotifications();
            try {
                stopClients(CLOSE_CODE_NORMAL, WebsocketConstantMessage.CLOSE_BY_RELOAD, messages);
                // 停止未确认时 stopServer 会保留旧实例并自行追加超时消息，这里不再重复处理
                stopServer(messages, WebsocketConstantMessage.Server.RELOADING);
                started = false;
                return messages;
            } finally {
                drainDeferredConnectionCloseNotifications();
            }
        }
    }

    /**
     * 替换配置并尝试重建 Client 和 Server，保留共享调度器。
     *
     * @param newConfig 新的配置快照（由 QueQiaoRuntime 在 reload 时加载）
     * @return 本应展示给用户的进度消息，按发生顺序排列
     */
    public List<String> restart(Config newConfig) {
        synchronized (lifecycleLock) {
            List<String> messages = new ArrayList<>();
            if (destroyed) {
                utils.debugLog("WebsocketManager 已销毁，忽略重载请求");
                return messages;
            }
            this.config = Objects.requireNonNull(newConfig, "newConfig");
            invalidateAnnouncements();
            announcements = newAnnouncements();
            // 恢复分发：暂停时关闭的门控在这里重新开放
            handleProtocolMessage.openDispatch();
            beginDeferConnectionCloseNotifications();
            try {
                restartClients(messages);
                restartServer(messages);
                started = true;
                return messages;
            } finally {
                drainDeferredConnectionCloseNotifications();
            }
        }
    }

    /** 关闭共享重连调度器 */
    private void shutdownReconnectScheduler() {
        if (this.reconnectScheduler.isShutdown()) {
            return;
        }
        this.reconnectScheduler.shutdownNow();
        utils.debugLog("WebsocketManager 共享重连调度器已关闭");
    }

    /**
     * 在调用线程同步分发事件。启用状态、生命周期及接收方快照在同一临界区读取；已接受的发送在锁外执行，停止不等待其完成。无接收方时不序列化。
     *
     * @param event 事件
     */
    public void sendEvent(BaseEvent event) {
        List<WsClient> wsClientSnapshot;
        WsServer wsServerSnapshot;
        synchronized (lifecycleLock) {
            // 全局开关、生命周期与接收方快照必须在同一临界区读取。
            if (!this.config.get(ConfigKeys.ENABLE) || !started || destroyed) {
                utils.debugLog("WebsocketManager 未启用、未启动或已销毁，事件未分发");
                return;
            }
            wsClientSnapshot = new ArrayList<>(wsClientList);
            wsServerSnapshot = wsServer;
        }

        // 没有任何接收方时无需序列化
        if (wsClientSnapshot.isEmpty() && wsServerSnapshot == null) {
            return;
        }

        String json = gson.toJson(event);
        wsClientSnapshot.forEach(wsClient -> sendClientEvent(wsClient, json));
        if (wsServerSnapshot != null) {
            broadcastServerEvent(wsServerSnapshot, json);
        }
    }

    /**
     * 向单个 Client 发送事件。isOpen 检查与发送之间仍可能断开，必须处理发送异常。
     *
     * @param wsClient 客户端
     * @param json     已序列化的事件
     */
    private void sendClientEvent(WsClient wsClient, String json) {
        try {
            if (wsClient.isOpen()) {
                wsClient.send(json);
                utils.debugLog("WebSocket Client {} send message {}", wsClient.getURI(), json);
            } else {
                utils.debugLog("WebSocket Client {} is not connected, skip message {}", wsClient.getURI(), json);
            }
        } catch (RuntimeException e) {
            logger.warn("WebSocket Client send failed, uri={}, error={}", wsClient.getURI(), e.getMessage());
        }
    }

    private void broadcastServerEvent(WsServer server, String json) {
        try {
            server.broadcast(json);
            utils.debugLog("WebSocket Server broadcast message: {}", json);
        } catch (RuntimeException e) {
            logger.warn("WebSocket Server broadcast failed, error={}", e.getMessage());
        }
    }

    /**
     * 重连调度器线程工厂
     *
     * <p>daemon 只作为 JVM 退出时的兜底，不代替显式 shutdown。
     */
    private static final class ReconnectThreadFactory implements ThreadFactory {

        private final AtomicInteger threadNumber = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, RECONNECT_THREAD_NAME_PREFIX + threadNumber.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        }
    }
}
