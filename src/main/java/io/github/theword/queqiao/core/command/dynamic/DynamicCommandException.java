package io.github.theword.queqiao.core.command.dynamic;

/**
 * 动态命令操作异常
 *
 * <p>携带失败类别，由协议层映射为对应状态码（400 / 404 / 409 / 503）。
 *
 * @since 0.9.0
 */
public final class DynamicCommandException extends RuntimeException {

    /**
     * 失败类别
     */
    public enum Kind {
        /**
         * 请求不合法（名称、结构、数量超限等）
         */
        INVALID,
        /**
         * 命令名冲突或属于保留名
         */
        CONFLICT,
        /**
         * 目标命令不存在
         */
        NOT_FOUND,
        /**
         * 平台不支持或同步 / 持久化失败
         */
        UNAVAILABLE
    }

    private final Kind kind;

    public DynamicCommandException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }

    public static DynamicCommandException invalid(String message) {
        return new DynamicCommandException(Kind.INVALID, message);
    }

    public static DynamicCommandException conflict(String message) {
        return new DynamicCommandException(Kind.CONFLICT, message);
    }

    public static DynamicCommandException notFound(String message) {
        return new DynamicCommandException(Kind.NOT_FOUND, message);
    }

    public static DynamicCommandException unavailable(String message) {
        return new DynamicCommandException(Kind.UNAVAILABLE, message);
    }
}
