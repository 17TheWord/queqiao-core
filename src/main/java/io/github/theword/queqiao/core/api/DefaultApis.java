package io.github.theword.queqiao.core.api;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import io.github.theword.queqiao.core.command.dynamic.DynamicCommandService;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.protocol.RconCommandExecutor;
import io.github.theword.queqiao.core.protocol.handler.status.ServerStatusCollector;
import org.slf4j.Logger;

/**
 * 内置 API 的默认批次
 *
 * <p>core 提供一整套现成的协议实现。是否使用、使用哪些，由使用方决定——
 * 把 {@link #all} 的返回值直接交给 {@code ProtocolRouter} 即全部启用；
 * 想裁剪就从列表里删，想扩展就往列表里加。
 *
 * <pre>
 * // 全都要
 * new ProtocolRouter(logger, DefaultApis.all(ctx, status, rcon, config, logger));
 *
 * // 只要广播
 * new ProtocolRouter(logger, Collections.singletonList(new BroadcastApi(logger, ctx)));
 *
 * // 默认 + 追加自己的
 * List&lt;Api&lt;?, ?&gt;&gt; apis = new ArrayList&lt;&gt;(DefaultApis.all(ctx, status, rcon, config, logger));
 * apis.add(new MyCustomApi());
 * new ProtocolRouter(logger, apis);
 * </pre>
 *
 * <p><b>默认集合的构成</b>——按"是否依赖平台能力"分两类：
 * <ul>
 *     <li>{@link PlatformApi}（9）：{@code broadcast}（含别名 {@code send_msg}）、
 *         {@code send_title}、{@code send_actionbar}、{@code send_private_msg}、
 *         {@code get_player}、{@code get_player_list}、{@code get_world_list}、{@code get_world}、
 *         {@code send_command}——都需要 {@link AbstractPlatformContext}；</li>
 *     <li>{@link Api}（2）：{@code get_status}、{@code send_rcon_command}
 *         ——分别只依赖状态采集器、RCON 执行器，<b>不</b>要求平台上下文。</li>
 * </ul>
 *
 * <p>{@code send_command} 是否启用由 {@link Config} 中的 {@code command.enable} 实时决定；
 * 旧的四参 {@link #all(AbstractPlatformContext, ServerStatusCollector, RconCommandExecutor, Logger)}
 * 重载保持兼容，但 {@code send_command} 视为未启用（返回 503）。
 *
 * @since 0.7.0
 */
public final class DefaultApis {

    private DefaultApis() {
    }

    /**
     * 构造内置 API 的完整列表（兼容重载，不带配置，{@code send_command} 视为未启用）
     *
     * @param platformContext       平台上下文，不得为 null
     * @param serverStatusCollector 状态采集器，供 get_status 使用
     * @param rconCommandExecutor   RCON 执行器，供 send_rcon_command 使用
     * @param logger                日志实现；显式传入而非在 Api 内部静态获取，
     *                              以保持"不访问静态全局状态"的约束
     * @return 可变的 API 列表，调用方可自由增删
     */
    public static List<Api<?, ?>> all(
            AbstractPlatformContext<?, ?, ?> platformContext,
            ServerStatusCollector serverStatusCollector,
            RconCommandExecutor rconCommandExecutor,
            Logger logger
    ) {
        return build(
                platformContext,
                serverStatusCollector,
                rconCommandExecutor,
                new SendCommandApi(logger, platformContext),
                null,
                logger);
    }

    /**
     * 构造内置 API 的完整列表
     *
     * @param platformContext       平台上下文，不得为 null
     * @param serverStatusCollector 状态采集器，供 get_status 使用
     * @param rconCommandExecutor   RCON 执行器，供 send_rcon_command 使用
     * @param config                配置运行时状态，供 send_command 读取 {@code command.enable}；不得为 null
     * @param logger                日志实现；显式传入而非在 Api 内部静态获取，
     *                              以保持"不访问静态全局状态"的约束
     * @return 可变的 API 列表，调用方可自由增删
     */
    public static List<Api<?, ?>> all(
            AbstractPlatformContext<?, ?, ?> platformContext,
            ServerStatusCollector serverStatusCollector,
            RconCommandExecutor rconCommandExecutor,
            Config config,
            Logger logger
    ) {
        return build(
                platformContext,
                serverStatusCollector,
                rconCommandExecutor,
                new SendCommandApi(logger, platformContext, config),
                null,
                logger);
    }

