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
import java.util.Map;
import java.util.Objects;

/**
 * 传输无关的协议分发入口，由同一 Runtime 的连接共享。路由表构造后只读，分发门控使用短锁，业务在锁外执行。非法 JSON 返回 400；日志脱敏仅对已识别 JSON 字段尽力处理。
 *
 * @since 0.6.11
 */
public class HandleProtocolMessage {

    private final Gson gson;
    private final Logger logger;
    private final ProtocolRouter protocolRouter;

    /** Runtime 注入的日志辅助工具。 */
    private final RuntimeUtils utils;

    /** 暂停时先关闭分发门控再停止连接。检查与进入在同一临界区，已进入的请求在锁外继续执行，不等待其完成。 */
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

    /** @return 分发所用的注册名到主名的只读映射，包含别名 */
    public Map<String, String> registeredRouteNames() {
        return protocolRouter.registeredRouteNames();
    }

    /** 消息来源枚举 */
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
     * 计算连接归属标识。服务端使用远端 host:port，出站客户端每次握手使用独立标识。
     *
     * @param webSocket WebSocket 实例，允许为 null
     * @return 连接标识；webSocket 为 null 时返回 null
     */
    public static String connectionIdOf(WebSocket webSocket) {
        if (webSocket == null) {
            return null;
        }
        if (webSocket instanceof WsClient) {
            return ((WsClient) webSocket).getConnectionId();
        }
        if (webSocket.getRemoteSocketAddress() != null) {
            return "server:" + webSocket.getRemoteSocketAddress().getHostString()
                    + ":" + webSocket.getRemoteSocketAddress().getPort();
        }
        return "server:unknown-" + System.identityHashCode(webSocket);
    }

    /**
     * 预留 HTTP JSON 入口，当前未接入 HTTP 传输层。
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

    /** 重新开放协议分发入口（幂等） */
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
     * 将已解析的协议负载交给路由器处理。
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
     * 生成调试日志的部分脱敏与截断文本，无法保证任意敏感内容均被遮蔽。
     *
     * @param rawJsonMessage 原始消息
     * @return 脱敏并截断后的文本
     */
    private String describeForLog(String rawJsonMessage) {
        return LogSanitizer.sanitize(rawJsonMessage);
    }
}
