package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.io.ConfigDocument;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.api.DefaultApis;
import io.github.theword.queqiao.core.api.DefaultApis.Operation;
import io.github.theword.queqiao.core.lifecycle.RuntimeService;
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
import io.github.theword.queqiao.core.platform.PlatformMetadata;
import io.github.theword.queqiao.core.platform.ServerMetrics;
import io.github.theword.queqiao.core.platform.DynamicCommandSync;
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

    private final PlatformMetadata metadata;

    /** 兼容上下文，最小宿主为 null。新调用方请使用 getMetadata()。 */
    public final AbstractPlatformContext<?, ?, ?> platformContext;

    /** 持有构造时的 Config 与 Logger。 */
    public final RuntimeUtils utils;

    private final RuntimeLifecycle lifecycle = new RuntimeLifecycle();
    private final RuntimeBuilder.Access access;
    private final boolean websocketSelected;
    private boolean reloading;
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

    /** 新的一次性装配窗口。默认无路由、无 WS、无可选后台服务。 */
    public static RuntimeBuilder builder(AbstractPlatformContext<?, ?, ?> platform) {
        return builder((PlatformMetadata) platform);
    }

    /** 最小宿主可仅实现元数据。选择内置操作时检查对应能力。 */
    public static RuntimeBuilder builder(PlatformMetadata platform) {
        return new RuntimeBuilder(platform);
    }

    public PlatformMetadata getMetadata() {
        return metadata;
    }

    QueQiaoRuntime(RuntimeBuilder plan, Consumer<List<Api<?, ?>>> apiConfigurer) {
        this.logger = LoggerFactory.getLogger(BaseConstant.MODULE_NAME);
        this.metadata = plan.platform;
        this.platformContext = metadata instanceof AbstractPlatformContext
                ? (AbstractPlatformContext<?, ?, ?>) metadata : null;
        if (plan.translation && platformContext == null) {
            throw new IllegalArgumentException("Translation requires AbstractPlatformContext");
        }
        boolean dynamic = plan.dynamic || plan.defaults.contains(Operation.DYNAMIC_COMMANDS);
        if (dynamic && !(metadata instanceof DynamicCommandSync)) {
            throw new IllegalArgumentException("Missing platform capability: DynamicCommandSync");
        }
        this.access = plan.access;
        this.websocketSelected = plan.websocket;
        this.rcon = new RuntimeRcon(() -> this.logger);
        this.gson = GsonUtils.getGson();
        this.runtimeConfig = new RuntimeConfig();
        this.utils = new RuntimeUtils(runtimeConfig.current(), logger);
        this.serverStatusCollector = plan.status || plan.defaults.contains(Operation.GET_STATUS)
                ? new ServerStatusCollector(metadata::getServerType, metadata::getServerVersion,
                        () -> {
                            if (!(metadata instanceof ServerMetrics)) return null;
                            PlatformResult<ServerPerformance> result = ((ServerMetrics) metadata).getServerPerformance();
                            return result == null || !result.isSuccess() ? null : result.getData();
                        }, logger) : null;
        this.dynamicCommandService = dynamic
                ? new DynamicCommandService(logger, (DynamicCommandSync) metadata, new DynamicCommandStore(
                        metadata.getDataDirectory().resolve("custom-commands.json"), gson, logger))
                : null;

        if (plan.translation) lifecycle.add(new Translation());
        if (serverStatusCollector != null) lifecycle.add(new Status());
        if (plan.rcon || plan.defaults.contains(Operation.SEND_RCON_COMMAND)) lifecycle.add(new RconClientService());
        // 先准备传输资源，等所有服务启动后才开放端点。关闭时先阻断分发、撤销动态命令。
        if (plan.websocket) lifecycle.add(new WebsocketManagerService());
        if (dynamicCommandService != null) lifecycle.add(new DynamicCommands());
        plan.services.forEach(lifecycle::add);

        List<Api<?, ?>> defaults = DefaultApis.selected(plan.defaults, metadata,
                serverStatusCollector, this::sendRconCommand, runtimeConfig::current, logger, dynamicCommandService);
        List<Api<?, ?>> apis = new ArrayList<>(defaults);
        apis.addAll(plan.apis);
        if (apiConfigurer != null) {
            apiConfigurer.accept(apis);
        }
        installExtensions(plan.extensions, apis);
        this.handleProtocolMessage = new HandleProtocolMessage(logger, this.gson, apis, this.utils);
        Set<String> retained = new HashSet<>();
        for (Api<?, ?> original : defaults) {
            if (apis.stream().anyMatch(api -> api == original)) {
                retained.add(original.name());
            }
        }
        this.builtInNames = Collections.unmodifiableSet(retained);
        plan.declarations.forEach(declaration -> declaration.accept(runtimeConfig.registry()));
    }

    /** 仅供 Core 内读取，不执行请求、不发送事件，也不等待生命周期操作。 */
    RuntimeCapabilities capabilities() {
        return capabilities(getConfig().snapshot());
    }

    private RuntimeCapabilities capabilities(ConfigSnapshot config) {
        PlatformCapabilityProvider provider = metadata instanceof PlatformCapabilityProvider
                ? (PlatformCapabilityProvider) metadata : null;
        return new RuntimeCapabilities(handleProtocolMessage.registeredRouteNames(), builtInNames,
                provider, config, rcon.availability(), websocketSelected);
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
        // 兼容入口始终准备全部服务，即使旧 apiConfigurer 删除了相应路由。
        RuntimeBuilder plan = builder(platformContext).defaultsAll().translation().websocket();
        plan.extensions.addAll(extensions);
        QueQiaoRuntime runtime = new QueQiaoRuntime(plan, apiConfigurer);
        if (configurer != null) {
            configurer.accept(runtime.getConfigRegistry());
        }
        return runtime;
    }

    /**
     * 兼容入口，启用全部默认 API 与服务，不安装扩展。按需装配请使用 {@link #builder}。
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

    /** 仅旧组合平台提供此上下文，最小宿主返回 null。通用代码使用 getMetadata()。 */
    public AbstractPlatformContext<?, ?, ?> getPlatformContext() {
        return platformContext;
    }

    /**
     * @return 动态命令服务，显式装配未选择时为 null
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
                    shutdownResources(startupError);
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
        runtimeConfig.load(metadata.getDataDirectory(), logger);

        logger.info(BaseConstant.INITIALIZED);

        messagePrefixJsonElement = initMessagePrefixJsonObject(getConfig().get(ConfigKeys.MESSAGE_PREFIX));
        access.owner = this;
        lifecycle.start();
        if (websocketManager != null) websocketManager.start();
    }

    /**
     * 仅 RUNNING 状态可重载。暂停 WebSocket，在当前 Config 实例上加载配置，然后按服务注册顺序重载。
     * 校验失败保留旧值和文档。提交之后的组件故障不会回滚已提交的配置。
     * 即使暂停失败也在 finally 中尝试恢复已有 Manager，恢复异常追加到主异常。进度消息不保证端点已就绪。
     *
     * @return 重载结果，携带本应展示给用户的进度消息
     */
    public ReloadResult reload() {
        synchronized (operationLock) {
            if (reloading) throw new IllegalStateException("Recursive reload");
            reloading = true;
            try {
                return doReload();
            } finally {
                reloading = false;
            }
        }
    }

    private ReloadResult doReload() {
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

            runtimeConfig.load(metadata.getDataDirectory(), logger);
            messagePrefixJsonElement = initMessagePrefixJsonObject(getConfig().get(ConfigKeys.MESSAGE_PREFIX));
            lifecycle.reload();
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
                        if (reloadFailure != restartError) reloadFailure.addSuppressed(restartError);
                    } else {
                        throw restartError;
                    }
                }
            }
        }
        return new ReloadResult(messages);
    }

    /**
     * 串行关闭 Runtime，仅 RUNNING 进入 STOPPING → STOPPED；其他状态不执行清理。独立清理资源并记录明确失败，STOPPED 不代表所有资源已确认释放。
     */
    public void shutdown() {
        synchronized (operationLock) {
            if (reloading) throw new IllegalStateException("Cannot shutdown during reload");
            if (state != RuntimeState.RUNNING) {
                return;
            }
            state = RuntimeState.STOPPING;
            try {
                shutdownResources(null);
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

    private void shutdownResources(Throwable startupFailure) {
        handleProtocolMessage.closeDispatch();
        try {
            shutdownFailures = lifecycle.stop(logger, startupFailure);
        } finally {
            access.owner = null;
        }
    }

    private final class Translation implements RuntimeService {
        @Override public void start() { reload(); }
        @Override public void reload() {
            platformContext.getTranslationService().reload(getConfig().get(ConfigKeys.ENABLE_TRANSLATION));
        }
        @Override public void stop() { platformContext.getTranslationService().disable(); }
    }

    private final class Status implements RuntimeService {
        @Override public void start() {
            serverStatusCollector.initPingTarget();
            serverStatusCollector.startRefreshScheduler(getConfig().get(ConfigKeys.Status.REFRESH_INTERVAL_SECONDS));
        }
        @Override public void reload() {
            serverStatusCollector.initPingTarget();
            serverStatusCollector.updateRefreshInterval(getConfig().get(ConfigKeys.Status.REFRESH_INTERVAL_SECONDS));
        }
        @Override public void stop() { serverStatusCollector.stopRefreshScheduler(); }
    }

    private final class RconClientService implements RuntimeService {
        @Override public void start() { reload(); }
        @Override public void reload() { rcon.apply(getConfig().snapshot()); }
        @Override public void stop() {
            if (!rcon.stop()) throw new IllegalStateException("RCON 连接未确认释放");
        }
    }

    private final class DynamicCommands implements RuntimeService {
        @Override public void start() { dynamicCommandService.start(); }
        @Override public void onConnectionClosed(String id) { dynamicCommandService.onConnectionClosed(id); }
        @Override public void stop() {
            PlatformResult<Void> result = dynamicCommandService.stop();
            if (!result.isSuccess()) throw new IllegalStateException("DynamicCommandService: " + result.getMessage());
        }
    }

    private final class WebsocketManagerService implements RuntimeService {
        @Override public void start() {
            websocketManager = new WebsocketManager(logger, gson, handleProtocolMessage, getConfig(), utils,
                    QueQiaoRuntime.this::capabilityNotice);
            websocketManager.setConnectionCloseListener(id -> {
                if (state == RuntimeState.RUNNING || state == RuntimeState.STARTING) {
                    lifecycle.connectionClosed(id, logger);
                }
            });
        }

        @Override public void stop() {
            if (websocketManager == null) return;
            WebsocketManager.StopResult result = websocketManager.stopWithResult(
                    1000, WebsocketConstantMessage.SHUTDOWN);
            if (!result.isServerStopped()) {
                throw new IllegalStateException("WebSocket Server 未确认停止（端口可能仍在监听）");
            }
            websocketManager = null;
        }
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
        event.fillServerContext(serverName, metadata.getServerVersion(), metadata.getServerType(),
                CoreVersion.VALUE, readQueQiaoVersion());
    }

    private String readQueQiaoVersion() {
        if (!(metadata instanceof QueQiaoVersionProvider)) {
            return null;
        }
        try {
            String version = ((QueQiaoVersionProvider) metadata).getQueQiaoVersion();
            return version == null || version.trim().isEmpty() ? null : version.trim();
        } catch (RuntimeException unavailable) {
            // 可选元数据读取失败不影响事件发布。
            return null;
        }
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
     * @return 本 Runtime 独占的状态采集器，显式装配未选择时为 null
     */
    public ServerStatusCollector getServerStatusCollector() {
        return serverStatusCollector;
    }

    /**
     * @return 服务端版本，由平台上下文提供
     */
    public String getServerVersion() {
        return metadata.getServerVersion();
    }

    /**
     * @return 平台类型，由平台上下文提供
     */
    public String getServerType() {
        return metadata.getServerType();
    }

    public Gson getGson() {
        return gson;
    }

    public JsonElement getMessagePrefixJsonElement() {
        return messagePrefixJsonElement;
    }
}
