package io.github.theword.queqiao.core.websocket;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.constant.WebsocketConstantMessage;
import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.utils.RuntimeUtils;
import org.java_websocket.WebSocket;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * WebSocket 客户端。统一处理手动与自动重连；代次使过期任务失效，reconnectInProgress 防止并发重连，stopped 禁止后续维持连接。共享调度器由 Manager 拥有。
 *
 * @since 0.6.11
 */
public class WsClient extends WebSocketClient {

    /** 连接丢失检测周期（秒），显式设置库的心跳超时。 */
    private static final int CONNECTION_LOST_TIMEOUT_SECONDS = 60;

    private final Logger logger;
    private final String endpoint;
    private final boolean enabled;
    private final HandleProtocolMessage handleProtocolMessage;
    private final ConnectionAnnouncements announcements;
    private volatile WebSocket openConnection;

    /** 连接关闭监听器（由 WebsocketManager 注入） */
    private volatile java.util.function.Consumer<String> connectionCloseListener;

    // Java-WebSocket 在 reconnect 时复用客户端对象，每次握手成功后另分配归属标识。
    private volatile String connectionId = "client:" + java.util.UUID.randomUUID();

    public String getConnectionId() {
        return connectionId;
    }

    /**
     * 设置连接关闭监听器
     *
     * @param listener 监听器，可为 null
     */
    public void setConnectionCloseListener(java.util.function.Consumer<String> listener) {
        this.connectionCloseListener = listener;
    }

    /** Runtime 作用域辅助能力（由 WebsocketManager 传递，本类只使用） */
    private final RuntimeUtils utils;

    /** 重连调度器（由 WebsocketManager 提供，本类不负责其生命周期） */
    private final ScheduledExecutorService reconnectScheduler;

    /** 退避策略（纯逻辑组件） */
    private final ReconnectPolicy reconnectPolicy;

    /** 只保护重连状态，不在持锁期间调用可能阻塞的 super.reconnect。 */
    private final Object reconnectLock = new Object();

    /** 当前待执行的重连任务，受 {@link #reconnectLock} 保护 */
    private ScheduledFuture<?> reconnectFuture;

    /** 重连代际号，受 {@link #reconnectLock} 保护 */
    private long reconnectGeneration;

    /** 当前连续失败次数，受 {@link #reconnectLock} 保护 */
    private int reconnectAttempts;

    /** 防止同一实例并发执行 reconnect（非阻塞互斥） */
    private final AtomicBoolean reconnectInProgress = new AtomicBoolean(false);

    /** 是否已停止维持连接。 */
    private volatile boolean stopped = false;

    /**
     * 构造 WebSocket 客户端
     *
     * @param uri                连接地址
     * @param logger             日志实现
     * @param reconnectScheduler 由 WebsocketManager 提供的共享重连调度器
     * @param reconnectPolicy    退避策略
     * @param handleProtocolMessage 协议分发入口（由 QueQiaoRuntime 创建，多连接共享同一实例）
     * @param serverName         服务器名称
     * @param accessToken        访问令牌（为空表示不鉴权）
     * @param enabled            是否启用协议消息处理
     * @param utils              Runtime 作用域辅助能力（由 WebsocketManager 传递）
     */
    public WsClient(
                    URI uri,
                    Logger logger,
                    ScheduledExecutorService reconnectScheduler,
                    ReconnectPolicy reconnectPolicy,
                    HandleProtocolMessage handleProtocolMessage,
                    String serverName,
                    String accessToken,
                    boolean enabled,
                    RuntimeUtils utils) {
        this(uri, logger, reconnectScheduler, reconnectPolicy, handleProtocolMessage, serverName, accessToken,
                enabled, utils, null);
    }

    /** 由 Manager 绑定当前代投递器。每次重连使用新的底层 WebSocket。 */
    public WsClient(URI uri, Logger logger, ScheduledExecutorService reconnectScheduler, ReconnectPolicy reconnectPolicy,
                    HandleProtocolMessage handleProtocolMessage, String serverName, String accessToken,
                    boolean enabled, RuntimeUtils utils, ConnectionAnnouncements announcements) {
        super(uri);
        endpoint = uri.getHost() + ":" + uri.getPort();
        this.announcements = announcements;
        this.logger = logger;
        this.reconnectScheduler = reconnectScheduler;
        this.reconnectPolicy = reconnectPolicy;
        this.handleProtocolMessage = handleProtocolMessage;
        this.enabled = enabled;
        this.utils = utils;
        try {
            this.addHeader("x-self-name", URLEncoder.encode(serverName, StandardCharsets.UTF_8.toString()));
        } catch (UnsupportedEncodingException e) {
            this.logger.error("WebSocket 客户端初始化失败，服务器名称编码异常：{}", e.getClass().getSimpleName());
        }
        this.addHeader("x-client-origin", "minecraft");
        if (accessToken != null && !accessToken.isEmpty()) {
            this.addHeader("Authorization", "Bearer " + accessToken);
        }
        this.setConnectionLostTimeout(CONNECTION_LOST_TIMEOUT_SECONDS);
    }

