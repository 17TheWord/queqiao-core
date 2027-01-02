package io.github.theword.queqiao.core.platform;

/**
 * 平台结果枚举，不直接依赖协议类型或 HTTP-like 状态码。
 *
 * @since 0.7.0
 */
public enum PlatformResultCode {

    /** 操作成功 */
    SUCCESS,

    /**
     * 目标玩家不存在
     *
     * <p>由平台在查找阶段判定；与"请求里没给目标"（{@code INVALID_ARGUMENT}）是两回事。
     */
    PLAYER_NOT_FOUND,

    /**
     * 参数不合法
     *
     * <p>例如命令内容为空。属于调用方的问题。
     */
    INVALID_ARGUMENT,

    /**
     * 平台不支持该能力
     *
     * <p>典型场景：平台没有覆盖标题 / ActionBar 等可选原语。
     */
    UNSUPPORTED,

    /**
     * 其它失败
     *
     * <p>平台侧执行时发生的、无法归入以上分类的错误。
     */
    FAILED,
    /** 调用者无权执行。 */
    PERMISSION_DENIED,
    /** 操作与当前状态冲突。 */
    CONFLICT,
    /** 平台侧功能已禁用。 */
    DISABLED,
    /** 平台侧服务暂时不可用。 */
    UNAVAILABLE
}
