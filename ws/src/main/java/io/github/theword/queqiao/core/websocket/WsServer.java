package io.github.theword.queqiao.core.websocket;

import io.github.theword.queqiao.core.constant.WebsocketConstantMessage;
import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import java.io.UnsupportedEncodingException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.slf4j.Logger;

/**
 * WebSocket 服务端。校验服务器名、来源与已配置的访问令牌；令牌为空时不做 token 鉴权。
 * onOpen 异常必须主动关闭连接，库只上报 RuntimeException 而可能保留 OPEN 状态。当前无额外总连接数或帧大小限制。
 *
 * @since 0.6.11
 */
public class WsServer extends WebSocketServer {

    /** 连接丢失检测周期（秒），显式设置以避免依赖库默认值。 */
    private static final int CONNECTION_LOST_TIMEOUT_SECONDS = 60;

    /** 握手校验失败使用的关闭码（策略违规） */
    private static final int CLOSE_CODE_POLICY_VIOLATION = 1008;

    /** 服务端内部错误使用的关闭码 */
    private static final int CLOSE_CODE_INTERNAL_ERROR = 1011;

    /** 服务端级错误（无具体客户端）时用于日志的地址占位符 */
    private static final String SERVER_SIDE_ADDRESS = "<server>";

    /** 无法获取远端地址时用于日志的占位符 */
    private static final String UNKNOWN_ADDRESS = "<unknown>";

    private final String hostName;
    private final int port;
    private final Logger logger;
    private final String serverName;
    private final String accessToken;
    private final boolean enabled;
    private final HandleProtocolMessage handleProtocolMessage;
    private final Consumer<WsServer> serverFailureHandler;
    private final ConnectionAnnouncements announcements;
    private volatile boolean stopping;

    /** 连接关闭监听器（由 WebsocketManager 注入） */
    private volatile Consumer<String> connectionCloseListener;

    /**
     * 设置连接关闭监听器
     *
     * @param listener 监听器，可为 null
     */
    public void setConnectionCloseListener(Consumer<String> listener) {
        this.connectionCloseListener = listener;
    }

    /** 在 run 入口登记 selector 线程，而不是等待 onStart，以覆盖 bind 前的窗口。 */
    private volatile Thread selectorThread;

    /** 区分从未启动与已请求启动但 selector 尚未进入 run 的状态。 */
    private volatile boolean startRequested;

    /**
     * 中断 selector 线程后，等待其退出的宽限时间（毫秒）
     *
     * <p>线程被中断后只需走完当前循环 → {@code doServerShutdown()} → 退出，
     * 通常是个位数毫秒；500ms 足够吸收调度抖动。
     */
    private static final int SELECTOR_TERMINATION_GRACE_MILLIS = 500;

    /**
     * 构造函数
     *
     * @param address              地址
     * @param logger               日志实现
     * @param handleProtocolMessage 协议分发入口（由 QueQiaoRuntime 创建，与 Client 共享同一实例）
     * @param serverName           服务器名称，为 null 时按空串处理
     * @param accessToken          访问令牌（可选）；为 null 或空串表示不鉴权
     * @param enabled              是否启用协议消息处理
     */
    public WsServer(
                    InetSocketAddress address, Logger logger, HandleProtocolMessage handleProtocolMessage, String serverName, String accessToken, boolean enabled) {
        this(address, logger, handleProtocolMessage, serverName, accessToken, enabled, null);
    }

    /** 构造可向生命周期所有者报告服务端级启动/运行错误的 WebSocket Server。 */
    public WsServer(
            InetSocketAddress address,
            Logger logger,
            HandleProtocolMessage handleProtocolMessage,
            String serverName,
            String accessToken,
            boolean enabled,
            Consumer<WsServer> serverFailureHandler) {
        this(address, logger, handleProtocolMessage, serverName, accessToken, enabled, serverFailureHandler, null);
    }

