package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import java.util.Objects;

import io.github.theword.queqiao.core.platform.AbstractPlatformContext;

/**
 * 平台 API 的兼容基类。内置实现各自保存所需的窄接口；实例跨请求复用，不保存请求状态。
 *
 * @param <P> 负载类型
 * @param <R> 返回类型
 */
public abstract class PlatformApi<P, R> extends Api<P, R> {

    /**
     * 平台上下文
     *
     * <p>旧子类的 protected 构造器仍保证非空。内置 API 仅注入独立能力时此字段为 null。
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
        this(payloadType, logger, (Object) platform);
    }

    // 仅供包内具体实现使用，保留旧子类的字段和构造签名。
    PlatformApi(Class<P> payloadType, Logger logger, Object capability) {
        super(payloadType, logger);
        Objects.requireNonNull(capability, "capability");
        this.platform = capability instanceof AbstractPlatformContext
                ? (AbstractPlatformContext<?, ?, ?>) capability : null;
    }
}
