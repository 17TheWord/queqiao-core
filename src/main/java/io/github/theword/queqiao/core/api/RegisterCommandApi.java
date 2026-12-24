package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.command.dynamic.DynamicCommandDefinition;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandException;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandPayloadMapper;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandService;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.RegisterCommandPayload;
import io.github.theword.queqiao.core.protocol.ProtocolRequestContext;
import org.slf4j.Logger;

import java.util.Objects;

/**
 * 注册动态命令
 *
 * <p>协议名：{@code register_command}。
 *
 * <p>命令挂在 {@code /queqiao} 下，支持递归子命令与参数补全；执行时不做任何业务，
 * 玩家输入命令后由平台原有的 {@code player_command} 事件照常广播，对接端自行解析处理。
 *
 * <p>状态码：
 * <ul>
 *     <li>200 —— 注册 / 更新成功，data 为命令名；</li>
 *     <li>400 —— 定义不合法（名称、结构、参数、数量超限等）；</li>
 *     <li>409 —— 命令名属于保留名，或被其他在线连接占用；</li>
 *     <li>503 —— 平台不支持动态命令，或同步 / 持久化失败。</li>
 * </ul>
 *
 * @since 0.9.0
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
            throw ProtocolException.badRequest(e.getMessage());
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
        String message = exception.getMessage() == null
                ? ProtocolConstants.Message.FAILED
                : exception.getMessage();
        switch (exception.getKind()) {
            case INVALID:
                return ProtocolException.badRequest(message);
            case CONFLICT:
                return ProtocolException.conflict(message);
            case NOT_FOUND:
                return ProtocolException.notFound(message);
            case UNAVAILABLE:
            default:
                return ProtocolException.serviceUnavailable(message, null);
        }
    }
}
