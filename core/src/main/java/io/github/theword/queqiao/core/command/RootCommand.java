package io.github.theword.queqiao.core.command;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.command.builtin.CallbackCommand;
import io.github.theword.queqiao.core.command.builtin.ClientCommand;
import io.github.theword.queqiao.core.command.builtin.HelpCommand;
import io.github.theword.queqiao.core.command.builtin.ReloadCommand;
import io.github.theword.queqiao.core.command.builtin.ServerCommand;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.constant.BaseConstant;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.runtime.ReloadResult;
import io.github.theword.queqiao.core.utils.WebsocketManager;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 装配 /queqiao 根节点及内置子命令。依赖用 Supplier 延迟获取，平台通过路由器映射到原生命令系统。
 *
 * @since 0.5.0
 */
public class RootCommand<NCS> extends CommandNode<NCS> {

    /**
     * 构造根命令（使用空事件发布器，callback 命令不会发布事件）
     *
     * @param logger            日志实现，不得为 null
     * @param configSupplier    配置运行时状态供应商，不得为 null；取值时尚未就绪可返回 null
     * @param websocketSupplier WebSocket 管理器供应商，不得为 null；取值时尚未就绪可返回 null
     * @param reloadAction      触发 Runtime 重载的动作，返回重载结果，不得为 null；
     *                          {@code get()} 返回 null 表示运行时尚未就绪
     */
    public RootCommand(
            Logger logger,
            Supplier<Config> configSupplier,
            Supplier<WebsocketManager> websocketSupplier,
            Supplier<ReloadResult> reloadAction) {
        this(logger, configSupplier, websocketSupplier, reloadAction, event -> {
        });
    }

    /**
     * 构造带事件发布器的根命令
     *
     * @param logger            日志实现，不得为 null
     * @param configSupplier    配置运行时状态供应商，不得为 null；取值时尚未就绪可返回 null
     * @param websocketSupplier WebSocket 管理器供应商，不得为 null；取值时尚未就绪可返回 null
     * @param reloadAction      触发 Runtime 重载的动作，返回重载结果，不得为 null；
     *                          {@code get()} 返回 null 表示运行时尚未就绪
     * @param eventPublisher    事件发布器，不得为 null；供隐藏 callback 命令发布
     *                          {@link io.github.theword.queqiao.core.event.PlayerCallbackEvent}
     */
    public RootCommand(
            Logger logger,
            Supplier<Config> configSupplier,
            Supplier<WebsocketManager> websocketSupplier,
            Supplier<ReloadResult> reloadAction,
            Consumer<BaseEvent> eventPublisher) {
        super(logger);
        Objects.requireNonNull(eventPublisher, "eventPublisher");
        addChild(new HelpCommand<>(logger));
        addChild(new ReloadCommand<>(logger, reloadAction));
        addChild(new ServerCommand<>(logger, configSupplier, websocketSupplier));
        addChild(new ClientCommand<>(logger, configSupplier, websocketSupplier));
        addChild(new CallbackCommand<>(logger, eventPublisher));
    }

    /**
     * 获取命令名称
     *
     * @return 命令名称（queqiao）
     */
    @Override
    public String getName() {
        return BaseConstant.COMMAND_HEADER;
    }

    /**
     * 获取命令描述
     *
     * @return 命令描述
     */
    @Override
    public String getDescription() {
        return "QueQiao Tool 主命令";
    }

    /**
     * 执行命令
     *
     * @param context 命令执行上下文
     * @param args            命令参数
     */
    @Override
    protected void onExecute(CommandExecutionContext<NCS> context, List<String> args) {
        context.reply("请使用帮助命令查看可用子命令：" + BaseConstant.COMMAND_HEADER + " help");
    }
}
