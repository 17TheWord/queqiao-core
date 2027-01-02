package io.github.theword.queqiao.core.command.builtin;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.command.CommandExecutionContext;
import io.github.theword.queqiao.core.command.CommandNode;
import io.github.theword.queqiao.core.constant.CommandConstant;
import io.github.theword.queqiao.core.runtime.ReloadResult;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** 执行注入的 Runtime 重载操作，并向命令来源展示 ReloadResult 的进度消息。 */
public class ReloadCommand<NCS> extends CommandNode<NCS> {

    /** 重载动作。返回 null 表示 Runtime 未就绪，命令树可在启动前装配。 */
    private final Supplier<ReloadResult> reloadAction;

    public ReloadCommand(
            Logger logger,
            Supplier<ReloadResult> reloadAction) {
        super(logger);
        this.reloadAction = Objects.requireNonNull(reloadAction, "reloadAction");
    }

    /**
     * 获取命令名称
     *
     * @return reload
     */
    @Override
    public String getName() {
        return "reload";
    }

    /**
     * 获取命令描述
     *
     * @return 重载配置文件并重新连接所有 Websocket Client
     */
    @Override
    public String getDescription() {
        return "重载配置文件并重新连接所有 Websocket Client";
    }

    /**
     * 重载 WebSocket reload 命令调用
     *
     * <p>先逐条回显 Runtime 返回的进度消息，再回显本命令自己的完成提示——
     * 与迁移前的消息顺序保持一致。
     *
     * @param context 命令执行上下文
     * @param args   命令参数
     */
    @Override
    protected void onExecute(CommandExecutionContext<NCS> context, List<String> args) {
        ReloadResult result = reloadAction.get();
        if (result == null) {
            context.reply(CommandConstant.RUNTIME_NOT_READY);
            return;
        }
        for (String message : result.getMessages()) {
            context.reply(message);
        }
        context.reply(CommandConstant.RELOAD_CONFIG);
    }
}
