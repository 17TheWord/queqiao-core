package io.github.theword.queqiao.core.extension;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.api.Api;

/**
 * Runtime 提供的受控 API 注册上下文，仅在装配期开放；关闭后不再接受注册。不暴露 Runtime 或传输层资源。
 *
 * @since 0.7.0-beta.3
 */
public interface QueQiaoExtensionContext {

    /** 获取宿主在构建时选择的日志出口。 */
    Logger getLogger();

    /**
     * 装配期间向 Runtime 注册非空 API；与内置或其他扩展重名时构造路由失败。
     *
     * @param api 要注册的 API
     * @throws NullPointerException  如果 api 为 null
     * @throws IllegalStateException 如果注册阶段已经结束（Context 已被 seal）
     */
    void registerApi(Api<?, ?> api);
}
