package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.io.ConfigDocument;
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
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.QueQiaoVersionProvider;
import io.github.theword.queqiao.core.protocol.handler.status.ServerStatusCollector;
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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 装配并管理一次 Core 运行所需组件。平台提供上下文与可选扩展；Runtime 持有配置、WebSocket、RCON、协议分发与翻译调度。生命周期单向，不复用终态实例。
 */
public final class QueQiaoRuntime {

    /** start、reload、shutdown 在锁内检查和迁移状态。异步回调只读状态，无需等待生命周期操作。 */
    private final Object operationLock = new Object();
    private volatile RuntimeState state = RuntimeState.NEW;

    /** 宿主提供的平台上下文。 */
    public final AbstractPlatformContext<?, ?, ?> platformContext;

    /** 持有构造时的 Config 与 Logger。 */
    public final RuntimeUtils utils;

    private final Gson gson;
    private final RuntimeConfig runtimeConfig;
    private final RuntimeRcon rcon;
    private final ServerStatusCollector serverStatusCollector;
    private final DynamicCommandService dynamicCommandService;
    private final HandleProtocolMessage handleProtocolMessage;

    /** 最终路由中仍由默认实例处理的主名。自定义同名替换不继承默认能力。 */
    private final Set<String> builtInNames;

    private volatile Logger logger;
    private volatile WebsocketManager websocketManager;
    private volatile List<String> shutdownFailures = Collections.emptyList();
    private volatile JsonElement messagePrefixJsonElement;

    private QueQiaoRuntime(
            Logger logger,
            AbstractPlatformContext<?, ?, ?> platformContext,
            Consumer<List<Api<?, ?>>> apiConfigurer,
            Collection<? extends QueQiaoExtension> extensions
    ) {
        this.logger = logger;
        this.rcon = new RuntimeRcon(() -> this.logger);
        this.gson = GsonUtils.getGson();
        this.platformContext = platformContext;
        this.runtimeConfig = new RuntimeConfig();
        this.utils = new RuntimeUtils(runtimeConfig.current(), logger);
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
        List<Api<?, ?>> defaults = DefaultApis.all(
                platformContext,
                this.serverStatusCollector,
                this::sendRconCommand,
                runtimeConfig::current,
                logger,
                this.dynamicCommandService);
        List<Api<?, ?>> apis = new ArrayList<>(defaults);
        if (apiConfigurer != null) {
            apiConfigurer.accept(apis);
        }
        installExtensions(extensions, apis);
        this.handleProtocolMessage = new HandleProtocolMessage(logger, this.gson, apis, this.utils);
        Set<String> retained = new HashSet<>();
        for (Api<?, ?> original : defaults) {
            if (apis.stream().anyMatch(api -> api == original)) {
                retained.add(original.name());
            }
        }
        this.builtInNames = Collections.unmodifiableSet(retained);
    }

    /** 仅供 Core 内读取，不执行请求、不发送事件，也不等待生命周期操作。 */
    RuntimeCapabilities capabilities() {
        return capabilities(getConfig().snapshot());
    }

    private RuntimeCapabilities capabilities(ConfigSnapshot config) {
        PlatformCapabilityProvider provider = platformContext instanceof PlatformCapabilityProvider
                ? (PlatformCapabilityProvider) platformContext : null;
        return new RuntimeCapabilities(handleProtocolMessage.registeredRouteNames(), builtInNames,
                provider, config, rcon.availability());
    }

    /** 端点在 doStart 的最后一步启动，首个握手可能早于 RUNNING。 */
    private boolean canAnnounce() {
        RuntimeState phase = state;
        return (phase == RuntimeState.STARTING || phase == RuntimeState.RUNNING)
                && getConfig().get(ConfigKeys.ENABLE);
    }

    private String capabilityNotice() {
        if (!canAnnounce()) {
            return null;
        }
        ConfigSnapshot config = getConfig().snapshot();
        RuntimeCapabilities snapshot = capabilities(config);
        if (!snapshot.websocketEnabled) {
            return null;
        }
        ServerCapabilitiesEvent event = new ServerCapabilitiesEvent(snapshot);
        fillEventContext(event, config.valueOf(ConfigKeys.SERVER_NAME));
        String json = gson.toJson(event);
        return canAnnounce() ? json : null;
    }