    /**
     * 构造内置 API 的完整列表（配置通过 Supplier 动态获取）
     *
     * <p>适合运行时会替换 {@code Config} 实例的宿主（例如 {@code QueQiaoRuntime#setConfig}）：
     * {@code SendCommandApi} 每次请求都会从 Supplier 读取当前配置，而不是持有构造时的旧引用。
     *
     * @param platformContext       平台上下文，不得为 null
     * @param serverStatusCollector 状态采集器，供 get_status 使用
     * @param rconCommandExecutor   RCON 执行器，供 send_rcon_command 使用
     * @param configSupplier        配置供应商，不得为 null；返回值不得为 null
     * @param logger                日志实现；显式传入而非在 Api 内部静态获取，
     *                              以保持"不访问静态全局状态"的约束
     * @return 可变的 API 列表，调用方可自由增删
     */
    public static List<Api<?, ?>> all(
            AbstractPlatformContext<?, ?, ?> platformContext,
            ServerStatusCollector serverStatusCollector,
            RconCommandExecutor rconCommandExecutor,
            Supplier<Config> configSupplier,
            Logger logger
    ) {
        return build(
                platformContext,
                serverStatusCollector,
                rconCommandExecutor,
                new SendCommandApi(logger, platformContext, configSupplier),
                null,
                logger);
    }

    /**
     * 构造内置 API 的完整列表（含动态命令 API）
     *
     * <p>与不带 {@code dynamicCommandService} 的重载相比，额外启用
     * {@code register_command} / {@code unregister_command}。
     *
     * @param platformContext        平台上下文，不得为 null
     * @param serverStatusCollector  状态采集器，供 get_status 使用
     * @param rconCommandExecutor    RCON 执行器，供 send_rcon_command 使用
     * @param configSupplier         配置供应商，不得为 null；返回值不得为 null
     * @param logger                 日志实现
     * @param dynamicCommandService  动态命令服务，可为 null（为 null 时不启用动态命令 API）
     * @return 可变的 API 列表，调用方可自由增删
     */
    public static List<Api<?, ?>> all(
            AbstractPlatformContext<?, ?, ?> platformContext,
            ServerStatusCollector serverStatusCollector,
            RconCommandExecutor rconCommandExecutor,
            Supplier<Config> configSupplier,
            Logger logger,
            DynamicCommandService dynamicCommandService
    ) {
        return build(
                platformContext,
                serverStatusCollector,
                rconCommandExecutor,
                new SendCommandApi(logger, platformContext, configSupplier),
                dynamicCommandService,
                logger);
    }

    private static List<Api<?, ?>> build(
            AbstractPlatformContext<?, ?, ?> platformContext,
            ServerStatusCollector serverStatusCollector,
            RconCommandExecutor rconCommandExecutor,
            SendCommandApi sendCommandApi,
            DynamicCommandService dynamicCommandService,
            Logger logger
    ) {
        List<Api<?, ?>> apis = new ArrayList<>();
        apis.add(new BroadcastApi(logger, platformContext));
        apis.add(new SendTitleApi(logger, platformContext));
        apis.add(new SendActionBarApi(logger, platformContext));
        apis.add(new SendPrivateMessageApi(logger, platformContext));
        apis.add(new GetPlayerApi(logger, platformContext));
        apis.add(new GetPlayerListApi(logger, platformContext));
        apis.add(new GetWorldListApi(logger, platformContext));
        apis.add(new GetWorldApi(logger, platformContext));
        apis.add(sendCommandApi);
        apis.add(new SendRconCommandApi(logger, rconCommandExecutor));
        apis.add(new GetStatusApi(logger, serverStatusCollector));
        if (dynamicCommandService != null) {
            apis.add(new RegisterCommandApi(logger, dynamicCommandService));
            apis.add(new UnregisterCommandApi(logger, dynamicCommandService));
        }
        return apis;
    }
}
