package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.config.io.ConfigFileReader;
import io.github.theword.queqiao.core.config.io.ConfigFileState;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.config.io.ConfigDocument;
import io.github.theword.queqiao.core.config.io.ConfigLoadResult;
import io.github.theword.queqiao.core.config.io.ConfigLoader;
import io.github.theword.queqiao.core.config.io.ConfigStore;
import io.github.theword.queqiao.core.config.io.ConfigWriteSnapshot;
import io.github.theword.queqiao.core.config.io.ConfigWriter;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.api.DefaultApis;
import io.github.theword.queqiao.core.command.CommandRouter;
import io.github.theword.queqiao.core.command.RootCommand;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandService;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandStore;
import io.github.theword.queqiao.core.constant.BaseConstant;
import io.github.theword.queqiao.core.constant.CommandConstant;
import io.github.theword.queqiao.core.constant.WebsocketConstantMessage;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.event.model.ServerPerformance;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.extension.QueQiaoExtension;
import io.github.theword.queqiao.core.extension.QueQiaoExtensionDiscovery;
import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.protocol.handler.status.ServerStatusCollector;
import io.github.theword.queqiao.core.rcon.RconClient;
import io.github.theword.queqiao.core.utils.GsonUtils;
import io.github.theword.queqiao.core.utils.RuntimeUtils;
import io.github.theword.queqiao.core.utils.WebsocketManager;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 装配并管理一次 Core 运行所需组件。平台提供上下文与可选扩展；Runtime 持有配置、WebSocket、RCON、协议分发与翻译调度。生命周期单向，不复用终态实例。
 */
public final class QueQiaoRuntime {

    // 生命周期状态

    /** 生命周期状态，迁移单向，不支持重启。 */
    private final AtomicReference<RuntimeState> state = new AtomicReference<>(RuntimeState.NEW);

    /** 仅保护瞬时状态检查与迁移；IO、建连和线程等待不得持有此锁。 */
    private final Object lifecycleLock = new Object();

    /** 串行化 start、reload、shutdown 长操作。锁顺序固定为 operationLock → lifecycleLock。 */
    private final Object operationLock = new Object();

    // 构造后不再变化的字段：用 final 保证安全发布

    /** Runtime 作用域辅助能力，随 Runtime 创建一次后不再替换。 */
    public final RuntimeUtils utils;

    private final Gson gson;

    /** 由连接共享的协议分发入口，路由表构造后只读，分发门控可变。 */
    private final HandleProtocolMessage handleProtocolMessage;

    /**
     * 服务器状态采集器。实例级持有，不与其他 Runtime 共享状态；生命周期由 Runtime
     * 管理（start 启动、reload 刷新、shutdown 停止）。
     */
    private final ServerStatusCollector serverStatusCollector;

    /** 动态命令服务：管理动态命令注册、平台同步与持久化。 */
    private final DynamicCommandService dynamicCommandService;

    // 随生命周期变化的字段；volatile 仅保证单字段可见性。

    /** 配置 Schema（整个 Runtime 只有一份） */
    private final ConfigRegistry configRegistry;

    /** 配置运行时状态（<b>唯一</b>配置状态来源） */
    private volatile Config config;

    /** 当前配置文档，保留未知字段与原始结构，供 Writer / Checker / Synchronizer 使用。 */
    private volatile ConfigDocument configDocument;

    /**
     * 日志实现。非 final 以支持 {@link #setLogger(Logger)}；已在构造时捕获 logger 的
     * 协作者不受运行期替换影响。
     */
    private volatile Logger logger;

    /** 平台上下文，构造时注入，之后不再变化。 */
    public final AbstractPlatformContext<?, ?, ?> platformContext;

    private volatile WebsocketManager websocketManager;

    /**
     * 保护 {@link #rconState} 快照的发布与读取
     *
     * <p>只承载"读快照 / 换快照"这类瞬时操作：建立连接、关闭连接等网络与 Socket 操作
     * 一律在锁外执行，避免关闭旧客户端时被在途命令拖住。
     */
    private final Object rconLifecycleLock = new Object();

    private volatile RconState rconState = RconState.DISABLED;

    /** 关闭过程中观察到的失败或未确认停止结果；空列表不代表所有资源均已释放。 */
    private volatile List<String> shutdownFailures = Collections.emptyList();

    /** 不可变 RCON 状态快照。启用标志与客户端引用一起发布，避免读取混合状态。 */
    private static final class RconState {

