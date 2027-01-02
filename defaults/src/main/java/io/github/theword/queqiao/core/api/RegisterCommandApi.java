package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandDefinition;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandException;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandPayloadMapper;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandService;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.response.ProtocolError;
import io.github.theword.queqiao.core.platform.PlatformResultCode;
import io.github.theword.queqiao.core.payload.RegisterCommandPayload;
import io.github.theword.queqiao.core.protocol.ProtocolRequestContext;

import java.util.Objects;

/**
 * 在 /queqiao 下注册或更新动态命令（register_command）。业务由对接端处理，player_command 是平台监听事件，不是执行成功凭证。
 * 成功 200，定义非法 400，名称冲突 409，不支持或同步/持久化失败 503。
 *
 * @since 0.8.1
 */
public final class RegisterCommandApi extends Api<RegisterCommandPayload, String> {

    private final DynamicCommandService dynamicCommandService;

    public RegisterCommandApi(Logger logger, DynamicCommandService dynamicCommandService) {
        super(RegisterCommandPayload.class, logger);
        this.dynamicCommandService = Objects.requireNonNull(dynamicCommandService, "dynamicCommandService");
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.REGISTER_COMMAND;
    }

    @Override
    protected String doExecute(RegisterCommandPayload payload) throws ProtocolException {
        return doExecute(payload, ProtocolRequestContext.EMPTY);
    }

    @Override
    protected String doExecute(RegisterCommandPayload payload, ProtocolRequestContext context)
            throws ProtocolException {
        DynamicCommandDefinition definition;
        try {
            definition = DynamicCommandPayloadMapper.toDefinition(payload);
        } catch (IllegalArgumentException e) {
            throw ProtocolException.badRequest("动态命令定义不合法");
        }

        try {
            return dynamicCommandService.register(definition, context.getConnectionId());
        } catch (DynamicCommandException e) {
            throw mapDynamicException(e);
        }
    }

    /**
     * 把动态命令异常映射为协议异常
     *
     * @param exception 动态命令异常
     * @return 协议异常
     */
    static ProtocolException mapDynamicException(DynamicCommandException exception) {
        switch (exception.getKind()) {
            case INVALID:
                return ProtocolException.badRequest("动态命令定义不合法");
            case CONFLICT:
                return ProtocolException.conflict(ProtocolConstants.Message.DYNAMIC_COMMAND_CONFLICT);
            case NOT_FOUND:
                return ProtocolException.of(ProtocolError.COMMAND_NOT_FOUND);
            case UNAVAILABLE:
            default:
                // 旧平台的通用同步失败需回滚并重试，保留 503。
                PlatformResultCode platform = exception.getPlatformCode();
                if (platform != null && platform != PlatformResultCode.FAILED) {
                    return ProtocolException.of(ProtocolError.fromPlatform(platform));
                }
                return ProtocolException.of(ProtocolError.SERVICE_UNAVAILABLE,
                        ProtocolConstants.Message.DYNAMIC_COMMAND_UNAVAILABLE);
        }
    }
}
