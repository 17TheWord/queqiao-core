package io.github.theword.queqiao.core.api;

import java.util.Objects;

import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import org.slf4j.Logger;

/**
 * 依赖平台上下文的协议 API 基类。平台能力由 AbstractPlatformContext 提供；实例跨请求复用，不保存请求状态。
 *
 * @param <P> 负载类型
 * @param <R> 返回类型
 */
public abstract class PlatformApi<P, R> extends Api<P, R> {

    /**
     * 平台上下文
     *
     * <p>由创建方注入，构造时即校验非 null，因此子类可以直接使用而不必再判空。
     */
    protected final AbstractPlatformContext<?, ?, ?> platform;

    /**
     * @param payloadType 负载类型，不得为 null
     * @param logger      日志实现，不得为 null
     * @param platform    平台上下文，不得为 null
     */
    protected PlatformApi(
            Class<P> payloadType,
            Logger logger,
            AbstractPlatformContext<?, ?, ?> platform) {
        super(payloadType, logger);
        this.platform = Objects.requireNonNull(platform, "platform");
    }
}