        /** 未启用（也是关闭后的终态） */
        private static final RconState DISABLED = new RconState(false, null);

        private final boolean enabled;
        private final RconClient client;

        private RconState(boolean enabled, RconClient client) {
            this.enabled = enabled;
            this.client = client;
        }

        private boolean enabled() {
            return enabled;
        }

        /**
         * @return 当前生效的客户端；{@code null} 表示"已启用但暂无可用连接"
         */
        private RconClient client() {
            return client;
        }
    }

    /** RCON 切换代次，受 rconLifecycleLock 保护；锁外建连完成后仅在代次未变时发布。 */
    private int rconGeneration;

    private volatile JsonElement messagePrefixJsonElement;

    private QueQiaoRuntime(
            Logger logger,
            AbstractPlatformContext<?, ?, ?> platformContext,
            Consumer<List<Api<?, ?>>> apiConfigurer,
            Collection<? extends QueQiaoExtension> extensions
    ) {
        this.logger = logger;
        this.gson = GsonUtils.getGson();
        this.platformContext = platformContext;
        // 为本 Runtime 创建 Registry 与 Config。
        this.configRegistry = new ConfigRegistry();
        ConfigKeys.registerAll(this.configRegistry);
        this.config = new Config(this.configRegistry);
        this.configDocument = ConfigDocument.empty();
        // Runtime 作用域辅助能力：只依赖 Config 与 Logger，不反向持有 Runtime
        this.utils = new RuntimeUtils(this.config, this.logger);
        // 每个 Runtime 独占采集器，平台元数据在采集时通过 Supplier 获取。
        this.serverStatusCollector = new ServerStatusCollector(
                platformContext::getServerType,
                platformContext::getServerVersion,
                () -> {
                    PlatformResult<ServerPerformance> result = platformContext.getServerPerformance();
                    return result == null || !result.isSuccess() ? null : result.getData();
                },
                logger);
        DynamicCommandStore dynamicCommandStore = new DynamicCommandStore(
                platformContext.getDataDirectory().resolve("custom-commands.json"), this.gson, logger);
        this.dynamicCommandService = new DynamicCommandService(logger, platformContext, dynamicCommandStore);
        // 默认 API → apiConfigurer → Extension，统一装配后构造路由。
        List<Api<?, ?>> apis = new ArrayList<>(
                DefaultApis.all(
                        platformContext,
                        this.serverStatusCollector,
                        this::sendRconCommand,
                        () -> this.config,
                        logger,
                        this.dynamicCommandService));
        if (apiConfigurer != null) {
            apiConfigurer.accept(apis);
        }
        installExtensions(extensions, apis);
        this.handleProtocolMessage = new HandleProtocolMessage(logger, this.gson, apis, this.utils);
    }

    /**
     * 依次安装扩展贡献的 API；注册失败使装配失败，无论成功与否均关闭注册上下文。
     *
     * @param extensions 平台宿主提供的扩展集合，不得为 null；元素不得为 null
     * @param apis       Runtime 正在装配的 API 列表
     */
    private static void installExtensions(
            Collection<? extends QueQiaoExtension> extensions, List<Api<?, ?>> apis) {
        RuntimeExtensionContext context = new RuntimeExtensionContext(apis);
        try {
            for (QueQiaoExtension extension : extensions) {
                if (extension == null) {
                    throw new NullPointerException("extensions 中不得包含 null 元素");
                }
                try {
                    extension.register(context);
                } catch (RuntimeException e) {
                    throw new IllegalStateException(
                            "Failed to register extension: " + extension.getClass().getName(), e);
                }
            }
        } finally {
            context.seal();
        }
    }

    /**
     * 创建运行时，不安装任何扩展。
     *
     * <p>等价于
     * {@code create(configurer, platformContext, apiConfigurer, Collections.emptyList())}。
     *
     * @param configurer      可选的启动期 Schema 注册回调
     * @param platformContext 平台上下文，不得为 null
     * @param apiConfigurer   可选的 Api 装配回调；收到的是已铺好默认批次的可变列表，可自由增删
     * @return 尚未启动的运行时
     */
    public static QueQiaoRuntime create(
            Consumer<ConfigRegistry> configurer,
            AbstractPlatformContext<?, ?, ?> platformContext,
            Consumer<List<Api<?, ?>>> apiConfigurer
    ) {
        return create(configurer, platformContext, apiConfigurer, Collections.emptyList());
    }