    /**
     * 连接成功时递增代次、取消待执行重连并重置连续失败计数。
     *
     * @param serverHandshake 握手信息
     */
    @Override
    public void onOpen(ServerHandshake serverHandshake) {
        WebSocket socket = getConnection();
        // stop 与重连可能竞争；已停止实例的迟到连接应关闭。
        if (this.stopped) {
            this.logger.warn(WebsocketConstantMessage.Client.STOPPED_DISCARD_CONNECTION, endpoint);
            close();
            return;
        }
        if (announcements != null && !socket.isOpen()) {
            return;
        }
        String owner = "client:" + java.util.UUID.randomUUID();
        synchronized (this.reconnectLock) {
            if (announcements != null && (stopped || openConnection == socket)) {
                return;
            }
            openConnection = socket;
            connectionId = owner;
            this.reconnectGeneration++;
            cancelPendingReconnect();
            this.reconnectAttempts = 0;
        }
        this.logger.info(WebsocketConstantMessage.Client.CONNECT_SUCCESSFUL, endpoint);
        if (enabled && announcements != null) {
            announcements.opened(socket, () -> !stopped && openConnection == socket && getConnection() == socket);
        }
    }

    /**
     * 处理文本消息。捕获业务异常，避免库读循环因 RuntimeException 关闭连接。
     *
     * @param message 原始消息
     */
    @Override
    public void onMessage(String message) {
        // stopped 是唯一可靠的"是否还需要维持连接"判据：停止后即使有迟到帧（例如
        // stop 与 reconnect 并发导致连接短暂建立），也不得进入业务处理。
        if (this.stopped || !this.enabled) {
            return;
        }
        try {
            String response = this.handleProtocolMessage.handleWebsocketJson(this, message);
            if (response != null && !response.isEmpty()) {
                send(response);
            }
        } catch (RuntimeException e) {
            this.logger.error(WebsocketConstantMessage.Client.MESSAGE_HANDLE_FAILED, endpoint);
        }
    }

    /**
     * 处理连接关闭；自动重连依据 stopped，而非 remote 标志。
     *
     * @param code   关闭码
     * @param reason 关闭原因
     * @param remote 是否由对端发起（不可作为重连判据）
     */
    @Override
    public void onClose(int code, String reason, boolean remote) {
        if (announcements != null) {
            WebSocket socket = getConnection();
            openConnection = null;
            announcements.closed(socket);
        }
        logger.write(stopped || code == 1000 ? Logger.Level.INFO : Logger.Level.WARN,
                "WebSocket 客户端 {} 已关闭，code={}", endpoint, code);
        java.util.function.Consumer<String> listener = this.connectionCloseListener;
        if (listener != null) {
            String connectionId = HandleProtocolMessage.connectionIdOf(this);
            if (connectionId != null) {
                try {
                    listener.accept(connectionId);
                } catch (RuntimeException e) {
                    this.logger.warn("处理连接关闭回调失败：{}", e.getClass().getSimpleName());
                }
            }
        }
        requestReconnect(ReconnectReason.REMOTE_CLOSE);
    }

    /**
     * 仅记录连接异常，自动重连由 onClose 触发。
     *
     * @param exception 异常
     */
    @Override
    public void onError(Exception exception) {
        this.logger.warn(
                WebsocketConstantMessage.Client.CONNECTION_ERROR, endpoint, exception.getClass().getSimpleName());
    }

    /**
     * 统一的手动与自动重连入口。
     *
     * @param reason 重连原因
     */
    private void requestReconnect(ReconnectReason reason) {
        if (this.stopped) {
            utils.debugLog("WebSocket {} 已停止，跳过重连请求（reason={}）", endpoint, reason);
            return;
        }

        long delaySeconds;
        long generation;
        synchronized (this.reconnectLock) {
            if (this.stopped) {
                return;
            }

            if (reason == ReconnectReason.MANUAL) {
                // 语义：手动重连重置连续失败计数。
                // 该重置必须发生在 in-progress 检查之前，否则"重置计数"的意图会丢失。
                this.reconnectAttempts = 0;
                if (this.reconnectInProgress.get()) {
                    this.logger.debug("WebSocket {} 已有重连正在执行，跳过本次手动重连", endpoint);
                    return;
                }
                delaySeconds = 0L;
            } else {
                if (!this.reconnectPolicy.isAutoReconnectEnabled()) {
                    utils.debugLog("WebSocket {} 未启用自动重连，跳过（reason={}）", endpoint, reason);
                    return;
                }
                if (!this.reconnectPolicy.canAttempt(this.reconnectAttempts)) {
                    this.logger.warn(WebsocketConstantMessage.Client.MAX_RECONNECT_ATTEMPTS_REACHED, endpoint);
                    return;
                }
                delaySeconds = this.reconnectPolicy.calculateReconnectDelay(this.reconnectAttempts);
                this.reconnectAttempts++;
                this.logger.debug(WebsocketConstantMessage.Client.RECONNECTING, endpoint, this.reconnectAttempts);
            }

            // 同一时刻最多一个逻辑 pending 重连：取消旧的并推进代际，使旧任务自行失效
            cancelPendingReconnect();
            this.reconnectGeneration++;
            generation = this.reconnectGeneration;
        }

        scheduleReconnectTask(generation, delaySeconds, reason);
    }