    private static void installExtensions(
            Collection<? extends QueQiaoExtension> extensions, List<Api<?, ?>> apis) {
        RuntimeExtensionContext context = new RuntimeExtensionContext(apis);
        try {
            for (QueQiaoExtension extension : extensions) {
                Objects.requireNonNull(extension, "extensions 中不得包含 null 元素");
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
        QueQiaoRuntime runtime = new QueQiaoRuntime(runtimeLogger, platformContext, apiConfigurer, extensions);
        if (configurer != null) {
            configurer.accept(runtime.getConfigRegistry());
        }
        return runtime;
    }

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
        return start(platformContext, Collections.emptyList());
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
        return start(platformContext, discoverExtensions(discovery));
    }

    private static Collection<? extends QueQiaoExtension> discoverExtensions(
            QueQiaoExtensionDiscovery discovery) {
        Objects.requireNonNull(discovery, "discovery");
        return Objects.requireNonNull(discovery.discover(),
                "discovery.discover() 不得返回 null：没有扩展时请返回空集合");
    }

    /**
     * 为已启动的 Runtime 创建命令路由。NCS 为方法级泛型。
     *
     * @param <NCS> 平台原生命令来源类型
     * @return 命令路由
     */
    public <NCS> CommandRouter<NCS> createCommandRouter() {
        return new CommandRouter<>(logger, getConfig(), websocketManager, this::reload, this::sendEvent);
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
            if (runtime != null) {
                runtime.sendEvent(event);
            }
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

    /**
     * @return 当前配置文档（含未知字段）
     */
    public ConfigDocument getConfigDocument() {
        return runtimeConfig.document();
    }

    /**
     * @return 配置 Schema
     */
    public ConfigRegistry getConfigRegistry() {
        return runtimeConfig.registry();
    }

    /** 仅 NEW 状态可启动。失败时尝试清理已创建资源，进入 FAILED 并重新抛出原异常；需要重启时创建新实例。 */
    public void start() {
        synchronized (operationLock) {
            if (state != RuntimeState.NEW) {
                throw new IllegalStateException("QueQiaoRuntime 当前状态不允许启动: " + state);
            }
            state = RuntimeState.STARTING;
            try {
                doStart();
                state = RuntimeState.RUNNING;
            } catch (Throwable startupError) {
                // STARTING 时 shutdown() 不执行清理。
                try {
                    shutdownResources();
                } catch (Throwable cleanupError) {
                    logger.error("Runtime 启动失败后的清理也失败", cleanupError);
                }
                state = RuntimeState.FAILED;
                throw startupError;
            }
        }
    }

    /**
     * @return 当前生命周期状态
     */
    public RuntimeState getState() {
        return state;
    }

    private void doStart() {
        logger.info(BaseConstant.LAUNCHING);

        runtimeConfig.registry().freeze();
        runtimeConfig.load(platformContext.getDataDirectory(), logger);

        logger.info(BaseConstant.INITIALIZED);

        messagePrefixJsonElement = initMessagePrefixJsonObject(getConfig().get(ConfigKeys.MESSAGE_PREFIX));
        platformContext.getTranslationService()
                .reload(getConfig().get(ConfigKeys.ENABLE_TRANSLATION));
        serverStatusCollector.initPingTarget();
        serverStatusCollector.startRefreshScheduler(
                getConfig().get(ConfigKeys.Status.REFRESH_INTERVAL_SECONDS));
        // 接受 WebSocket 请求前先完成 RCON 连接尝试。
        if (!rcon.apply(getConfig().snapshot())) {
            logger.info("Rcon 未启用，跳过 Rcon 客户端初始化");
        }
        dynamicCommandService.start();
        initWebsocketManager();
    }

    /**
     * 仅 RUNNING 状态可重载。暂停 WebSocket，在当前 Config 实例上加载配置，然后切换 RCON 并更新其余组件。
     * 校验失败保留旧值和文档。提交之后的组件故障不会回滚已提交的配置。
     * 即使暂停失败也在 finally 中尝试恢复已有 Manager，恢复异常追加到主异常。进度消息不保证端点已就绪。
     *
     * @return 重载结果，携带本应展示给用户的进度消息
     */
    public ReloadResult reload() {
        synchronized (operationLock) {
            if (state != RuntimeState.RUNNING) {
                throw new IllegalStateException("QueQiaoRuntime 当前状态不允许 reload: " + state);
            }

            List<String> messages = new ArrayList<>();
            WebsocketManager manager = websocketManager;
            Throwable reloadFailure = null;

            try {
                if (manager != null) {
                    // 先停止接入：RCON 切换期间不应再有新的协议请求进入 Runtime。
                    messages.addAll(manager.suspend());
                }

                runtimeConfig.load(platformContext.getDataDirectory(), logger);
                // 先切换 RCON，再更新其它组件；中止旧连接也有助于释放在途协议回调。
                if (!rcon.apply(getConfig().snapshot())) {
                    logger.info("Rcon 已根据新配置禁用并关闭连接");
                }
                messagePrefixJsonElement = initMessagePrefixJsonObject(getConfig().get(ConfigKeys.MESSAGE_PREFIX));
                platformContext.getTranslationService()
                        .reload(getConfig().get(ConfigKeys.ENABLE_TRANSLATION));
                serverStatusCollector.initPingTarget();
                serverStatusCollector.updateRefreshInterval(getConfig().get(ConfigKeys.Status.REFRESH_INTERVAL_SECONDS));
            } catch (RuntimeException | Error e) {
                reloadFailure = e;
                throw e;
            } finally {
                if (manager != null) {
                    try {
                        // 配置加载失败时 config 仍是原配置，因此这里等价于"按原配置恢复"。
                        messages.addAll(manager.restart(getConfig()));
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
            if (state != RuntimeState.RUNNING) {
                return;
            }
            state = RuntimeState.STOPPING;
            try {
                shutdownResources();
            } finally {
                state = RuntimeState.STOPPED;
            }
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
            try {
                WebsocketManager.StopResult result = manager.stopWithResult(
                        1000, WebsocketConstantMessage.SHUTDOWN);
                if (result.isServerStopped()) {
                    websocketManager = null;
                } else {
                    String detail = "WebSocket Server 未确认停止（selector 线程可能仍在运行，端口可能仍在监听）";
                    failures.add("WebsocketManager: " + detail);
                    logger.error("关闭资源失败：WebsocketManager - {}", detail);
                }
            } catch (RuntimeException | Error e) {
                recordShutdownFailure(failures, "WebsocketManager", e);
            }
        }

        try {
            if (!rcon.stop()) {
                String detail = "连接未确认释放（abort 失败，连接引用仍被保留）";
                failures.add("RconClient: " + detail);
                logger.error("关闭资源失败：RconClient - {}", detail);
            }
        } catch (RuntimeException | Error e) {
            recordShutdownFailure(failures, "RconClient", e);
        }

        // 翻译服务归属平台，Runtime 仅停用。
        try {
            platformContext.getTranslationService().disable();
        } catch (RuntimeException | Error e) {
            recordShutdownFailure(failures, "TranslationService", e);
        }

        shutdownFailures = Collections.unmodifiableList(failures);
    }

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
        fillEventContext(baseEvent, getConfig().get(ConfigKeys.SERVER_NAME));
        manager.sendEvent(baseEvent);
    }

    void fillEventContext(BaseEvent event, String serverName) {
        event.fillServerContext(serverName, platformContext.getServerVersion(), platformContext.getServerType(),
                CoreVersion.VALUE, readQueQiaoVersion());
    }

    private String readQueQiaoVersion() {
        if (!(platformContext instanceof QueQiaoVersionProvider)) {
            return null;
        }
        try {
            String version = ((QueQiaoVersionProvider) platformContext).getQueQiaoVersion();
            return version == null || version.trim().isEmpty() ? null : version.trim();
        } catch (RuntimeException unavailable) {
            // 可选元数据读取失败不影响事件发布。
            return null;
        }
    }

    private void initWebsocketManager() {
        websocketManager = new WebsocketManager(logger, gson, handleProtocolMessage, getConfig(), utils,
                this::capabilityNotice);
        websocketManager.setConnectionCloseListener(dynamicCommandService::onConnectionClosed);
        websocketManager.start();
    }

    public String sendRconCommand(String command) throws RconException {
        return rcon.execute(command);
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
                    if (array.size() > 0 && array.get(0).isJsonObject()) {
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
     * @return 当前配置实例，正常重载保留其引用
     */
    public Config getConfig() {
        return runtimeConfig.current();
    }

    /**
     * 仅供受控测试或工具替换 Config 引用，调用方应避免与生命周期操作并发使用。
     * 已创建的 RuntimeUtils 和 CommandRouter 仍读取原实例，WebsocketManager 在 restart 时接收当前引用。
     * 后续 {@link #reload()} 只更新替换后的实例，无法重新绑定旧工具和旧路由。
     * 此方法不更新注册表、文档或连接。建议使用同一注册表创建替换实例。
     *
     * @param config 新的配置运行时状态
     */
    public void setConfig(Config config) {
        runtimeConfig.replace(config);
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