    /**
     * 创建 Runtime 并安装扩展。API 装配顺序：默认批次、apiConfigurer、Extensions、seal；非法扩展或注册异常使构造失败。
     *
     * @param configurer      可选的启动期 Schema 注册回调
     * @param platformContext 平台上下文，不得为 null
     * @param apiConfigurer   可选的 Api 装配回调，可为 null
     * @param extensions      扩展集合，不得为 null；无扩展时传 {@code Collections.emptyList()}
     * @return 尚未启动的运行时
     */
    public static QueQiaoRuntime create(
            Consumer<ConfigRegistry> configurer,
            AbstractPlatformContext<?, ?, ?> platformContext,
            Consumer<List<Api<?, ?>>> apiConfigurer,
            Collection<? extends QueQiaoExtension> extensions
    ) {
        Objects.requireNonNull(
                platformContext, "platformContext 不能为 null：平台必须提供 AbstractPlatformContext 实现");
        Objects.requireNonNull(
                extensions, "extensions 不能为 null：无扩展时请传 Collections.emptyList()");
        Logger runtimeLogger = LoggerFactory.getLogger(BaseConstant.MODULE_NAME);
        QueQiaoRuntime runtime = new QueQiaoRuntime(
                runtimeLogger,
                platformContext,
                apiConfigurer,
                extensions
        );
        if (configurer != null) {
            configurer.accept(runtime.configRegistry);
        }
        return runtime;
    }

    // 便捷启动 API：平台上下文与可选扩展来源。

    /**
     * 创建运行时（不安装任何扩展）
     *
     * <p>等价于 {@code create(null, platformContext, null, Collections.emptyList())}。
     *
     * @param platformContext 平台上下文，不得为 null
     * @return 尚未启动的运行时
     */
    public static QueQiaoRuntime create(AbstractPlatformContext<?, ?, ?> platformContext) {
        return create(null, platformContext, null, Collections.emptyList());
    }

    /**
     * 创建运行时并安装给定的扩展集合
     *
     * @param platformContext 平台上下文，不得为 null
     * @param extensions      扩展集合，不得为 null；元素不得为 null
     * @return 尚未启动的运行时
     */
    public static QueQiaoRuntime create(
            AbstractPlatformContext<?, ?, ?> platformContext,
            Collection<? extends QueQiaoExtension> extensions
    ) {
        return create(null, platformContext, null, extensions);
    }

    /**
     * 创建运行时，扩展由平台的 {@link QueQiaoExtensionDiscovery} 发现。
     *
     * <p>Core 不规定发现方式，只接收结果。
     *
     * @param platformContext 平台上下文，不得为 null
     * @param discovery       扩展发现入口，不得为 null；其 {@code discover()} 不得返回 null
     * @return 尚未启动的运行时
     */
    public static QueQiaoRuntime create(
            AbstractPlatformContext<?, ?, ?> platformContext,
            QueQiaoExtensionDiscovery discovery
    ) {
        return create(platformContext, discoverExtensions(discovery));
    }

    /**
     * 创建并启动不含扩展的 Runtime。启动失败尝试清理资源并抛异常。
     *
     * @param platformContext 平台上下文，不得为 null
     * @return 已启动的运行时
     */
    public static QueQiaoRuntime start(AbstractPlatformContext<?, ?, ?> platformContext) {
        QueQiaoRuntime runtime = create(platformContext);
        runtime.start();
        return runtime;
    }

    /**
     * 创建并启动运行时，并安装给定的扩展集合
     *
     * @param platformContext 平台上下文，不得为 null
     * @param extensions      扩展集合，不得为 null；元素不得为 null
     * @return 已启动的运行时
     */
    public static QueQiaoRuntime start(
            AbstractPlatformContext<?, ?, ?> platformContext,
            Collection<? extends QueQiaoExtension> extensions
    ) {
        QueQiaoRuntime runtime = create(platformContext, extensions);
        runtime.start();
        return runtime;
    }

    /**
     * 发现平台扩展后创建并启动 Runtime。
     *
     * @param platformContext 平台上下文，不得为 null
     * @param discovery       扩展发现入口，不得为 null；其 {@code discover()} 不得返回 null
     * @return 已启动的运行时
     */
    public static QueQiaoRuntime start(
            AbstractPlatformContext<?, ?, ?> platformContext,
            QueQiaoExtensionDiscovery discovery
    ) {
        QueQiaoRuntime runtime = create(platformContext, discovery);
        runtime.start();
        return runtime;
    }