    /**
     * 把重连任务投递到共享调度器
     *
     * @param generation   代际号
     * @param delaySeconds 延迟秒数，恒为非负
     * @param reason       重连原因（仅用于日志）
     */
    private void scheduleReconnectTask(long generation, long delaySeconds, ReconnectReason reason) {
        if (this.reconnectScheduler.isShutdown()) {
            utils.debugLog("WebSocket {} 的重连调度器已关闭，跳过重连（reason={}）", endpoint, reason);
            return;
        }
        try {
            ScheduledFuture<?> future = this.reconnectScheduler.schedule(
                    () -> executeReconnect(generation, reason), delaySeconds, TimeUnit.SECONDS);
            synchronized (this.reconnectLock) {
                if (generation == this.reconnectGeneration) {
                    this.reconnectFuture = future;
                } else {
                    // 投递期间已被更新的请求取代，直接丢弃
                    future.cancel(false);
                }
            }
        } catch (RejectedExecutionException e) {
            utils.debugLog("WebSocket {} 的重连任务被拒绝（调度器已关闭）：{}", endpoint, e.getClass().getSimpleName());
        }
    }

    /**
     * 在调度线程上执行重连
     *
     * @param generation 代际号
     * @param reason     重连原因（仅用于日志）
     */
    private void executeReconnect(long generation, ReconnectReason reason) {
        synchronized (this.reconnectLock) {
            if (this.stopped) {
                return;
            }
            if (generation != this.reconnectGeneration) {
                utils.debugLog(
                        "WebSocket {} 的重连任务已过期（generation {} != {}），跳过", endpoint, generation, this.reconnectGeneration);
                return;
            }
            this.reconnectFuture = null;
        }

        // 代次过滤过期任务，CAS 阻止并发重连；阻塞操作不持状态锁。
        if (!this.reconnectInProgress.compareAndSet(false, true)) {
            utils.debugLog("WebSocket {} 已有重连正在执行，跳过本次（reason={}）", endpoint, reason);
            return;
        }

        try {
            super.reconnect();
        } catch (RuntimeException e) {
            // 重连自身异常不得逃出调度线程
            this.logger.warn("WebSocket {} 重连执行异常：{}", endpoint, e.getClass().getSimpleName());
        } finally {
            this.reconnectInProgress.set(false);
        }

        // reset 可能重建 engine；停止期间完成的重连需再次关闭。
        if (this.stopped) {
            utils.debugLog("WebSocket {} 在重连完成时已停止，关闭本次建立/残留的连接", endpoint);
            close();
        }
    }

    /** 安排零延迟手动重连，重置失败次数；不保证立即执行或连接成功。 */
    public void reconnectNow() {
        requestReconnect(ReconnectReason.MANUAL);
    }

    /**
     * 停止当前 Client 并禁止自动重连，不关闭共享调度器。
     *
     * @param code   关闭码
     * @param reason 关闭原因
     */
    public void stopWithoutReconnect(int code, String reason) {
        synchronized (this.reconnectLock) {
            this.stopped = true;
            this.reconnectGeneration++;
            cancelPendingReconnect();
        }
        close(code, reason);
    }

    /** 取消待执行重连任务；调用方须持有 reconnectLock。 */
    private void cancelPendingReconnect() {
        if (this.reconnectFuture != null) {
            this.reconnectFuture.cancel(false);
            this.reconnectFuture = null;
        }
    }

    /**
     * 是否已有重连正在执行（诊断与测试用）
     *
     * @return true 表示当前有 reconnect 正在执行
     */
    public boolean isReconnectInProgress() {
        return this.reconnectInProgress.get();
    }

    /**
     * 返回决定重连的次数，用于诊断；计数增加不代表任务已提交或线程已启动。
     *
     * @return 连续失败次数
     */
    public int getReconnectAttempts() {
        synchronized (this.reconnectLock) {
            return this.reconnectAttempts;
        }
    }

    /**
     * 是否已停止（诊断与测试用）
     *
     * @return true 表示已停止，不会再自动重连
     */
    public boolean isStopped() {
        return this.stopped;
    }
}
