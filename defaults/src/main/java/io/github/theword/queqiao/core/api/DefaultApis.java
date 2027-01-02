package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import io.github.theword.queqiao.core.command.dynamic.DynamicCommandService;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlatformMetadata;
import io.github.theword.queqiao.core.platform.Messaging;
import io.github.theword.queqiao.core.platform.WorldQueries;
import io.github.theword.queqiao.core.platform.PlayerQueries;
import io.github.theword.queqiao.core.platform.ConsoleCommands;
import io.github.theword.queqiao.core.protocol.RconCommandExecutor;
import io.github.theword.queqiao.core.protocol.handler.status.ServerStatusCollector;

/**
 * 内置 API 装配器。基础批次包含 11 个 API；注入动态命令服务时另含注册与注销接口。返回列表交给路由器，可按需裁剪或追加。
 *
 * @since 0.7.0
 */
public final class DefaultApis {

    /** 内置操作选择。动态命令的注册和注销始终成对启用。 */
    public enum Operation {
        BROADCAST, SEND_TITLE, SEND_ACTIONBAR, SEND_PRIVATE_MSG, GET_PLAYER, GET_PLAYER_LIST,
        GET_WORLD_LIST, GET_WORLD, SEND_COMMAND, SEND_RCON_COMMAND, GET_STATUS, DYNAMIC_COMMANDS
    }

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
                EnumSet.complementOf(EnumSet.of(Operation.DYNAMIC_COMMANDS)),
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
                EnumSet.complementOf(EnumSet.of(Operation.DYNAMIC_COMMANDS)),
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
                EnumSet.complementOf(EnumSet.of(Operation.DYNAMIC_COMMANDS)),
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
        EnumSet<Operation> operations = EnumSet.allOf(Operation.class);
        if (dynamicCommandService == null) operations.remove(Operation.DYNAMIC_COMMANDS);
        return selected(operations, platformContext, serverStatusCollector, rconCommandExecutor,
                configSupplier, logger, dynamicCommandService);
    }

    /** 只构造所选实现。没有选择对应操作时允许省略其服务。 */
    public static List<Api<?, ?>> selected(
            Set<Operation> operations,
            AbstractPlatformContext<?, ?, ?> platformContext,
            ServerStatusCollector serverStatusCollector,
            RconCommandExecutor rconCommandExecutor,
            Supplier<Config> configSupplier,
            Logger logger,
            DynamicCommandService dynamicCommandService) {
        return selected(operations, (PlatformMetadata) platformContext, serverStatusCollector,
                rconCommandExecutor, configSupplier, logger, dynamicCommandService);
    }

    private static <T> T require(PlatformMetadata platform, Class<T> type) {
        if (!type.isInstance(platform)) {
            throw new IllegalArgumentException("Missing platform capability: " + type.getSimpleName());
        }
        return type.cast(platform);
    }

    public static List<Api<?, ?>> selected(
            Set<Operation> operations,
            PlatformMetadata platformContext,
            ServerStatusCollector serverStatusCollector,
            RconCommandExecutor rconCommandExecutor,
            Supplier<Config> configSupplier,
            Logger logger,
            DynamicCommandService dynamicCommandService) {
        return build(operations, platformContext, serverStatusCollector, rconCommandExecutor,
                operations.contains(Operation.SEND_COMMAND)
                        ? new SendCommandApi(logger, require(platformContext, ConsoleCommands.class), configSupplier) : null,
                dynamicCommandService, logger);
    }

    private static List<Api<?, ?>> build(
            Set<Operation> operations,
            PlatformMetadata platformContext,
            ServerStatusCollector serverStatusCollector,
            RconCommandExecutor rconCommandExecutor,
            SendCommandApi sendCommandApi,
            DynamicCommandService dynamicCommandService,
            Logger logger) {
        List<Api<?, ?>> apis = new ArrayList<>();
        if (operations.contains(Operation.BROADCAST)) {
            apis.add(new BroadcastApi(logger, require(platformContext, Messaging.class)));
        }
        if (operations.contains(Operation.SEND_TITLE)) {
            apis.add(new SendTitleApi(logger, require(platformContext, Messaging.class)));
        }
        if (operations.contains(Operation.SEND_ACTIONBAR)) {
            apis.add(new SendActionBarApi(logger, require(platformContext, Messaging.class)));
        }
        if (operations.contains(Operation.SEND_PRIVATE_MSG)) {
            apis.add(new SendPrivateMessageApi(logger, require(platformContext, Messaging.class)));
        }
        if (operations.contains(Operation.GET_PLAYER)) {
            apis.add(new GetPlayerApi(logger, require(platformContext, PlayerQueries.class)));
        }
        if (operations.contains(Operation.GET_PLAYER_LIST)) {
            apis.add(new GetPlayerListApi(logger, require(platformContext, PlayerQueries.class)));
        }
        if (operations.contains(Operation.GET_WORLD_LIST)) {
            apis.add(new GetWorldListApi(logger, require(platformContext, WorldQueries.class)));
        }
        if (operations.contains(Operation.GET_WORLD)) {
            apis.add(new GetWorldApi(logger, require(platformContext, WorldQueries.class)));
        }
        if (operations.contains(Operation.SEND_COMMAND)) {
            apis.add(sendCommandApi);
        }
        if (operations.contains(Operation.SEND_RCON_COMMAND)) {
            apis.add(new SendRconCommandApi(logger, rconCommandExecutor));
        }
        if (operations.contains(Operation.GET_STATUS)) {
            apis.add(new GetStatusApi(logger, serverStatusCollector));
        }
        if (operations.contains(Operation.DYNAMIC_COMMANDS)) {
            apis.add(new RegisterCommandApi(logger, dynamicCommandService));
            apis.add(new UnregisterCommandApi(logger, dynamicCommandService));
        }
        return apis;
    }
}