    /**
     * 调用发现入口并校验返回值。
     *
     * <p>{@code discover()} 返回 null 属于装配错误，不静默当成"没有扩展"。
     */
    private static Collection<? extends QueQiaoExtension> discoverExtensions(
            QueQiaoExtensionDiscovery discovery) {
        Objects.requireNonNull(discovery, "discovery");
        Collection<? extends QueQiaoExtension> discovered = discovery.discover();
        Objects.requireNonNull(
                discovered,
                "discovery.discover() 不得返回 null：没有扩展时请返回空集合");
        return discovered;
    }

    /**
     * 为已启动的 Runtime 创建命令路由。NCS 为方法级泛型。
     *
     * @param <NCS> 平台原生命令来源类型
     * @return 命令路由
     */
    public <NCS> CommandRouter<NCS> createCommandRouter() {
        return new CommandRouter<>(logger, config, websocketManager, this::reload, this::sendEvent);
    }

    /**
     * 构建冻结的延迟命令树，允许启动前注册。配置、Manager 与重载操作执行时通过 Supplier 获取当前 Runtime；重载要求 RUNNING，事件发布由 Runtime 门控。
     *
     * @param logger          日志实现，不得为 null
     * @param runtimeSupplier 当前 Runtime 的供应商，不得为 null；尚未就绪时可返回 null
     * @param <NCS>           平台原生命令来源类型
     * @return 已冻结的完整根命令
     */
    public static <NCS> RootCommand<NCS> createDeferredCommandTree(
            Logger logger,
            Supplier<QueQiaoRuntime> runtimeSupplier) {
        Objects.requireNonNull(logger, "logger");
        Objects.requireNonNull(runtimeSupplier, "runtimeSupplier");

        Consumer<BaseEvent> eventPublisher = event -> {
            QueQiaoRuntime runtime = runtimeSupplier.get();
            if (runtime == null) {
                return;
            }
            // 事件生命周期门控统一由 Runtime 和 Manager 负责。
            runtime.sendEvent(event);
        };
        RootCommand<NCS> root = new RootCommand<>(
                logger,
                () -> {
                    QueQiaoRuntime runtime = runtimeSupplier.get();
                    return runtime == null ? null : runtime.getConfig();
                },
                () -> {
                    QueQiaoRuntime runtime = runtimeSupplier.get();
                    return runtime == null ? null : runtime.getWebsocketManager();
                },
                () -> {
                    QueQiaoRuntime runtime = runtimeSupplier.get();
                    if (runtime == null || runtime.getState() != RuntimeState.RUNNING) {
                        return null;
                    }
                    return runtime.reload();
                },
                eventPublisher);
        // 工厂返回的就是完整树：立即冻结，保证后续（含数据包重载导致的重复注册）
        // 只能读取结构，不可能修改它。
        root.freeze();
        return root;
    }

    public AbstractPlatformContext<?, ?, ?> getPlatformContext() {
        return platformContext;
    }

    /**
     * @return 动态命令服务
     */
    public DynamicCommandService getDynamicCommandService() {
        return dynamicCommandService;
    }

    /** 加载配置：缺失或空文件使用默认值并生成 YAML；有效文件只读；非法文件拒绝加载且保留旧状态。 */
    private void loadConfig() {
        Path configPath = ConfigStore.resolveConfigPath(platformContext.getDataDirectory());
        ConfigFileReader.Result result = ConfigFileReader.read(configPath);
        ConfigLoader loader = new ConfigLoader(configRegistry, config);

        if (result.getState() == ConfigFileState.INVALID) {
            // 交给 Loader 抛出明确异常；运行时状态保持不变
            loader.load(ConfigFileState.INVALID, null);
        }

        if (result.getState() == ConfigFileState.MISSING || result.getState() == ConfigFileState.EMPTY) {
            logger.warn("配置文件 {} 不存在或为空，将使用默认配置并生成完整配置文件。", configPath);
            ConfigLoadResult loaded = loader.load(result.getState(), result.getMap());
            configDocument = loaded.getDocument();
            writeConfigFile(configPath);
            return;
        }

        ConfigLoadResult loaded = loader.load(result.getState(), result.getMap());
        configDocument = loaded.getDocument();
        logUnknownFields(loaded);
    }

