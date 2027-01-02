package io.github.theword.queqiao.core.platform;

import java.util.Objects;

/**
 * 平台操作结果，不依赖协议层。字段引用不可变，data 自身的线程安全由提供方保证；API 层负责状态码映射。
 *
 * @param <T> 成功时的数据类型；无数据时用 {@link Void}
 * @since 0.7.0
 */
public final class PlatformResult<T> {

    private final PlatformResultCode code;
    private final String message;
    private final T data;

    private PlatformResult(PlatformResultCode code, String message, T data) {
        this.code = Objects.requireNonNull(code, "code");
        this.message = message;
        this.data = data;
    }

    /**
     * 构造成功结果
     *
     * @param data 成功数据，允许为 null（{@link Void} 场景）
     * @param <T>  数据类型
     * @return 成功结果
     */
    public static <T> PlatformResult<T> success(T data) {
        return new PlatformResult<>(PlatformResultCode.SUCCESS, null, data);
    }

    /**
     * 构造带说明的成功结果
     *
     * @param data    成功数据，允许为 null
     * @param message 说明信息，可为 null
     * @param <T>     数据类型
     * @return 成功结果
     */
    public static <T> PlatformResult<T> success(T data, String message) {
        return new PlatformResult<>(PlatformResultCode.SUCCESS, message, data);
    }

    /**
     * 构造失败结果
     *
     * @param code    失败结果码，不得为 null 且不应为 {@link PlatformResultCode#SUCCESS}
     * @param message 失败说明，可为 null
     * @param <T>     数据类型（失败时 data 恒为 null）
     * @return 失败结果
     */
    public static <T> PlatformResult<T> failure(PlatformResultCode code, String message) {
        Objects.requireNonNull(code, "code");
        if (code == PlatformResultCode.SUCCESS) {
            throw new IllegalArgumentException(
                    "failure(...) 不接受 SUCCESS —— 成功结果请使用 success(...)，"
                            + "否则会产生「看似失败实为成功」的非法状态");
        }
        return new PlatformResult<>(code, message, null);
    }

    /**
     * @return 结果码
     */
    public PlatformResultCode getCode() {
        return code;
    }

    /**
     * @return 说明信息，可为 null
     */
    public String getMessage() {
        return message;
    }

    /**
     * @return 成功数据；失败时为 null
     */
    public T getData() {
        return data;
    }

    /**
     * @return 是否成功
     */
    public boolean isSuccess() {
        return code == PlatformResultCode.SUCCESS;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PlatformResult)) {
            return false;
        }
        PlatformResult<?> other = (PlatformResult<?>) o;
        return code == other.code
                && Objects.equals(message, other.message)
                && Objects.equals(data, other.data);
    }

    @Override
    public int hashCode() {
        return Objects.hash(code, message, data);
    }

    @Override
    public String toString() {
        return "PlatformResult{code=" + code
                + ", message=" + message
                + ", data=" + data
                + '}';
    }
}
