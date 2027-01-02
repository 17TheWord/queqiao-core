package io.github.theword.queqiao.core.api;

import java.util.Objects;
import java.util.function.Supplier;

import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.CommandPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.ConsoleCommands;
import io.github.theword.queqiao.core.platform.PlatformResult;
import org.slf4j.Logger;

/**
 * 发送控制台命令（send_command），默认关闭（503）。去除首尾空白和一个前导斜杠，空命令返回 400。成功无执行输出，不保证命令业务成功；重复请求不去重。完整命令仅在 debug 日志输出。
 */
public final class SendCommandApi extends PlatformApi<CommandPayload, Void> {

    private final ConsoleCommands capability;

    /** 配置来源；返回 null 表示未启用（兼容旧的无配置构造） */
    private final Supplier<Config> configSupplier;

    /**
     * 构造未启用的兼容实例（供旧的 {@code DefaultApis.all} 重载使用）
     *
     * @param logger   日志实现，不得为 null
     * @param platform 平台上下文，不得为 null
     */
    SendCommandApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        super(CommandPayload.class, logger, platform);
        this.capability = platform;
        this.configSupplier = () -> null;
    }

    /**
     * 构造控制台命令 Api（固定配置实例）
     *
     * @param logger   日志实现，不得为 null
     * @param platform 平台上下文，不得为 null
     * @param config   配置运行时状态，不得为 null；是否启用按请求实时读取
     */
    public SendCommandApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform, Config config) {
        this(logger, (ConsoleCommands) platform, config);
    }

    public SendCommandApi(Logger logger, ConsoleCommands platform, Config config) {
        this(logger, platform, fixedConfigSupplier(config));
    }

    /**
     * 构造控制台命令 Api（动态配置供应商）
     *
     * <p>适合运行时会替换 {@link Config} 实例的宿主：每次请求都会通过 Supplier 读取当前配置。
     *
     * @param logger         日志实现，不得为 null
     * @param platform       平台上下文，不得为 null
     * @param configSupplier 配置供应商，不得为 null；每次返回的配置不得为 null
     */
    public SendCommandApi(
            Logger logger, AbstractPlatformContext<?, ?, ?> platform, Supplier<Config> configSupplier) {
        this(logger, (ConsoleCommands) platform, configSupplier);
    }

    public SendCommandApi(Logger logger, ConsoleCommands platform, Supplier<Config> configSupplier) {
        super(CommandPayload.class, logger, platform);
        this.capability = platform;
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
    }

    private static Supplier<Config> fixedConfigSupplier(Config config) {
        Config fixed = Objects.requireNonNull(config, "config");
        return () -> fixed;
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.SEND_COMMAND;
    }

    @Override
    protected Void doExecute(CommandPayload payload) throws ProtocolException {
        Config config = configSupplier.get();
        if (config == null || !Boolean.TRUE.equals(config.get(ConfigKeys.Command.ENABLE))) {
            logger.warn("send_command 未启用，已拒绝");
            throw ProtocolException.serviceUnavailable(ProtocolConstants.Message.SEND_COMMAND_DISABLED, null);
        }

        String command = normalizeCommand(payload.getCommand());
        if (command.isEmpty()) {
            logger.warn("收到空的控制台命令，已拒绝");
            throw ProtocolException.badRequest(ProtocolConstants.Message.COMMAND_EMPTY);
        }

        PlatformResult<Void> result = capability.executeConsoleCommand(command);
        requireSuccess(result);

        logger.info("已提交服务端控制台命令（长度 {}）", command.length());
        if (logger.isDebugEnabled()) {
            logger.debug("控制台命令内容（可能含敏感信息，仅 debug 级别输出）：{}", command);
        }
        return null;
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
