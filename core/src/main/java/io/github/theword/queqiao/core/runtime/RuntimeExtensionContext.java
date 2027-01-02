package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.extension.QueQiaoExtensionContext;

import java.util.List;
import java.util.Objects;

/**
 * Runtime 内部的扩展注册上下文。装配线程追加 API，seal 后的注册检查抛异常；volatile 确保结束状态可见，不支持并发注册与封闭。
 */
final class RuntimeExtensionContext implements QueQiaoExtensionContext {

    private final Logger logger;
    private final List<Api<?, ?>> apis;

    /** 注册阶段是否仍开放；{@code false} 表示已 seal */
    private volatile boolean open = true;

    /**
     * @param apis Runtime 正在装配的 API 列表，不得为 null
     */
    RuntimeExtensionContext(List<Api<?, ?>> apis, Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.apis = Objects.requireNonNull(apis, "apis");
    }

    @Override
    public Logger getLogger() { return logger; }

    @Override
    public void registerApi(Api<?, ?> api) {
        if (!open) {
            throw new IllegalStateException("Extension registration phase has already ended");
        }
        apis.add(Objects.requireNonNull(api, "api"));
    }

    /** 关闭注册阶段；幂等 */
    void seal() {
        open = false;
    }
}
