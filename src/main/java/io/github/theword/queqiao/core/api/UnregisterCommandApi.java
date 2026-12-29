package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.command.dynamic.DynamicCommandException;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandService;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.UnregisterCommandPayload;
import io.github.theword.queqiao.core.protocol.ProtocolRequestContext;
import org.slf4j.Logger;

import java.util.Objects;

/**
 * 注销动态命令
 *
 * <p>协议名：{@code unregister_command}。
 *
 * <p>状态码：
 * <ul>
 *     <li>200 —— 注销成功，data 为命令名；</li>
 *     <li>400 —— 命令名为空；</li>
 *     <li>404 —— 命令不存在；</li>
 *     <li>409 —— CONNECTION 生命周期的命令由其他连接持有；</li>
 *     <li>503 —— 平台同步 / 持久化失败。</li>
 * </ul>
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
