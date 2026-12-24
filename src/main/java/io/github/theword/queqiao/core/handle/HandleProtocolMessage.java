package io.github.theword.queqiao.core.handle;

import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.constant.CommonConstants;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.payload.BasePayload;
import io.github.theword.queqiao.core.protocol.ProtocolRequestContext;
import io.github.theword.queqiao.core.protocol.ProtocolRouter;
import io.github.theword.queqiao.core.response.Response;
import io.github.theword.queqiao.core.utils.LogSanitizer;
import io.github.theword.queqiao.core.utils.RuntimeUtils;
import io.github.theword.queqiao.core.websocket.WsClient;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import org.java_websocket.WebSocket;
import org.slf4j.Logger;

import java.util.Collection;
import java.util.Locale;
import java.util.Objects;

/**
 * 处理协议消息
 *
 * <p>这是<b>传输无关</b>的协议分发入口：WebSocket（以及未来的 HTTP）都复用同一套解析与路由。
 *
 * <p><b>生命周期与线程安全</b>：本类由 {@code QueQiaoRuntime} 创建唯一实例并注入给各传输层
 * （{@code WebsocketManager} → 各 {@code WsClient} / {@code WsServer}），
 * 因此会被多个连接、多个线程并发调用。
 *
 * <p>本类构造后即不可变：字段全部 {@code final}，
 * {@link ProtocolRouter} 的 api 表也只在构造阶段建好、之后只读；
 * 各 Api 实现必须无状态（见 {@link Api}）。
 * 因此并发调用是安全的，且<b>不存在锁</b>——不同连接之间不会相互串行化。
 *
 * <p>顺序说明：单个连接内的请求处理顺序由该连接的读线程串行保证，
 * 与本类实例数量无关。
 *
 * <p><b>状态码语义</b>：请求体不是合法 JSON 或为 null 时返回 400（调用方错误），
 * 而不是把调用方错误伪装成服务端内部错误。
 *
 * <p><b>日志安全</b>：debug 日志会先对 token / password 等敏感字段脱敏、再按长度截断；
 * warn / error 日志不输出请求体内容，只输出长度。
 *
 * @since 0.6.11
 */
public class HandleProtocolMessage {

    private final Gson gson;
    private final Logger logger;
    private final ProtocolRouter protocolRouter;

    /**
     * Runtime 作用域辅助能力（由 QueQiaoRuntime 注入）
     *
     * <p>本类的 debug 日志门控与输出都通过它完成，因此不再读取任何全局状态。
     */
    private final RuntimeUtils utils;

    /**
     * 分发门控
     *
     * <p>{@code WebsocketManager} 在暂停端点时会<b>先</b>关闭本门控、<b>再</b>停止连接，
     * 使"暂停生效之后到达的报文"不再进入协议处理（例如 reload 切换 RCON 期间）。
     *
     * <p><b>原子性边界</b>：检查与"进入"在同一个临界区内完成；真正的处理在锁外执行。
     * 因此关闭门控不会等待正在执行的请求，也就不存在"Selector 线程与 Reload 互相等待"。
     * 一旦 {@link #closeDispatch()} 返回，就不会再有新的报文通过检查。
     */
    private final Object dispatchGate = new Object();

    /** 门控是否已关闭。由 {@link #dispatchGate} 保护。 */
    private boolean dispatchClosed;

    /**
     * @param logger 日志实现
     * @param gson   JSON 实现
     * @param apis   要启用的 Api 集合；装配方决定注册哪些
     * @param utils  Runtime 作用域辅助能力，不得为 null
     */
    public HandleProtocolMessage(
            Logger logger,
            Gson gson,
            Collection<Api<?, ?>> apis,
            RuntimeUtils utils) {
        this.logger = logger;
        this.gson = gson;
        // 与 WebsocketManager 一致：注入依赖为 null 属接线缺陷，在此快速失败
        this.utils = Objects.requireNonNull(utils, "utils");
        this.protocolRouter = new ProtocolRouter(logger, apis);
    }

    /**
     * 消息来源枚举
     */
    private enum MessageSource {
        HTTP, WEBSOCKET;

        @Override
        public String toString() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * WebSocket入口，处理JSON字符串
     *
     * @param webSocket      WebSocket连接
     * @param rawJsonMessage 收到的JSON字符串
     * @return 响应的 JSON 字符串；分发已暂停时返回 {@code null}（调用方不应回执）
     */
    public String handleWebsocketJson(WebSocket webSocket, String rawJsonMessage) {
        Response response = this.handle(
                rawJsonMessage,
                webSocket.getRemoteSocketAddress().toString(),
                MessageSource.WEBSOCKET,
                connectionIdOf(webSocket));
        return response == null ? null : gson.toJson(response);
    }

    /**
     * 计算 WebSocket 连接标识
     *
     * <p>服务端连接使用远端地址（每个连接端口唯一），客户端连接使用目标 URI
     * （同一 URI 重连复用同一标识，便于连接级命令随连接关闭清理）。
     *
     * @param webSocket WebSocket 实例，允许为 null
     * @return 连接标识；webSocket 为 null 时返回 null
     */
    public static String connectionIdOf(WebSocket webSocket) {
        if (webSocket == null) {
            return null;
        }
        if (webSocket instanceof WsClient) {
            return "client:" + ((WsClient) webSocket).getURI();
        }
        if (webSocket.getRemoteSocketAddress() != null) {
            return "server:" + webSocket.getRemoteSocketAddress().getHostString()
                    + ":" + webSocket.getRemoteSocketAddress().getPort();
        }
        return "server:unknown-" + System.identityHashCode(webSocket);
    }

