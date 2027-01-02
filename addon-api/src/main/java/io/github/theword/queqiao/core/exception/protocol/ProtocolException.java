package io.github.theword.queqiao.core.exception.protocol;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.QueQiaoException;
import io.github.theword.queqiao.core.response.ProtocolError;

import java.util.regex.Pattern;

/** 显式业务失败。对外文案和详情必须由 API 提供安全值，不能传入原始请求或异常。 */
public class ProtocolException extends QueQiaoException {
    private static final Pattern CUSTOM = Pattern.compile("[a-z][a-z0-9_.-]{0,62}:[A-Z][A-Z0-9_]{0,62}");
    private final int code;
    private final String errorCode;
    private final Object data;

    public ProtocolException(int code, String message) {
        this(code, message, null);
    }

    public ProtocolException(int code, String message, Object data) {
        this(code, ProtocolError.forCode(code), null, message, data);
    }

    private ProtocolException(int code, ProtocolError error, String id, String message, Object data) {
        super(message == null || message.trim().isEmpty() ? defaultMessage(error) : message);
        this.code = code;
        this.errorCode = id == null && error != null ? error.name() : id;
        this.data = data;
    }

    private static String defaultMessage(ProtocolError error) {
        return error == null ? "请求失败" : error.getMessage();
    }

    public static ProtocolException of(ProtocolError error) {
        return of(error, null);
    }

    public static ProtocolException of(ProtocolError error, String message) {
        return new ProtocolException(error.getCode(), error, null, message, null);
    }

    /** 附属使用自己的命名空间，例如 building:REGION_LOCKED。500 的正文和详情不会发给调用者。 */
    public static ProtocolException custom(ProtocolError category, String id, String message, Object details) {
        if (id == null || !CUSTOM.matcher(id).matches()) {
            throw new IllegalArgumentException("Expected namespace:ERROR_NAME");
        }
        return new ProtocolException(category.getCode(), category, id, message, details);
    }

    public String getErrorCode() { return errorCode; }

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
     * 请求合法但目标资源不存在（404），区别于路由器找不到 API。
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
