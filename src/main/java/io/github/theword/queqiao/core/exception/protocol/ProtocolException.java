package io.github.theword.queqiao.core.exception.protocol;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.QueQiaoException;

public class ProtocolException extends QueQiaoException {
    private final int code;
    private final Object data;

    public ProtocolException(int code, String message) {
        this(code, message, null);
    }

    public ProtocolException(int code, String message, Object data) {
        super(message);
        this.code = code;
        this.data = data;
    }

    public int getCode() {
        return code;
    }

    public Object getData() {
        return data;
    }

    public static ProtocolException badRequest(String message) {
        return new ProtocolException(ProtocolConstants.Status.BAD_REQUEST, message);
    }

    public static ProtocolException badRequest(String message, Object data) {
        return new ProtocolException(ProtocolConstants.Status.BAD_REQUEST, message, data);
    }

    public static ProtocolException internalError(String message) {
        return new ProtocolException(ProtocolConstants.Status.INTERNAL_ERROR, message);
    }

    public static ProtocolException internalError(String message, Object data) {
        return new ProtocolException(ProtocolConstants.Status.INTERNAL_ERROR, message, data);
    }

    /**
     * 资源不存在（如查询的玩家不在线）
     *
     * <p>注意与"api 未注册"区分：后者由 {@code ProtocolRouter} 直接构造 404 响应，
     * 不经过本类。本工厂用于<b>请求合法但目标对象不存在</b>的场景。
     *
     * @param message 错误信息
     * @return 状态码为 404 的异常
     */
    public static ProtocolException notFound(String message) {
        return new ProtocolException(ProtocolConstants.Status.NOT_FOUND, message);
    }

    /**
     * 资源冲突（如动态命令名冲突或属于保留名）
     *
     * @param message 错误信息
     * @return 状态码为 409 的异常
     */
    public static ProtocolException conflict(String message) {
        return new ProtocolException(ProtocolConstants.Status.CONFLICT, message);
    }

    /**
     * 服务暂不可用（如 Rcon 未启用 / 未连接）
     *
     * @param message 错误信息
     * @param data    附加数据
     * @return 状态码为 503 的异常
     */
    public static ProtocolException serviceUnavailable(String message, Object data) {
        return new ProtocolException(ProtocolConstants.Status.SERVICE_UNAVAILABLE, message, data);
    }
}
