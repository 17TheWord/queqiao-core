package io.github.theword.queqiao.core.support;

import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.api.DefaultApis;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandDefinition;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.constant.ServerTypeConstant;
import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.event.model.WorldModel;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.PlatformResultCode;
import io.github.theword.queqiao.core.platform.TestComponent;
import io.github.theword.queqiao.core.platform.TestPlayer;
import io.github.theword.queqiao.core.platform.TestServer;
import io.github.theword.queqiao.core.protocol.RconCommandExecutor;
import io.github.theword.queqiao.core.protocol.handler.status.ServerStatusCollector;
import io.github.theword.queqiao.core.utils.RuntimeUtils;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 协议层与平台层的测试替身
 *
 * <p>协议层通过构造器接收"Api 集合"与"平台上下文"，
 * 因此测试可以注入替身来验证<b>成功路径</b>——
 * 这在依赖静态全局状态的时期是做不到的（平台实现为 null，只能落到 500）。
 */
public final class PlatformStubs {

    private PlatformStubs() {
    }

    /**
     * 不做任何事、不记录任何内容的平台上下文
     */
    public static AbstractPlatformContext<?, ?, ?> noopPlatformContext() {
        return new RecordingPlatformContext();
    }

    /**
     * 记录所有调用的平台上下文
     */
    public static RecordingPlatformContext recordingPlatformContext() {
        return new RecordingPlatformContext();
    }

    /**
     * 不做任何事的 RCON 执行器，返回固定结果
     *
     * @param result 返回值
     */
    public static RconCommandExecutor rconExecutorReturning(String result) {
        return command -> result;
    }

    /**
     * 总是抛出指定类型 RconException 的执行器
     *
     * @param kind 失败类型
     */
    public static RconCommandExecutor rconExecutorFailing(RconException.Kind kind) {
        return command -> {
            switch (kind) {
                case DISABLED:
                    throw RconException.disabled();
                case DISCONNECTED:
                    throw RconException.disconnected();
                case INVALID_COMMAND:
                    throw RconException.invalidCommand();
                case COMMAND_FAILED:
                default:
                    throw RconException.commandFailed(new IllegalStateException("stub failure"));
            }
        };
    }

    /**
     * 构造一份不触碰文件系统的默认配置（默认值只来自 {@link ConfigKeys} 的 Schema）
     */
    public static Config defaultConfig() {
        ConfigRegistry registry = new ConfigRegistry();
        ConfigKeys.registerAll(registry);
        return new Config(registry);
    }

    /**
     * 构造 Runtime 作用域辅助能力（默认配置 + 给定日志实现）
     */
    public static RuntimeUtils newRuntimeUtils(Logger logger) {
        return new RuntimeUtils(defaultConfig(), logger);
    }

    /**
     * 构造未启动的状态采集器（未调用 startRefreshScheduler，走同步采集回退分支）
     */
    public static ServerStatusCollector newStatusCollector(Logger logger) {
        return new ServerStatusCollector(null, null, logger);
    }

    /**
     * 构造协议分发入口（使用空平台上下文与空 RCON 执行器，铺默认 Api 批次）
     */
    public static HandleProtocolMessage newDispatcher(Logger logger, Gson gson) {
        return newDispatcher(logger, gson, noopPlatformContext(), rconExecutorReturning(""));
    }

    /**
     * 构造协议分发入口（指定平台上下文与 RCON 执行器，铺默认 Api 批次）
     */
    public static HandleProtocolMessage newDispatcher(
            Logger logger, Gson gson,
            AbstractPlatformContext<?, ?, ?> platformContext,
            RconCommandExecutor rconCommandExecutor) {
        return newDispatcher(logger, gson, platformContext, rconCommandExecutor, defaultConfig());
    }

    /**
     * 构造协议分发入口（指定平台上下文、RCON 执行器与配置）
     */
    public static HandleProtocolMessage newDispatcher(
            Logger logger, Gson gson,
            AbstractPlatformContext<?, ?, ?> platformContext,
            RconCommandExecutor rconCommandExecutor,
            Config config) {
        ServerStatusCollector statusCollector = newStatusCollector(logger);
        List<Api<?, ?>> apis = DefaultApis.all(platformContext, statusCollector, rconCommandExecutor, config, logger);
        return new HandleProtocolMessage(logger, gson, apis, newRuntimeUtils(logger));
    }