    /** 由 Manager 为当前端点绑定投递器，旧构造方法不主动发送通知。 */
    public WsServer(InetSocketAddress address, Logger logger, HandleProtocolMessage handleProtocolMessage,
                    String serverName, String accessToken, boolean enabled, Consumer<WsServer> serverFailureHandler,
                    ConnectionAnnouncements announcements) {
        super(address);
        this.announcements = announcements;
        super.setReuseAddr(true);
        this.logger = logger;
        this.hostName = address.getHostName();
        this.port = address.getPort();
        // 将 null 归一化为空串，避免握手校验抛异常后保留未认证连接。
        this.serverName = serverName == null ? "" : serverName;
        this.accessToken = accessToken == null ? "" : accessToken;
        this.enabled = enabled;
        this.handleProtocolMessage = handleProtocolMessage;
        this.serverFailureHandler = serverFailureHandler;
        this.setConnectionLostTimeout(CONNECTION_LOST_TIMEOUT_SECONDS);
        warnIfExposedWithoutToken(address);
    }

    /**
     * 非回环监听且未配置令牌时告警但不拒绝；此时端口可达者可能调用已启用的命令 API。
     *
     * @param address 监听地址
     */
    private void warnIfExposedWithoutToken(InetSocketAddress address) {
        if (!this.accessToken.isEmpty() || isLoopbackAddress(address)) {
            return;
        }
        this.logger.warn(
                "WebSocket Server 绑定在非回环地址 {} 且未配置 access_token："
                        + "任何能访问该端口的人都可发送消息，并执行 Rcon 命令（以及开启 command.enable 后的 send_command）。"
                        + "请设置 access_token，或将 websocket_server.host 改回 127.0.0.1。",
                address);
    }

    /**
     * 判断监听地址是否仅限本机回环
     *
     * <p>解析失败（{@code getAddress()} 为 null）时按"非回环"处理——
     * 宁可多告警，也不漏报。
     *
     * <p>包级可见以便单元测试（该方法只做地址判定，无副作用）。
     *
     * @param address 监听地址
     * @return true 表示仅本机可访问
     */
    static boolean isLoopbackAddress(InetSocketAddress address) {
        if (address == null) {
            return false;
        }
        InetAddress resolved = address.getAddress();
        return resolved != null && resolved.isLoopbackAddress();
    }

