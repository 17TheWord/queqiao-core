package io.github.theword.queqiao.core.command;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.runtime.QueQiaoRuntime;
import io.github.theword.queqiao.core.runtime.RuntimeState;
import io.github.theword.queqiao.core.event.base.BaseEvent;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 宿主显式选择的管理命令。普通路由在启动后创建，延迟树可提前交给平台。 */
public final class DefaultCommands {
    private DefaultCommands() {}

    public static <NCS> CommandRouter<NCS> createCommandRouter(QueQiaoRuntime runtime) {
        Objects.requireNonNull(runtime, "runtime");
        return new CommandRouter<>(runtime.getLogger(), runtime.getConfig(), runtime.getWebsocketManager(),
                runtime::reload, runtime::sendEvent);
    }

    /**
     * 构建冻结的延迟命令树，允许启动前注册。配置、Manager 与重载操作执行时通过 Supplier 获取当前 Runtime；重载要求 RUNNING，事件发布由 Runtime 门控。
     *
     * @param logger          日志实现，不得为 null
     * @param runtimeSupplier 当前 Runtime 的供应商，不得为 null；尚未就绪时可返回 null
     * @param <NCS>           平台原生命令来源类型
     * @return 已冻结的完整根命令
     */
    public static <NCS> RootCommand<NCS> createDeferredCommandTree(
            Logger logger,
            Supplier<QueQiaoRuntime> runtimeSupplier) {
        Objects.requireNonNull(logger, "logger");
        Objects.requireNonNull(runtimeSupplier, "runtimeSupplier");

        Consumer<BaseEvent> eventPublisher = event -> {
            QueQiaoRuntime runtime = runtimeSupplier.get();
            if (runtime != null) {
                runtime.sendEvent(event);
            }
        };
        RootCommand<NCS> root = new RootCommand<>(
                logger,
                () -> {
                    QueQiaoRuntime runtime = runtimeSupplier.get();
                    return runtime == null ? null : runtime.getConfig();
                },
                () -> {
                    QueQiaoRuntime runtime = runtimeSupplier.get();
                    return runtime == null ? null : runtime.getWebsocketManager();
                },
                () -> {
                    QueQiaoRuntime runtime = runtimeSupplier.get();
                    if (runtime == null || runtime.getState() != RuntimeState.RUNNING) {
                        return null;
                    }
                    return runtime.reload();
                },
                eventPublisher);
        root.freeze();
        return root;
    }
}
