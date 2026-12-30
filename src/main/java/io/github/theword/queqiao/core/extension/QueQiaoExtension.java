package io.github.theword.queqiao.core.extension;

/**
 * 由平台发现并创建的 Runtime 扩展，装配期同步注册 API。扩展不拥有 Runtime 或传输资源；装配结束后不再允许注册，当前不支持运行期卸载。
 *
 * @since 0.7.0-beta.3
 */
public interface QueQiaoExtension {

    /**
     * 在 Runtime 装配期注册扩展能力。异常使 Runtime 创建失败。
     *
     * @param context 由当前 QueQiao Runtime 提供的扩展上下文，不得为 null
     */
    void register(QueQiaoExtensionContext context);
}