    /** 用当前 Schema + 运行时值 + 文档生成 config.yml（唯一 YAML 输出入口） */
    private void writeConfigFile(Path configPath) {
        try {
            new ConfigWriter().write(
                    ConfigWriteSnapshot.of(configRegistry, config, configDocument), configPath, logger);
        } catch (IOException e) {
            logger.warn("生成配置文件 {} 失败：{}", configPath, e.getMessage());
        }
    }

    private void logUnknownFields(ConfigLoadResult loaded) {
        if (!loaded.getUnknownCorePaths().isEmpty()) {
            logger.warn("配置文件存在当前版本不支持的字段（已保留、不会生效）：{}", loaded.getUnknownCorePaths());
        }
        if (!loaded.getUnknownAddonPaths().isEmpty()) {
            logger.info("检测到 {} 个扩展配置项（已保留）：{}",
                    loaded.getUnknownAddonPaths().size(), loaded.getUnknownAddonPaths());
        }
    }

    /**
     * @return 当前配置文档（含未知字段）
     */
    public ConfigDocument getConfigDocument() {
        return configDocument;
    }

    /**
     * @return 配置 Schema
     */
    public ConfigRegistry getConfigRegistry() {
        return configRegistry;
    }

    /** 仅 NEW 状态可启动。失败时尝试清理已创建资源，进入 FAILED 并重新抛出原异常；需要重启时创建新实例。 */
    public void start() {
        synchronized (operationLock) {
            synchronized (lifecycleLock) {
                if (state.get() != RuntimeState.NEW) {
                    throw new IllegalStateException("QueQiaoRuntime 当前状态不允许启动: " + state.get());
                }
                state.set(RuntimeState.STARTING);
            }

            try {
                doStart();
                state.set(RuntimeState.RUNNING);
            } catch (Throwable startupError) {
                // 启动失败：走独立的资源清理路径（不调用 public shutdown()，
                // 因为那会把状态推进到 STOPPED，而调用方需要知道"曾经启动失败"）。
                try {
                    shutdownResources();
                } catch (Throwable cleanupError) {
                    logger.error("Runtime 启动失败后的清理也失败", cleanupError);
                }
                state.set(RuntimeState.FAILED);
                throw startupError;
            }
        }
    }

    /**
     * @return 当前生命周期状态
     */
    public RuntimeState getState() {
        return state.get();
    }

    private void doStart() {
        logger.info(BaseConstant.LAUNCHING);

        // 核心与 Addon 在启动期完成注册；加载配置前冻结 Schema。
        configRegistry.freeze();

        // 配置加载成功后才启动依赖配置的组件。
        loadConfig();

        logger.info(BaseConstant.INITIALIZED);

        messagePrefixJsonElement = initMessagePrefixJsonObject(config.get(ConfigKeys.MESSAGE_PREFIX));
        // 翻译服务归属平台：Runtime 只按配置调度它的生命周期，不持有、也不自行创建。
        platformContext.getTranslationService()
                .reload(config.get(ConfigKeys.ENABLE_TRANSLATION));
        serverStatusCollector.initPingTarget();
        serverStatusCollector.startRefreshScheduler(
                config.get(ConfigKeys.Status.REFRESH_INTERVAL_SECONDS));
        // RCON 先于 WebSocket 初始化；连接失败不阻断其它功能启动。
        initRconClient();
        dynamicCommandService.start();
        initWebsocketManager();
    }