    /**
     * 构造协议分发入口（铺<b>自定义</b> Api 批次）
     *
     * <p>用于验证协议层的兜底行为（例如未预期异常脱敏、预期协议异常保留语义），
     * 这些场景不需要真实的平台能力，只需要一个会按预期抛异常的 Api。
     *
     * @param logger 日志实现
     * @param gson   Gson 实例
     * @param apis   自定义 Api 批次
     * @return 协议分发入口
     */
    public static HandleProtocolMessage newDispatcher(
            Logger logger, Gson gson, Collection<Api<?, ?>> apis) {
        return new HandleProtocolMessage(logger, gson, apis, newRuntimeUtils(logger));
    }

    /**
     * 记录调用的平台上下文
     *
     * <p>记录发生在<b>平台原语层</b>（{@code broadcast(C)} / {@code sendMessage(P, C)} 等），
     * 因此它验证的是"请求确实穿透到了平台边界"，而不是某一层中间状态。
     *
     * <p>默认在线玩家包含 {@code Player1} / {@code Player2} / {@code Steve}，
     * 以便私聊成功路径能被验证（{@code findPlayer} 依赖 {@code getPlayers()}）。
     */
    public static final class RecordingPlatformContext
            extends AbstractPlatformContext<TestServer, TestComponent, TestPlayer> {

        private static final String DEFAULT_SERVER_TYPE = ServerTypeConstant.SPIGOT;
        private static final String DEFAULT_SERVER_VERSION = "1.20.1";
        private static final String DEFAULT_ADDRESS = "10.0.0.1";

        private final List<String> broadcasts = Collections.synchronizedList(new ArrayList<>());
        private final List<String> actionBars = Collections.synchronizedList(new ArrayList<>());
        private final List<String> titleCalls = Collections.synchronizedList(new ArrayList<>());
        private final List<String> privateMessages = Collections.synchronizedList(new ArrayList<>());
        private final List<String> executedCommands = Collections.synchronizedList(new ArrayList<>());
        private final List<TestPlayer> players = Collections.synchronizedList(new ArrayList<>());
        private final List<WorldModel> worlds = Collections.synchronizedList(new ArrayList<>());

        /**
         * 平台是否支持标题；false 时 {@code sendTitleComponent} 交回基类默认实现（UNSUPPORTED）
         */
        private volatile boolean titleSupported = true;

        /**
         * 平台是否支持 ActionBar；false 时 {@code sendActionBarComponent} 交回基类默认实现（UNSUPPORTED）
         */
        private volatile boolean actionBarSupported = true;

        /**
         * 强制 broadcast 失败的结果码；null 表示不强制失败
         */
        private volatile PlatformResultCode broadcastFailure;

        /**
         * 强制 sendMessage 失败的结果码；null 表示不强制失败
         */
        private volatile PlatformResultCode sendFailure;

        /**
         * 平台是否支持控制台命令；false 时交回基类默认实现（UNSUPPORTED）
         */
        private volatile boolean commandSupported = true;

        /**
         * 强制 executeConsoleCommand 失败的结果码；null 表示不强制失败
         */
        private volatile PlatformResultCode commandFailure;

        /**
         * 平台是否支持世界查询；false 时交回基类默认实现（UNSUPPORTED）
         */
        private volatile boolean worldsSupported = true;

        /**
         * 世界查询是否返回成功但 data 为 null（用于验证防御性处理）
         */
        private volatile boolean worldsNullData = false;

        /**
         * 平台是否支持动态命令同步；false 时交回基类默认实现（UNSUPPORTED）
         */
        private volatile boolean dynamicCommandsSupported = true;

        /**
         * 下一次动态命令同步是否强制失败；触发后自动复位
         */
        private volatile boolean dynamicSyncFailNext = false;

        /**
         * 下一次动态命令同步是否抛出运行时异常；触发后自动复位
         */
        private volatile boolean dynamicSyncThrowNext = false;

        /**
         * 最近一次成功同步到平台的动态命令定义快照
         */
        private volatile List<DynamicCommandDefinition> syncedDynamicCommands = Collections.emptyList();

        public RecordingPlatformContext() {
            super(new TestServer());
            players.add(new TestPlayer("Player1", UUID.randomUUID()));
            players.add(new TestPlayer("Player2", UUID.randomUUID()));
            players.add(new TestPlayer("Steve", UUID.randomUUID()));
        }

        // ---- 平台元数据 ----

        @Override
        public String getServerType() {
            return DEFAULT_SERVER_TYPE;
        }

        @Override
        public String getServerVersion() {
            return DEFAULT_SERVER_VERSION;
        }

        // ---- 必需原语 ----

        @Override
        public TestComponent jsonToComponent(JsonElement jsonElement) {
            return new TestComponent(jsonElement);
        }

        @Override
        public Collection<TestPlayer> getPlayers() {
            synchronized (players) {
                return new ArrayList<>(players);
            }
        }

        @Override
        public String getPlayerName(TestPlayer player) {
            return player.getName();
        }

        @Override
        public UUID getPlayerUUID(TestPlayer player) {
            return player.getUuid();
        }

        @Override
        public PlayerModel getPlayerModel(TestPlayer player) {
            PlayerModel playerModel = new PlayerModel();
            playerModel.setNickname(player.getName());
            playerModel.setUuid(player.getUuid());
            // 刻意填上敏感字段：用于验证"单查返回全量、列表返回精简"这条分界，
            // 若列表改回复用 PlayerModel，测试会因 address 出现在列表里而失败。
            playerModel.setAddress(DEFAULT_ADDRESS);
            playerModel.setOp(false);
            return playerModel;
        }

        @Override
        public PlatformResult<Void> broadcast(TestComponent component) {
            if (broadcastFailure != null) {
                return PlatformResult.failure(broadcastFailure, "forced broadcast failure");
            }
            broadcasts.add(component.getJson());
            return PlatformResult.success(null);
        }

        @Override
        public PlatformResult<Void> sendPrivateMessage(TestPlayer player, TestComponent component) {
            if (sendFailure != null) {
                return PlatformResult.failure(sendFailure, "forced send failure");
            }
            privateMessages.add("nickname=" + player.getName()
                    + ", uuid=" + player.getUuid()
                    + ", message=" + component.getJson());
            return PlatformResult.success(null);
        }

        // ---- 可选原语：测试桩全部支持，以便验证成功路径 ----

        @Override
        public PlatformResult<Void> sendTitleComponent(TestComponent title, TestComponent subtitle,
                                                       int fadeIn, int stay, int fadeOut) {
            if (!titleSupported) {
                // 交回基类默认实现 → PlatformResultCode.UNSUPPORTED，用于验证 503 映射
                return super.sendTitleComponent(title, subtitle, fadeIn, stay, fadeOut);
            }
            titleCalls.add("title=" + jsonOf(title)
                    + ", subtitle=" + jsonOf(subtitle)
                    + ", fadeIn=" + fadeIn + ", stay=" + stay + ", fadeOut=" + fadeOut);
            return PlatformResult.success(null);
        }

        @Override
        public PlatformResult<Void> sendActionBarComponent(TestComponent component) {
            if (!actionBarSupported) {
                // 交回基类默认实现 → PlatformResultCode.UNSUPPORTED，用于验证 503 映射
                return super.sendActionBarComponent(component);
            }
            actionBars.add(component.getJson());
            return PlatformResult.success(null);
        }

        @Override
        public PlatformResult<List<WorldModel>> getWorlds() {
            if (!worldsSupported) {
                return super.getWorlds();
            }
            if (worldsNullData) {
                return PlatformResult.success(null);
            }
            synchronized (worlds) {
                return PlatformResult.success(new ArrayList<>(worlds));
            }
        }

        @Override
        public PlatformResult<Void> executeConsoleCommand(String command) {
            if (!commandSupported) {
                return super.executeConsoleCommand(command);
            }
            if (commandFailure != null) {
                return PlatformResult.failure(commandFailure, "forced command failure");
            }
            executedCommands.add(command);
            return PlatformResult.success(null);
        }

        @Override
        public PlatformResult<Void> syncDynamicCommands(List<DynamicCommandDefinition> definitions) {
            if (!dynamicCommandsSupported) {
                return super.syncDynamicCommands(definitions);
            }
            if (dynamicSyncFailNext) {
                dynamicSyncFailNext = false;
                return PlatformResult.failure(PlatformResultCode.FAILED, "forced dynamic sync failure");
            }
            if (dynamicSyncThrowNext) {
                dynamicSyncThrowNext = false;
                throw new IllegalStateException("forced dynamic sync exception");
            }
            syncedDynamicCommands = Collections.unmodifiableList(new ArrayList<>(definitions));
            return PlatformResult.success(null);
        }

        public void setDynamicCommandsSupported(boolean supported) {
            this.dynamicCommandsSupported = supported;
        }

        public void setDynamicSyncFailNext(boolean failNext) {
            this.dynamicSyncFailNext = failNext;
        }

        public void setDynamicSyncThrowNext(boolean throwNext) {
            this.dynamicSyncThrowNext = throwNext;
        }

        public List<DynamicCommandDefinition> getSyncedDynamicCommands() {
            return syncedDynamicCommands;
        }

        private static String jsonOf(TestComponent component) {
            return component == null ? null : component.getJson();
        }

        // ---- 测试辅助 ----

        /**
         * 追加一个在线玩家（例如为私聊用例准备目标玩家）
         */
        public void addPlayer(String name, UUID uuid) {
            players.add(new TestPlayer(name, uuid));
        }

        /**
         * 移除全部在线玩家（用于验证"空列表"等边界场景）
         */
        public void clearPlayers() {
            players.clear();
        }

        /**
         * 设置平台是否支持标题（false → UNSUPPORTED → 503）
         */
        public void setTitleSupported(boolean supported) {
            this.titleSupported = supported;
        }

        /**
         * 设置平台是否支持 ActionBar（false → UNSUPPORTED → 503）
         */
        public void setActionBarSupported(boolean supported) {
            this.actionBarSupported = supported;
        }

        /**
         * 设置平台是否支持控制台命令（false → UNSUPPORTED → 503）
         */
        public void setCommandSupported(boolean supported) {
            this.commandSupported = supported;
        }

        /**
         * 设置测试桩返回的世界列表
         */
        public void setWorlds(List<WorldModel> worldModels) {
            worlds.clear();
            if (worldModels != null) {
                worlds.addAll(worldModels);
            }
        }

        /**
         * 设置平台是否支持世界查询（false → UNSUPPORTED → 503）
         */
        public void setWorldsSupported(boolean supported) {
            this.worldsSupported = supported;
        }

        /**
         * 设置世界查询返回成功但 data 为 null（用于验证受控 500）
         */
        public void setWorldsNullData(boolean nullData) {
            this.worldsNullData = nullData;
        }

        /**
         * 强制 executeConsoleCommand 返回指定失败码；传 null 恢复成功
         */
        public void failCommandWith(PlatformResultCode code) {
            this.commandFailure = code;
        }

        /**
         * 强制 broadcast 返回指定失败码；传 null 恢复成功
         */
        public void failBroadcastWith(PlatformResultCode code) {
            this.broadcastFailure = code;
        }

        /**
         * 强制 sendMessage 返回指定失败码；传 null 恢复成功
         *
         * <p>由于 {@code sendPrivateMessage} 在基类中是 final 且会透传发送结果，
         * 本开关可以间接驱动私聊的失败路径。
         */
        public void failSendWith(PlatformResultCode code) {
            this.sendFailure = code;
        }

        public List<String> getBroadcasts() {
            synchronized (broadcasts) {
                return new ArrayList<>(broadcasts);
            }
        }

        public List<String> getActionBars() {
            synchronized (actionBars) {
                return new ArrayList<>(actionBars);
            }
        }

        public List<String> getTitleCalls() {
            synchronized (titleCalls) {
                return new ArrayList<>(titleCalls);
            }
        }

        public List<String> getPrivateMessages() {
            synchronized (privateMessages) {
                return new ArrayList<>(privateMessages);
            }
        }

        public List<String> getExecutedCommands() {
            synchronized (executedCommands) {
                return new ArrayList<>(executedCommands);
            }
        }

        /**
         * 清空全部录制内容（便于用例之间复用同一个上下文实例）
         */
        public void clearRecordings() {
            broadcasts.clear();
            actionBars.clear();
            titleCalls.clear();
            privateMessages.clear();
            executedCommands.clear();
        }
    }
}
