package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import java.util.Objects;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.payload.CommandPayload;
import io.github.theword.queqiao.core.protocol.RconCommandExecutor;
import io.github.theword.queqiao.core.response.RconCommandError;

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
            this.logger.warn("收到空的 Rcon 命令，已拒绝");
            throw ProtocolException.badRequest(ProtocolConstants.Message.RCON_COMMAND_EMPTY);
        }

        try {
            String result = this.rconCommandExecutor.execute(command);
            this.logger.info("已通过 Rcon 执行命令（长度 {}）", command.length());
            return result;
        } catch (RconException e) {
            String errorMessage = e.getMessage() != null ? e.getMessage() : ProtocolConstants.Message.FAILED;
            RconCommandError errorData = new RconCommandError(command, errorMessage);

            if (e.getKind() == RconException.Kind.INVALID_COMMAND) {
                throw ProtocolException.badRequest(errorMessage, errorData);
            }

            if (e.getKind() == RconException.Kind.DISABLED || e.getKind() == RconException.Kind.DISCONNECTED) {
                this.logger.warn("Rcon 暂不可用（{}）", e.getKind());
                throw ProtocolException.serviceUnavailable(errorMessage, errorData);
            }

            this.logger.warn("Rcon 命令执行失败：{}", e.getKind());
            throw ProtocolException.internalError(errorMessage, errorData);
        }
    }
}
