package io.github.theword.queqiao.core.runtime;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.config.io.ConfigDocument;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.constant.BaseConstant;
import io.github.theword.queqiao.core.constant.WebsocketConstantMessage;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.extension.QueQiaoExtension;
import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.lifecycle.RuntimeService;
import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlatformMetadata;
import io.github.theword.queqiao.core.platform.QueQiaoVersionProvider;
import io.github.theword.queqiao.core.utils.GsonUtils;
import io.github.theword.queqiao.core.utils.RuntimeUtils;
import io.github.theword.queqiao.core.utils.WebsocketManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/**
 * 装配并管理一次 Core 运行所需组件。平台提供上下文与可选扩展；Runtime 持有配置、WebSocket、协议分发和显式登记的服务。生命周期单向，不复用终态实例。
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
    private final HandleProtocolMessage handleProtocolMessage;

    private final Function<ConfigSnapshot, Collection<RuntimeCapabilities.Entry>> declarations;

    private final Logger logger;
    private volatile WebsocketManager websocketManager;
    private volatile List<String> shutdownFailures = Collections.emptyList();
    private volatile JsonElement messagePrefixJsonElement;

    /** 新的一次性装配窗口。默认无路由、无 WS、无可选后台服务。 */
    public static RuntimeBuilder builder(AbstractPlatformContext<?, ?, ?> platform) {
        return builder((PlatformMetadata) platform);
    }

    /** 最小宿主可仅实现元数据。 */
    public static RuntimeBuilder builder(PlatformMetadata platform) {
        return new RuntimeBuilder(platform);
    }

    public PlatformMetadata getMetadata() {
        return metadata;
    }

    QueQiaoRuntime(RuntimeBuilder plan) {
        this.logger = plan.logger != null ? plan.logger : Logger.jdk(BaseConstant.MODULE_NAME);
        this.metadata = plan.platform;
        this.platformContext = metadata instanceof AbstractPlatformContext
                ? (AbstractPlatformContext<?, ?, ?>) metadata : null;
        this.access = plan.access;
        this.websocketSelected = plan.websocketIndex >= 0;
        this.gson = GsonUtils.getGson();
        this.runtimeConfig = plan.config;
        this.utils = new RuntimeUtils(runtimeConfig.current(), logger);
        this.declarations = plan.capabilities;

        // 先准备传输资源，所有服务启动成功后才开放端点。
        List<RuntimeService> services = new ArrayList<>(plan.services);
        if (websocketSelected) services.add(plan.websocketIndex, new WebsocketManagerService());
        services.forEach(lifecycle::add);

        List<Api<?, ?>> apis = new ArrayList<>(plan.apis);
        if (plan.configureApis != null) plan.configureApis.accept(apis);
        installExtensions(plan.extensions, apis);
        this.handleProtocolMessage = new HandleProtocolMessage(logger, gson, apis, utils);
        plan.declarations.forEach(declaration -> declaration.accept(runtimeConfig.registry()));
    }

    RuntimeCapabilities capabilities() {
        return capabilities(getConfig().snapshot());
    }

    private RuntimeCapabilities capabilities(ConfigSnapshot config) {
        return new RuntimeCapabilities(handleProtocolMessage.registeredRouteNames(), declarations.apply(config),
                websocketSelected && config.valueOf(ConfigKeys.ENABLE));
    }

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

    private void installExtensions(
            Collection<? extends QueQiaoExtension> extensions, List<Api<?, ?>> apis) {
        RuntimeExtensionContext context = new RuntimeExtensionContext(apis, logger);
        try {
            for (QueQiaoExtension extension : extensions) {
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

    /** 仅旧组合平台提供此上下文，最小宿主返回 null。通用代码使用 getMetadata()。 */
    public AbstractPlatformContext<?, ?, ?> getPlatformContext() {
        return platformContext;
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
                    logger.error("Runtime 启动失败后的清理也失败：{}", cleanupError.getClass().getSimpleName());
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
                logger.error("鹊桥关闭流程已执行完毕，有 {} 项资源未确认停止", shutdownFailures.size());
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
                    logger.warn("检测到前缀尝试使用 JSON 格式但语法错误: {}", e.getClass().getSimpleName());
                }
            }
        }

        logger.info("消息前缀将采用默认风格的文本前缀");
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
     * 已创建的 RuntimeUtils 仍读取原实例，WebsocketManager 在 restart 时接收当前引用。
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

    public WebsocketManager getWebsocketManager() {
        return websocketManager;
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
