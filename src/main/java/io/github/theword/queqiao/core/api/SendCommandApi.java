package io.github.theword.queqiao.core.api;

import java.util.Objects;

import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.CommandPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlatformResult;
import org.slf4j.Logger;

/**
 * 发送控制台命令
 *
 * <p>协议名：{@code send_command}。
 *
 * <p>该 Api 依赖平台上下文执行控制台命令，受配置项 {@code command.enable} 控制，
 * <b>默认关闭</b>：关闭时统一返回 503。开启后：
 * <ul>
 *     <li>命令为空（去除首尾空白后，或仅剩前导 {@code /}）→ 400；</li>
 *     <li>命令文本会先去首尾空白，再去掉一个前导 {@code /}，然后交给平台执行；</li>
 *     <li>平台不支持控制台命令 → 503；平台执行失败 → 500；</li>
 *     <li>成功只表示命令已提交执行且未抛出异常，<b>不返回执行输出</b>，也不保证命令业务成功；</li>
 * </ul>
 *
 * <p>需要命令输出或真实执行结果时请使用 {@code send_rcon_command}。
 *
 * <p>日志：不在 INFO 级别记录完整命令内容（可能含密码、token 或玩家隐私）；
 * 完整内容仅在显式开启 debug 时输出。
 */
public final class SendCommandApi extends PlatformApi<CommandPayload, Void> {

    /**
     * 配置来源；为 null 表示历史无配置重载，视为未启用
     */
    private final Config config;

    /**
     * 构造未启用的兼容实例（供旧的 {@code DefaultApis.all} 重载使用）
     *
     * @param logger   日志实现，不得为 null
     * @param platform 平台上下文，不得为 null
     */
    SendCommandApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        super(CommandPayload.class, logger, platform);
        this.config = null;
    }

    /**
     * 构造控制台命令 Api
     *
     * @param logger   日志实现，不得为 null
     * @param platform 平台上下文，不得为 null
     * @param config   配置运行时状态，不得为 null；是否启用按请求实时读取
     */
    public SendCommandApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform, Config config) {
        super(CommandPayload.class, logger, platform);
        this.config = Objects.requireNonNull(config, "config");
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.SEND_COMMAND;
    }

    @Override
    protected Void doExecute(CommandPayload payload) throws ProtocolException {
        if (!isEnabled()) {
            logger.warn("send_command 未启用，已拒绝");
            throw ProtocolException.serviceUnavailable(ProtocolConstants.Message.SEND_COMMAND_DISABLED, null);
        }

        String command = normalizeCommand(payload.getCommand());
        if (command.isEmpty()) {
            logger.warn("收到空的控制台命令，已拒绝");
            throw ProtocolException.badRequest(ProtocolConstants.Message.COMMAND_EMPTY);
        }

        PlatformResult<Void> result = platform.executeConsoleCommand(command);
        requireSuccess(result);

        logger.info("已提交服务端控制台命令（长度 {}）", command.length());
        if (logger.isDebugEnabled()) {
            logger.debug("控制台命令内容（可能含敏感信息，仅 debug 级别输出）：{}", command);
        }
        return null;
    }

    private boolean isEnabled() {
        return config != null && Boolean.TRUE.equals(config.get(ConfigKeys.Command.ENABLE));
    }

    private static String normalizeCommand(String rawCommand) {
        if (rawCommand == null) {
            return "";
        }
        String command = rawCommand.trim();
        if (command.startsWith("/")) {
            command = command.substring(1).trim();
        }
        return command;
    }
}