    /**
     * 仅 RUNNING 状态可重载。暂停 WebSocket、加载配置、切换 RCON、更新其余组件，finally 中尝试恢复 WebSocket。返回进度消息，不保证端点恢复成功。
     *
     * @return 重载结果，携带本应展示给用户的进度消息
     */
    public ReloadResult reload() {
        synchronized (operationLock) {
            synchronized (lifecycleLock) {
                if (state.get() != RuntimeState.RUNNING) {
                    throw new IllegalStateException("QueQiaoRuntime 当前状态不允许 reload: " + state.get());
                }
            }

            List<String> messages = new ArrayList<>();
            WebsocketManager manager = websocketManager;
            // 只要 Manager 存在就必须在 finally 中恢复：即使 suspend() 中途抛异常，
            // 也不能把 WebSocket 留在停服状态。
            boolean restoreEndpoints = manager != null;
            Throwable reloadFailure = null;

            try {
                if (manager != null) {
                    // 先停止接入：RCON 切换期间不应再有新的协议请求进入 Runtime。
                    messages.addAll(manager.suspend());
                }

                loadConfig();
                // 先切换 RCON，再更新其它组件；中止旧连接也有助于释放在途协议回调。
                if (!switchRconClient(config.snapshot())) {
                    logger.info("Rcon 已根据新配置禁用并关闭连接");
                }
                messagePrefixJsonElement = initMessagePrefixJsonObject(config.get(ConfigKeys.MESSAGE_PREFIX));
                platformContext.getTranslationService()
                        .reload(config.get(ConfigKeys.ENABLE_TRANSLATION));
                serverStatusCollector.initPingTarget();
                serverStatusCollector.updateRefreshInterval(config.get(ConfigKeys.Status.REFRESH_INTERVAL_SECONDS));
            } catch (RuntimeException | Error e) {
                reloadFailure = e;
                throw e;
            } finally {
                if (restoreEndpoints) {
                    try {
                        // 配置加载失败时 config 仍是原配置，因此这里等价于"按原配置恢复"。
                        messages.addAll(manager.restart(config));
                    } catch (RuntimeException | Error restartError) {
                        if (reloadFailure != null) {
                            reloadFailure.addSuppressed(restartError);
                        } else {
                            throw restartError;
                        }
                    }
                }
            }
            return new ReloadResult(messages);
        }
    }

    /**
     * 串行关闭 Runtime，仅 RUNNING 进入 STOPPING → STOPPED；其他状态不执行清理。独立清理资源并记录明确失败，STOPPED 不代表所有资源已确认释放。
     */
    public void shutdown() {
        synchronized (operationLock) {
            synchronized (lifecycleLock) {
                if (state.get() != RuntimeState.RUNNING) {
                    // NEW / FAILED / STOPPED / STOPPING 均为 no-op
                    return;
                }
                state.set(RuntimeState.STOPPING);
            }

            try {
                shutdownResources();
            } finally {
                // 无论清理是否抛异常都必须落到终止状态，否则后续 shutdown() 会被
                // STOPPING 卡成永久 no-op，破坏幂等语义
                state.set(RuntimeState.STOPPED);
            }
            // STOPPED 只表示"关闭流程执行完毕"；资源是否真的全部释放由 shutdownFailures 表达
            if (shutdownFailures.isEmpty()) {
                logger.info("鹊桥关闭流程已执行完毕（未观察到明确的资源停止失败）");
            } else {
                logger.error("鹊桥关闭流程已执行完毕，但以下资源未确认停止：{}", shutdownFailures);
            }
        }
    }

    /** 依次停止状态采集器、动态命令、WebSocket、RCON 并停用翻译。单项失败不阻断后续步骤，客户端异步关闭不等待握手。 */
    private void shutdownResources() {
        List<String> failures = new ArrayList<>();

        try {
            serverStatusCollector.stopRefreshScheduler();
        } catch (RuntimeException | Error e) {
            recordShutdownFailure(failures, "ServerStatusCollector", e);
        }

        // 先停用动态命令执行与重试，避免 WebSocket 关闭回调或旧的主线程任务重建命令表。
        try {
            PlatformResult<Void> result = dynamicCommandService.stop();
            if (!result.isSuccess()) {
                String detail = result.getMessage();
                failures.add("DynamicCommandService: " + detail);
                logger.error("关闭资源失败：DynamicCommandService - {}", detail);
            }
        } catch (RuntimeException | Error e) {
            recordShutdownFailure(failures, "DynamicCommandService", e);
        }

        WebsocketManager manager = websocketManager;
        if (manager != null) {
            boolean released = false;
            try {
                WebsocketManager.StopResult result = manager.stopWithResult(
                        1000, WebsocketConstantMessage.SHUTDOWN);
                released = result.isServerStopped();
                if (!released) {
                    // 不只看异常：Manager 通过返回值报告"Server 未确认停止"
                    String detail = "WebSocket Server 未确认停止（selector 线程可能仍在运行，端口可能仍在监听）";
                    failures.add("WebsocketManager: " + detail);
                    logger.error("关闭资源失败：WebsocketManager - {}", detail);
                }
            } catch (RuntimeException | Error e) {
                recordShutdownFailure(failures, "WebsocketManager", e);
            }
            // Server 未确认停止时保留 Manager，避免失去旧实例的引用。
            if (released) {
                websocketManager = null;
            }
        }

        RconClient client = null;
        try {
            synchronized (rconLifecycleLock) {
                client = rconState.client();
                rconState = RconState.DISABLED;
                // 递增代次：任何仍在进行的切换都不得再把客户端发布回来
                rconGeneration++;
            }
        } catch (RuntimeException | Error e) {
            recordShutdownFailure(failures, "RconClient(引用摘除)", e);
        }
        if (client != null) {
            try {
                // 关闭在锁外执行：stop() 只关闭 Socket、不等待在途命令，
                // 但仍不应把 Socket 操作放进保护引用的临界区。
                client.stop();
                // stop 未抛异常不代表释放成功；isConnected 表示仍持有引用。
                if (client.isConnected()) {
                    String detail = "连接未确认释放（abort 失败，连接引用仍被保留）";
                    failures.add("RconClient: " + detail);
                    logger.error("关闭资源失败：RconClient - {}", detail);
                }
            } catch (RuntimeException | Error e) {
                recordShutdownFailure(failures, "RconClient", e);
            }
        }

        // 翻译服务归属平台，Runtime 仅停用。
        try {
            platformContext.getTranslationService().disable();
        } catch (RuntimeException | Error e) {
            recordShutdownFailure(failures, "TranslationService", e);
        }

        shutdownFailures = Collections.unmodifiableList(failures);
    }

