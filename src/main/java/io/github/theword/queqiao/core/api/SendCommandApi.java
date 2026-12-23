package io.github.theword.queqiao.core.api;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.function.Supplier;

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
 * <b>默认关闭</b>：关闭时统一返回 503。开启后，如果 WebSocket Server 实际监听在
 * <b>非回环地址</b>且 {@code access_token} 为空，则拒绝执行并返回 503：
 * 否则缺省的空 token 叠加公网监听会变成未认证的远程命令执行。
 * 仅本机回环监听（如默认 {@code 127.0.0.1}）无需设置 token；关闭 WebSocket Server
 * （只使用反向连接）时也不受此前向监听限制。
 *
 * <p>通过校验后：
 * <ul>
 *     <li>命令为空（去除首尾空白后，或仅剩前导 {@code /}）→ 400；</li>
 *     <li>命令文本会先去首尾空白，再去掉一个前导 {@code /}，然后交给平台执行；</li>
 *     <li>平台不支持控制台命令 → 503；平台执行失败 → 500；</li>
 *     <li>成功只表示命令已提交执行且未抛出异常，<b>不返回执行输出</b>，也不保证命令业务成功；</li>
 * </ul>
 *
 * <p>需要命令输出或真实执行结果时请使用 {@code send_rcon_command}。
 *
 * <p><b>重试语义</b>：本接口不提供幂等键，也不会对重复请求去重；客户端在响应丢失后重试可能
 * 让带副作用的命令执行两次，调用方需自行避免盲目重试。
 *
 * <p>日志：不在 INFO 级别记录完整命令内容（可能含密码、token 或玩家隐私）；
 * 与 {@code send_rcon_command} 一致，完整内容仅在显式开启 debug 时输出。
 */
public final class SendCommandApi extends PlatformApi<CommandPayload, Void> {

    /**
     * 配置来源；返回 null 表示未启用（兼容旧的无配置构造）
     */
    private final Supplier<Config> configSupplier;

    /**
     * 构造未启用的兼容实例（供旧的 {@code DefaultApis.all} 重载使用）
     *
     * @param logger   日志实现，不得为 null
     * @param platform 平台上下文，不得为 null
     */
    SendCommandApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        super(CommandPayload.class, logger, platform);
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
        super(CommandPayload.class, logger, platform);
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

        if (isExposedWithoutToken(config)) {
            logger.warn("send_command 已启用，但 WebSocket Server 监听非回环地址且 access_token 为空，已拒绝");
            throw ProtocolException.serviceUnavailable(
                    ProtocolConstants.Message.SEND_COMMAND_REQUIRES_TOKEN, null);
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

    /**
     * 判断当前配置是否构成“非回环监听 + 空 token”的暴露组合
     *
     * <p>判定只针对前向 WebSocket Server（{@code websocket_server.enable=true}）；
     * 监听地址解析失败、通配地址（{@code 0.0.0.0} / {@code ::}）与非回环地址均按暴露处理。
     * 仅回环地址（{@code 127.0.0.1} / {@code ::1} / 解析到回环的 {@code localhost}）视为本地安全。
     *
     * @param config 当前配置
     * @return 是否处于“公网/非回环监听且无 token”的状态
     */
    private static boolean isExposedWithoutToken(Config config) {
        if (!Boolean.TRUE.equals(config.get(ConfigKeys.WebSocket.ENABLE))) {
            return false;
        }
        String accessToken = config.get(ConfigKeys.ACCESS_TOKEN);
        if (accessToken != null && !accessToken.isEmpty()) {
            return false;
        }
        String host = config.get(ConfigKeys.WebSocket.HOST);
        if (host == null || host.trim().isEmpty()) {
            return true;
        }
        Integer port = config.get(ConfigKeys.WebSocket.PORT);
        InetSocketAddress address = new InetSocketAddress(host.trim(), port == null ? 0 : port);
        if (address.isUnresolved()) {
            return true;
        }
        InetAddress resolved = address.getAddress();
        return resolved == null || !resolved.isLoopbackAddress();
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
