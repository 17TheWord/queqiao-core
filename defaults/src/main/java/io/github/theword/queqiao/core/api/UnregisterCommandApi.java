package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandException;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandService;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.UnregisterCommandPayload;
import io.github.theword.queqiao.core.protocol.ProtocolRequestContext;

import java.util.Objects;

/**
 * 注销动态命令（unregister_command）。成功返回命令名（200），空名称 400，不存在 404，归属冲突 409，同步或持久化失败 503。
 *
 * @since 0.8.1
 */
public final class UnregisterCommandApi extends Api<UnregisterCommandPayload, String> {

    private final DynamicCommandService dynamicCommandService;

    public UnregisterCommandApi(Logger logger, DynamicCommandService dynamicCommandService) {
        super(UnregisterCommandPayload.class, logger);
        this.dynamicCommandService = Objects.requireNonNull(dynamicCommandService, "dynamicCommandService");
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.UNREGISTER_COMMAND;
    }

    @Override
    protected String doExecute(UnregisterCommandPayload payload) throws ProtocolException {
        return doExecute(payload, ProtocolRequestContext.EMPTY);
    }

    @Override
    protected String doExecute(UnregisterCommandPayload payload, ProtocolRequestContext context)
            throws ProtocolException {
        String name = payload.getName();
        if (name == null || name.trim().isEmpty()) {
            throw ProtocolException.badRequest(ProtocolConstants.Message.COMMAND_NAME_EMPTY);
        }
        try {
            return dynamicCommandService.unregister(name.trim(), context.getConnectionId());
        } catch (DynamicCommandException e) {
            throw RegisterCommandApi.mapDynamicException(e);
        }
    }
}
