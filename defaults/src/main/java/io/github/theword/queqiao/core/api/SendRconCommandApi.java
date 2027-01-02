package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import java.util.Objects;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.response.ProtocolError;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.payload.CommandPayload;
import io.github.theword.queqiao.core.protocol.RconCommandExecutor;

/**
 * 通过 RCON 执行命令并返回输出。空白或超长命令返回 400，禁用/断开返回 503，执行失败返回 500。日志不输出命令正文。
 */
public final class SendRconCommandApi extends Api<CommandPayload, String> {

    private final RconCommandExecutor rconCommandExecutor;

    public SendRconCommandApi(Logger logger, RconCommandExecutor rconCommandExecutor) {
        super(CommandPayload.class, logger);
        this.rconCommandExecutor = Objects.requireNonNull(rconCommandExecutor, "rconCommandExecutor");
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.SEND_RCON_COMMAND;
    }

    @Override
    protected String doExecute(CommandPayload payload) throws ProtocolException {
        String command = payload.getCommand();
        if (command == null || command.trim().isEmpty()) {
            throw ProtocolException.badRequest(ProtocolConstants.Message.RCON_COMMAND_EMPTY);
        }

        try {
            return rconCommandExecutor.execute(command);
        } catch (RconException e) {
            switch (e.getKind()) {
                case INVALID_COMMAND:
                    throw ProtocolException.badRequest("RCON 命令不合法");
                case DISABLED:
                    throw ProtocolException.of(ProtocolError.API_DISABLED, "RCON 功能未启用");
                case DISCONNECTED:
                    throw ProtocolException.of(ProtocolError.SERVICE_UNAVAILABLE, "RCON 未连接");
                default:
                    throw ProtocolException.of(ProtocolError.INTERNAL_ERROR);
            }
        }
    }
}