    /**
     * Http，处理JSON字符串
     *
     * <p><b>保留入口</b>：当前版本尚未接入 HTTP 传输层，本方法暂无调用方。
     * 它是有意保留的扩展点——协议分发与传输方式无关，
     * 后续接入 HTTP 时应直接复用本入口，而不是另起一套解析与路由。
     * 因此请勿将其当作"死代码"清理。
     *
     * @param rawJsonMessage 收到的JSON字符串
     * @return 响应的 JSON 字符串；分发已暂停时返回 {@code null}
     */
    public String handleHttpJson(String rawJsonMessage) {
        Response response = this.handle(rawJsonMessage, CommonConstants.Text.EMPTY, MessageSource.HTTP, null);
        return response == null ? null : gson.toJson(response);
    }

    /**
     * 关闭协议分发入口（幂等）
     *
     * <p>调用方应在停止 WebSocket 端点<b>之前</b>调用本方法：此后到达的报文不会进入
     * 协议 Handler，也不会产生响应。已经进入 Handler 的请求不会被等待。
     */
    public void closeDispatch() {
        synchronized (dispatchGate) {
            dispatchClosed = true;
        }
    }

    /**
     * 重新开放协议分发入口（幂等）
     */
    public void openDispatch() {
        synchronized (dispatchGate) {
            dispatchClosed = false;
        }
    }

    /**
     * 尝试进入协议分发
     *
     * <p>检查与"进入"在同一个临界区内完成：返回 true 即表示本条报文已通过门控，
     * 之后即使门控被关闭也不会再影响它（处理本身在锁外，不会阻塞关闭方）。
     *
     * @return true 表示应继续处理
     */
    private boolean enterDispatch() {
        synchronized (dispatchGate) {
            return !dispatchClosed;
        }
    }

    private Response handle(String rawJsonMessage, String address, MessageSource source, String connectionId) {
        if (!enterDispatch()) {
            // 门控已关闭：不解析、不路由、不回执
            utils.debugLog(
                    "协议分发已暂停，忽略来自 {} 的 {} 消息（原始长度 {}）",
                    address, source, lengthOf(rawJsonMessage));
            return null;
        }

        // 脱敏与截断只在开启 debug 时执行，避免每条消息都多解析一次 JSON
        if (utils.isDebugEnabled()) {
            utils.debugLog(
                    "收到来自 {} 的 {} 消息（原始长度 {}）：{}",
                    address, source, lengthOf(rawJsonMessage), LogSanitizer.sanitize(rawJsonMessage));
        }

        BasePayload basePayload;
        try {
            basePayload = gson.fromJson(rawJsonMessage, BasePayload.class);
        } catch (JsonParseException e) {
            // 请求体不是合法 JSON → 调用方错误（400），不是服务端内部错误
            this.logger.warn(
                    "解析来自 {} 的 {} 消息失败：请求体不是合法 JSON（原始长度 {}）", address, source, lengthOf(rawJsonMessage));
            return Response.failed(ProtocolConstants.Status.BAD_REQUEST, ProtocolConstants.Message.PARSE_MESSAGE_FAILED);
        } catch (RuntimeException e) {
            this.logger.error("解析来自 {} 的 {} 消息时发生未预期异常", address, source, e);
            return Response.failed(ProtocolConstants.Status.INTERNAL_ERROR, ProtocolConstants.Message.PARSE_MESSAGE_FAILED);
        }

        if (basePayload == null) {
            this.logger.warn("解析来自 {} 的 {} 消息失败：请求体为 null", address, source);
            return Response.failed(ProtocolConstants.Status.BAD_REQUEST, ProtocolConstants.Message.PARSE_MESSAGE_FAILED);
        }

        Response response = this.parseAndHandle(basePayload, new ProtocolRequestContext(connectionId));
        response.setApi(basePayload.getApi());
        response.setEcho(basePayload.getEcho());
        return response;
    }

    /**
     * 业务处理核心：接收原始 JSON 字符串并解析与处理
     *
     * @return Response 处理结果
     */
    public Response parseAndHandle(BasePayload basePayload) {
        return parseAndHandle(basePayload, ProtocolRequestContext.EMPTY);
    }

    /**
     * 业务处理核心（带请求上下文）
     *
     * @param basePayload 协议负载
     * @param context     请求上下文
     * @return Response 处理结果
     */
    public Response parseAndHandle(BasePayload basePayload, ProtocolRequestContext context) {
        return protocolRouter.route(basePayload, context);
    }

    private static int lengthOf(String rawJsonMessage) {
        return rawJsonMessage == null ? 0 : rawJsonMessage.length();
    }

    /**
     * 生成可安全写入 debug 日志的消息描述：先按字段脱敏，再按长度截断
     *
     * @param rawJsonMessage 原始消息
     * @return 脱敏并截断后的文本
     */
    private String describeForLog(String rawJsonMessage) {
        return LogSanitizer.sanitize(rawJsonMessage);
    }
}
