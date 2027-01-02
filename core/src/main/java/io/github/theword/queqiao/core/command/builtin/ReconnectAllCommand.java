package io.github.theword.queqiao.core.command.builtin;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.command.CommandExecutionContext;
import io.github.theword.queqiao.core.command.CommandNode;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 使用注入的重连操作请求所有客户端重新连接。
 *
 * @param <NCS> Native Command Source，平台原生命令来源类型
 */
public class ReconnectAllCommand<NCS> extends CommandNode<NCS> {

    /** 触发"强制重连全部客户端"的动作，由 {@link ReconnectCommand} 在装配时注入 */
    private final Consumer<CommandExecutionContext<NCS>> reconnectAllAction;

    /**
     * @param logger             日志实现，不得为 null
     * @param reconnectAllAction 触发强制重连的动作，不得为 null
     */
    public ReconnectAllCommand(Logger logger, Consumer<CommandExecutionContext<NCS>> reconnectAllAction) {
        super(logger);
        this.reconnectAllAction = Objects.requireNonNull(reconnectAllAction, "reconnectAllAction");
    }

    /**
     * 获取命令名称
     *
     * @return all
     */
    @Override
    public String getName() {
        return "all";
    }

    /**
     * 获取命令描述
     *
     * @return 重连所有客户端
     */
    @Override
    public String getDescription() {
        return "强制重连所有客户端";
    }

    /**
     * 执行命令
     *
     * @param context 本次命令调用的执行上下文
     * @param args    命令参数
     */
    @Override
    protected void onExecute(CommandExecutionContext<NCS> context, List<String> args) {
        reconnectAllAction.accept(context);
    }
}