    /**
     * 记录一条关闭失败：写入汇总列表并输出 ERROR 日志
     *
     * @param failures 本次关闭的失败汇总
     * @param resource 资源名称
     * @param error    导致失败的异常
     */
    private void recordShutdownFailure(List<String> failures, String resource, Throwable error) {
        String detail = error.getClass().getSimpleName() + ": " + error.getMessage();
        failures.add(resource + ": " + detail);
        logger.error("关闭资源失败：{} - {}", resource, detail, error);
    }

    /**
     * 返回关闭流程观察到的失败及未确认停止结果；空列表不等于全部资源已释放。
     *
     * @return 未能确认停止的资源说明；空列表表示未观察到明确失败
     */
    public List<String> getShutdownFailures() {
        return shutdownFailures;
    }

    /**
     * 分发事件。未启动或已关闭时静默丢弃，不抛异常。
     *
     * @param baseEvent 事件
     */
    public void sendEvent(BaseEvent baseEvent) {
        WebsocketManager manager = websocketManager;
        if (manager == null) {
            utils.debugLog("运行时尚未启动或已关闭，事件未分发");
            return;
        }
        // 事件对象的构造不再读全局状态；服务器上下文在发布前统一填充
        baseEvent.fillServerContext(
                config.get(ConfigKeys.SERVER_NAME),
                platformContext.getServerVersion(),
                platformContext.getServerType());
        manager.sendEvent(baseEvent);
    }

    private void initWebsocketManager() {
        websocketManager = new WebsocketManager(logger, gson, handleProtocolMessage, config, utils);
        websocketManager.setConnectionCloseListener(dynamicCommandService::onConnectionClosed);
        websocketManager.start();
    }

    /** 根据配置初始化 RCON。网络建连在状态锁外进行；IO/认证失败时保持未连接，不阻止其他功能启动。 */
    private void initRconClient() {
        if (!switchRconClient(config.snapshot())) {
            logger.info("Rcon 未启用，跳过 Rcon 客户端初始化");
        }
    }

    /**
     * 锁内发布新启用标志及空客户端、递增代次；锁外停止旧客户端并建立新连接；仅代次仍有效时发布。切换期间新的状态读取返回 DISABLED 或 DISCONNECTED，失败不回退旧客户端。
     *
     * @param snapshot 本次切换使用的配置快照
     * @return true 表示配置启用了 RCON（已尝试发布新客户端）；false 表示已禁用
     */
    private boolean switchRconClient(ConfigSnapshot snapshot) {
        boolean enabled = snapshot.valueOf(ConfigKeys.Rcon.ENABLE);

        RconClient previous;
        int generation;
        synchronized (rconLifecycleLock) {
            previous = rconState.client();
            // 发布新的启用标志与空客户端引用。
            rconState = enabled ? new RconState(true, null) : RconState.DISABLED;
            generation = ++rconGeneration;
        }

        if (previous != null) {
            // 锁外停止：不等待在途命令，也不会把 Socket 操作放进临界区
            previous.stop();
        }

        if (!enabled) {
            return false;
        }

        RconClient replacement = createRconClient(snapshot);
        // 锁外建连：IO / 认证失败只记录日志，客户端保持未连接；非受检异常向上抛出
        replacement.connect();

        boolean published;
        synchronized (rconLifecycleLock) {
            published = generation == rconGeneration;
            if (published) {
                // 一次性发布完整状态：启用标志与客户端同时生效
                rconState = new RconState(true, replacement);
            }
        }
        if (!published) {
            // 期间已进入关闭流程或发起了新的切换：丢弃这个迟到的客户端
            replacement.stop();
        }
        return true;
    }

