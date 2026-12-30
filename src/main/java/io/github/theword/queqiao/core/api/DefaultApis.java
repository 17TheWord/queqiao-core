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
 * 内置 API 装配器。基础批次包含 11 个 API；注入动态命令服务时另含注册与注销接口。返回列表交给路由器，可按需裁剪或追加。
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
     * 构建内置 API，send_command 每次调用通过 Supplier 获取当前配置。
     *
     * @param platformContext       平台上下文，不得为 null
     * @param serverStatusCollector 状态采集器，供 get_status 使用
     * @param rconCommandExecutor   RCON 执行器，供 send_rcon_command 使用
     * @param configSupplier        配置供应商，不得为 null；返回值不得为 null
     * @param logger                日志实现；显式传入而非在 Api 内部静态获取，
     * 以保持"不访问静态全局状态"的约束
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
     * 构建包含 register_command 和 unregister_command 的内置 API 列表。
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
