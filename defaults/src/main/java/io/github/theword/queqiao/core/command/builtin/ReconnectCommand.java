package io.github.theword.queqiao.core.command.builtin;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.command.CommandExecutionContext;
import io.github.theword.queqiao.core.command.CommandNode;
import io.github.theword.queqiao.core.constant.CommandConstant;
import io.github.theword.queqiao.core.utils.Tool;
import io.github.theword.queqiao.core.utils.WebsocketManager;
import io.github.theword.queqiao.core.websocket.WsClient;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public class ReconnectCommand<NCS> extends CommandNode<NCS> {

    /** WebSocket 管理器供应商（命令执行时才取值，因此命令树可在 Runtime 启动前构建） */
    private final Supplier<WebsocketManager> websocketSupplier;

    public ReconnectCommand(
            Logger logger,
            Supplier<WebsocketManager> websocketSupplier) {
        super(logger);
        this.websocketSupplier = Objects.requireNonNull(websocketSupplier, "websocketSupplier");
        addChild(new ReconnectAllCommand<>(logger, context -> reconnect(context, true)));
    }

    /**
     * 获取命令名称
     *
     * @return reconnect
     */
    @Override
    public String getName() {
        return "reconnect";
    }

    /**
     * 获取命令描述
     *
     * @return 重新连接 Websocket Clients
     */
    @Override
    public String getDescription() {
        return "重新连接断开的 Websocket Clients";
    }

    /**
     * 获取命令用法（添加参数说明）
     *
     * @return 使用说明
     */
    @Override
    public String getUsage() {
        return getFullPath();
    }

    /**
     * 重连 WebSocket 客户端 reconnect 命令调用
     *
     * @param context 命令执行上下文
     * @param args            命令参数
     */
    @Override
    protected void onExecute(CommandExecutionContext<NCS> context, List<String> args) {
        reconnect(context, false);
    }

    /**
     * 安排客户端重连。all 为 false 时只处理未打开的客户端，为 true 时也重连健康连接；返回不代表连接成功。
     *
     * @param context 命令执行上下文
     * @param all             是否强制重连全部客户端
     */
    public void reconnect(CommandExecutionContext<NCS> context, boolean all) {
        WebsocketManager websocketManager = websocketSupplier.get();
        if (websocketManager == null) {
            context.reply(CommandConstant.RUNTIME_NOT_READY);
            return;
        }

        context.reply(all ? CommandConstant.RECONNECT_ALL_CLIENT : CommandConstant.RECONNECT_NOT_OPEN_CLIENT);

        List<WsClient> wsClientList = websocketManager.getWsClientList();

        int alreadyOpenCount = 0;
        for (WsClient wsClient : wsClientList) {
            if (!all && wsClient.isOpen()) {
                alreadyOpenCount++;
                continue;
            }
            wsClient.reconnectNow();
            context.reply(Tool.format(CommandConstant.RECONNECT_MESSAGE, wsClient.getURI()));
        }

        if (alreadyOpenCount == wsClientList.size()) {
            context.reply(CommandConstant.RECONNECT_NO_CLIENT_NEED_RECONNECT);
        }
        context.reply(CommandConstant.RECONNECTED);
    }
}
