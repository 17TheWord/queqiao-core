package io.github.theword.queqiao.core.exception.config;

/**
 * 显式识别的配置类型或取值错误。非法值拒绝加载；缺失字段才使用默认值。未预期异常不应伪装为配置错误。
 *
 * @since 0.6.12
 */
public class ConfigValidationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** 出错字段的点分路径，如 {@code websocket_server.port} */
    private final String fieldPath;

    public ConfigValidationException(String fieldPath, String message) {
        super(fieldPath + ": " + message);
        this.fieldPath = fieldPath;
    }

    public ConfigValidationException(String fieldPath, String message, Throwable cause) {
        super(fieldPath + ": " + message, cause);
        this.fieldPath = fieldPath;
    }

    public String getFieldPath() {
        return fieldPath;
    }
}