    /**
     * 使用 MessageDigest.isEqual 比较凭据字节。
     *
     * @param provided 客户端提供的值
     * @param expected 期望值
     * @return 是否相等
     */
    private static boolean constantTimeEquals(String provided, String expected) {
        return MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 获取远端 host:port；连接或远端地址缺失时返回对应占位符。
     *
     * @param webSocket 客户端，允许为 null
     * @return 形如 {@code 127.0.0.1:49271} 的地址；无法获取时返回占位符
     */
    private static String getClientAddress(WebSocket webSocket) {
        if (webSocket == null) {
            return SERVER_SIDE_ADDRESS;
        }
        InetSocketAddress remoteAddress = webSocket.getRemoteSocketAddress();
        if (remoteAddress == null) {
            return UNKNOWN_ADDRESS;
        }
        return remoteAddress.getHostString() + ":" + remoteAddress.getPort();
    }

    /**
     * 读取大小写不敏感的请求头；缺失返回空串。
     *
     * @param clientHandshake 握手信息
     * @param name            头部名
     * @return 头部值（未解码），缺失时为空串
     */
    private static String getHeader(ClientHandshake clientHandshake, String name) {
        String value = clientHandshake.getFieldValue(name);
        return value == null ? "" : value;
    }

    /**
     * 读取未解码的 URL query 参数，供不能设置自定义头的浏览器使用。Authorization 放入 URL 可能进入访问日志，应优先使用请求头。
     *
     * @param clientHandshake 握手信息
     * @param name            参数名
     * @return 参数值（未解码），缺失时为空串
     */
    private static String getQueryParameter(ClientHandshake clientHandshake, String name) {
        String resource = clientHandshake.getResourceDescriptor();
        int queryStart = resource == null ? -1 : resource.indexOf('?');
        if (queryStart < 0 || queryStart + 1 >= resource.length()) {
            return "";
        }

        String query = resource.substring(queryStart + 1);
        for (String pair : query.split("&")) {
            int splitIndex = pair.indexOf('=');
            String key = splitIndex >= 0 ? pair.substring(0, splitIndex) : pair;
            String value = splitIndex >= 0 ? pair.substring(splitIndex + 1) : "";
            try {
                if (URLDecoder.decode(key, StandardCharsets.UTF_8.name()).equals(name)) {
                    return value;
                }
            } catch (IllegalArgumentException | UnsupportedEncodingException ignored) {
            }
        }
        return "";
    }

    /**
     * 对 query 值解码一次。请求头的 token 不解码，避免破坏合法的 % 和 +。
     *
     * @param value query 原始值
     * @return 解码结果；为空或解码失败时返回空串（调用方按"该字段缺失/无效"处理）
     */
    private static String decodeQueryValue(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (IllegalArgumentException | UnsupportedEncodingException e) {
            return "";
        }
    }

    /**
     * 当客户端连接时执行 连接将依次检验 x-self-name；x-client-origin；Authorization字段
     *
     * <p>本方法<b>不允许任何异常逃出</b>，原因见类注释（库会吞掉异常并保留连接）。
     *
     * @param webSocket       客户端
     * @param clientHandshake 客户端握手信息
     */
    @Override
    public void onOpen(WebSocket webSocket, ClientHandshake clientHandshake) {
        try {
            if (!validateHandshake(webSocket, clientHandshake)) {
                return;
            }
            this.logger.info(WebsocketConstantMessage.Server.CLIENT_CONNECTED, getClientAddress(webSocket));
        } catch (RuntimeException e) {
            this.logger.error("处理连接握手时发生未预期异常，已主动关闭该连接。来自：{}", getClientAddress(webSocket), e);
            closeQuietly(webSocket, CLOSE_CODE_INTERNAL_ERROR, "Internal server error during handshake");
            return;
        }
        if (enabled && announcements != null) {
            announcements.opened(webSocket, () -> !stopping);
        }
    }

    /**
     * 握手字段解码规则：x-self-name 的请求头和 query 均解码一次；x-client-origin 与 Authorization 仅解码 query，头部原样使用。
     *
     * @param webSocket       客户端
     * @param clientHandshake 客户端握手信息
     * @return true 表示校验通过；false 表示校验失败且已关闭连接
     */
    private boolean validateHandshake(WebSocket webSocket, ClientHandshake clientHandshake) {
        String rawServerName = getHeader(clientHandshake, "x-self-name");
        if (rawServerName.isEmpty()) {
            rawServerName = getQueryParameter(clientHandshake, "x-self-name");
        }
        if (rawServerName.isEmpty()) {
            this.logger.warn(
                    WebsocketConstantMessage.Server.MISSING_SERVER_NAME_HEADER, getClientAddress(webSocket));
            closeQuietly(webSocket, CLOSE_CODE_POLICY_VIOLATION, "Missing X-Self-name Header");
            return false;
        }

        // 同样解码 query 来源，避免编码后的 minecraft 来源绕过防自连校验。
        String clientOrigin = getHeader(clientHandshake, "x-client-origin");
        if (clientOrigin.isEmpty()) {
            clientOrigin = decodeQueryValue(getQueryParameter(clientHandshake, "x-client-origin"));
        }
        if (clientOrigin.equalsIgnoreCase("minecraft")) {
            this.logger.warn(
                    WebsocketConstantMessage.Server.INVALID_CLIENT_ORIGIN_HEADER, getClientAddress(webSocket));
            closeQuietly(webSocket, CLOSE_CODE_POLICY_VIOLATION, "X-Client-Origin Header cannot be minecraft");
            return false;
        }

        String decodedServerName;
        try {
            decodedServerName = URLDecoder.decode(rawServerName, StandardCharsets.UTF_8.name());
        } catch (IllegalArgumentException | UnsupportedEncodingException e) {
            this.logger.error(
                    WebsocketConstantMessage.Server.SERVER_NAME_DECODE_FAILED_HEADER, getClientAddress(webSocket), rawServerName, e.getMessage());
            closeQuietly(webSocket, CLOSE_CODE_POLICY_VIOLATION, "X-Self-name Header decode failed");
            return false;
        }

        if (decodedServerName.isEmpty()) {
            this.logger.warn(
                    WebsocketConstantMessage.Server.SERVER_NAME_PARSE_FAILED_HEADER, getClientAddress(webSocket));
            closeQuietly(webSocket, CLOSE_CODE_POLICY_VIOLATION, "X-Self-name Header cannot be empty");
            return false;
        }

        if (!decodedServerName.equals(this.serverName)) {
            this.logger.warn(
                    WebsocketConstantMessage.Server.INVALID_SERVER_NAME_HEADER, getClientAddress(webSocket), decodedServerName);
            closeQuietly(webSocket, CLOSE_CODE_POLICY_VIOLATION, "X-Self-name Header is wrong");
            return false;
        }

        if (!this.accessToken.isEmpty()) {
            // 请求头按原样取值；query 来源需要解码（URL 中的空格会变成 '+'）
            String accessToken = getHeader(clientHandshake, "Authorization");
            boolean credentialFromHeader = !accessToken.isEmpty();
            if (!credentialFromHeader) {
                accessToken = decodeQueryValue(getQueryParameter(clientHandshake, "Authorization"));
            }

            if (accessToken.isEmpty()) {
                // 区分未携带凭据与凭据错误。
                this.logger.warn("连接未携带 Authorization 凭据，已拒绝。来自：{}", getClientAddress(webSocket));
                closeQuietly(webSocket, CLOSE_CODE_POLICY_VIOLATION, "Authorization is required");
                return false;
            }

            if (!constantTimeEquals(accessToken, "Bearer " + this.accessToken)) {
                // 安全：绝不记录客户端提交的 Authorization / accessToken / Bearer token 内容，仅记录来源地址。
                this.logger.warn(
                        WebsocketConstantMessage.Server.INVALID_ACCESS_TOKEN_HEADER, getClientAddress(webSocket));
                if (this.logger.isDebugEnabled()) {
                    // 仅记录"凭据来自哪里"，不记录内容；便于运维发现 token 被放进 URL 的情况
                    this.logger.debug(
                            "认证失败详情：凭据来源 = {}",
                            credentialFromHeader ? "请求头" : "URL query（URL 可能进入反向代理日志，建议改用请求头）");
                }
                closeQuietly(webSocket, CLOSE_CODE_POLICY_VIOLATION, "Authorization is wrong");
                return false;
            }
        }

        return true;
    }

    /**
     * 关闭连接且不抛出异常
     *
     * <p>用于异常兜底路径：此时再抛异常会掩盖原始问题。
     *
     * @param webSocket 客户端，允许为 null
     * @param code      关闭码
     * @param reason    关闭原因
     */
    private static void closeQuietly(WebSocket webSocket, int code, String reason) {
        if (webSocket == null) {
            return;
        }
        try {
            webSocket.close(code, reason);
        } catch (RuntimeException ignored) {
            // 关闭失败不再上抛：调用方已在异常兜底路径上
        }
    }

    /**
     * 当客户端断开连接时执行
     *
     * @param webSocket 客户端
     * @param code      关闭码
     * @param reason    关闭原因
     * @param remote    是否是远程关闭
     */
    @Override
    public void onClose(WebSocket webSocket, int code, String reason, boolean remote) {
        if (announcements != null) {
            announcements.closed(webSocket);
        }
        String closeReason = remote ? WebsocketConstantMessage.Server.CLIENT_DISCONNECTED : WebsocketConstantMessage.Server.CLIENT_HAD_BEEN_DISCONNECTED;
        this.logger.info(closeReason, getClientAddress(webSocket));
        Consumer<String> listener = this.connectionCloseListener;
        if (listener != null) {
            String connectionId = HandleProtocolMessage.connectionIdOf(webSocket);
            if (connectionId != null) {
                try {
                    listener.accept(connectionId);
                } catch (RuntimeException e) {
                    this.logger.warn("处理连接关闭回调失败：{}", e.getMessage());
                }
            }
        }
    }

    /**
     * 处理文本帧；二进制帧由库的默认空实现忽略。
     *
     * @param webSocket 客户端
     * @param message   消息
     */
    @Override
    public void onMessage(WebSocket webSocket, String message) {
        if (this.enabled) {
            String response = this.handleProtocolMessage.handleWebsocketJson(webSocket, message);
            if (response != null && !response.isEmpty()) {
                webSocket.send(response);
            }
        }
    }

    /**
     * 当连接出现异常时执行
     *
     * @param webSocket 客户端，服务端级致命错误时为 null
     * @param exception 异常
     */
    @Override
    public void onError(WebSocket webSocket, Exception exception) {
        this.logger.warn(
                WebsocketConstantMessage.Server.CONNECTION_ERROR,
                getClientAddress(webSocket),
                resolveErrorMessage(exception));
        if (webSocket == null && serverFailureHandler != null) {
            try {
                serverFailureHandler.accept(this);
            } catch (RuntimeException callbackError) {
                this.logger.error("处理 WebSocket Server 生命周期错误时发生异常", callbackError);
            }
        }
    }

    /**
     * 解析异常消息
     *
     * <p>{@code getMessage()} 可能为 null，此时回退到类名，避免日志出现无意义的 {@code null}。
     *
     * @param exception 异常，允许为 null
     * @return 可读的错误信息
     */
    private static String resolveErrorMessage(Exception exception) {
        if (exception == null) {
            return "unknown";
        }
        String message = exception.getMessage();
        return message == null || message.trim().isEmpty() ? exception.getClass().getSimpleName() : message;
    }

    /** 当服务器启动时执行 */
    @Override
    public void onStart() {
        this.logger.info(WebsocketConstantMessage.Server.SERVER_STARTING, hostName, port);
    }

    /** 登记启动意图再启动异步 selector，避免线程尚未运行时误判已终止。 */
    @Override
    public void start() {
        this.startRequested = true;
        super.start();
    }

    /**
     * selector 线程入口（登记线程）
     *
     * <p>在 {@code super.run()} 之前登记：此时还没有 bind，但线程已经存在，
     * 关闭方可以据此判断"还有活着的 selector 线程需要等待/中断"。
     */
    @Override
    public void run() {
        this.selectorThread = Thread.currentThread();
        super.run();
    }

    /**
     * 判断 selector 是否已经退出；从未启动为 true，已请求启动但未登记线程为 false。监听 Socket 随 selector 退出关闭。
     *
     * @return true 表示 selector 线程已终止
     */
    public boolean isTerminated() {
        Thread thread = this.selectorThread;
        if (thread != null) {
            return !thread.isAlive();
        }
        return !this.startRequested;
    }

    /**
     * 先按 timeout 等待 selector，超时中断并额外等待宽限时间；timeout 必须大于 0。中断作为停止结果处理，不向调用方抛 InterruptedException 或恢复中断标记。
     *
     * @param timeoutMillis 等待 selector 线程自行退出的上限（毫秒），必须大于 0
     * @param reason        关闭原因（纯文本）
     * @return true 表示 selector 线程已退出（ServerSocketChannel 已关闭）；
     * false 表示已发出中断但线程仍未退出，端口可能仍在监听
     */
    public boolean stopBounded(int timeoutMillis, String reason) {
        if (timeoutMillis <= 0) {
            // 防回归：timeout 为 0 会让 WebSocketServer#stop 无限等待 selector 线程
            throw new IllegalArgumentException("timeoutMillis 必须大于 0，实际 " + timeoutMillis);
        }
        stopping = true;
        try {
            stop(timeoutMillis, reason);
        } catch (InterruptedException e) {
            // 有意不恢复中断标记，理由见方法注释
            this.logger.warn("等待 WebSocket Server 停止时被中断，改为中断 selector 线程");
        }
        if (isTerminated()) {
            return true;
        }

        Thread thread = this.selectorThread;
        if (thread == null) {
            // 已请求启动但线程还没进入 run()：它一旦进入就会看到 isclosed 并立即退出，
            // 这里只需要有界等待状态翻转。
            return awaitTerminatedState(SELECTOR_TERMINATION_GRACE_MILLIS);
        }

        thread.interrupt();
        try {
            thread.join(SELECTOR_TERMINATION_GRACE_MILLIS);
        } catch (InterruptedException e) {
            // 同上：不恢复中断标记
            this.logger.warn("等待 selector 线程退出时被中断");
        }
        return !thread.isAlive();
    }

    /**
     * 有界轮询等待"已终止"状态翻转
     *
     * <p>只在拿不到 selector 线程引用时使用（线程尚未进入 {@link #run()}），
     * 此时无法 {@code join}，只能轮询状态。
     *
     * @param timeoutMillis 等待上限
     * @return 是否已终止
     */
    private boolean awaitTerminatedState(int timeoutMillis) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (System.nanoTime() < deadline) {
            if (isTerminated()) {
                return true;
            }
            try {
                Thread.sleep(5L);
            } catch (InterruptedException e) {
                return isTerminated();
            }
        }
        return isTerminated();
    }
}