    private RconClient createRconClient(ConfigSnapshot source) {
        return new RconClient(
                logger,
                source.valueOf(ConfigKeys.Rcon.HOST),
                source.valueOf(ConfigKeys.Rcon.PORT),
                source.valueOf(ConfigKeys.Rcon.PASSWORD));
    }

    public String sendRconCommand(String command) throws RconException {
        // 只读一次快照：启用标志与客户端必须来自同一个状态，避免读到"新配置 + 旧客户端"
        RconState state = rconState;
        if (!state.enabled()) {
            throw RconException.disabled();
        }
        RconClient client = state.client();
        if (client == null) {
            throw RconException.disconnected();
        }
        return client.sendCommand(command);
    }

    public JsonElement initMessagePrefixJsonObject(String messagePrefixText) {
        if (messagePrefixText == null) {
            messagePrefixText = "[鹊桥]";
        }

        String criteria = messagePrefixText.trim();

        if (criteria.isEmpty()) {
            JsonObject emptyObj = new JsonObject();
            emptyObj.addProperty("text", "");
            logger.info("消息前缀配置为空，已禁用前缀显示。");
            return emptyObj;
        }

        if ((criteria.startsWith("{") && criteria.endsWith("}")) || (criteria.startsWith("[") && criteria.endsWith("]"))) {
            try {
                JsonElement element = gson.fromJson(messagePrefixText, JsonElement.class);

                if (element.isJsonObject()) {
                    logger.info("消息前缀已成功解析为 MC 组件格式 (JSON Object)。");
                    return element;
                } else if (element.isJsonArray()) {
                    JsonArray array = element.getAsJsonArray();
                    if (!(array.size() == 0) && array.get(0).isJsonObject()) {
                        logger.info("消息前缀已成功解析为 MC 组件格式 (JSON Array)。");
                        return element;
                    }
                }
            } catch (JsonSyntaxException e) {
                if (criteria.startsWith("{")) {
                    logger.warn("检测到前缀尝试使用 JSON 格式但语法错误: {}", e.getMessage());
                }
            }
        }

        logger.info("消息前缀将采用默认风格的文本前缀: {}", messagePrefixText);
        JsonObject obj = new JsonObject();
        obj.addProperty("text", messagePrefixText);
        obj.addProperty("color", "yellow");
        return obj;
    }

    /**
     * @return 配置运行时状态（<b>唯一</b>配置状态来源）
     */
    public Config getConfig() {
        return config;
    }

    /**
     * 仅供受控测试/工具替换 Config 引用，不会重接已构造的协作者；正常 reload 原地更新配置。
     *
     * @param config 新的配置运行时状态
     */
    public void setConfig(Config config) {
        if (config == null) {
            throw new IllegalArgumentException("Config 不能为 null");
        }
        this.config = config;
    }

    public Logger getLogger() {
        return logger;
    }

    /**
     * 替换日志实现。只影响之后通过 {@link #getLogger()} 读取的路径；已构造的协作者
     * 在构造时即捕获 logger，不受影响。
     *
     * @param logger 新的日志实现
     */
    public void setLogger(Logger logger) {
        this.logger = logger;
    }
    public WebsocketManager getWebsocketManager() {
        return websocketManager;
    }

    /**
     * @return 本 Runtime 独占的状态采集器（实例级，不与其他 Runtime 共享）
     */
    public ServerStatusCollector getServerStatusCollector() {
        return serverStatusCollector;
    }

    /**
     * @return 服务端版本，由平台上下文提供
     */
    public String getServerVersion() {
        return platformContext.getServerVersion();
    }

    /**
     * @return 平台类型，由平台上下文提供
     */
    public String getServerType() {
        return platformContext.getServerType();
    }

    public Gson getGson() {
        return gson;
    }

    public JsonElement getMessagePrefixJsonElement() {
        return messagePrefixJsonElement;
    }
}
