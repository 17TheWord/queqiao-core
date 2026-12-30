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
 * 鹊桥运行时：装配并托管一次运行所需的全部 Core 组件。
 *
 * <p>平台只需提供 {@link AbstractPlatformContext}（以及可选的扩展来源），
 * Config、WebSocket、RCON、命令路由、协议分发与翻译调度都由本类装配，
 * 平台不必了解 Core 的内部对象图。
 *
 * <p>生命周期单向：{@code NEW → STARTING → RUNNING → STOPPING → STOPPED}，
 * 启动失败进入 {@code FAILED}，不支持重启。
 */
public final class QueQiaoRuntime {

    // ------------------------------------------------------------------
    // 生命周期状态
    // ------------------------------------------------------------------

    /**
     * 生命周期状态，迁移单向，不支持重启。
     */
    private final AtomicReference<RuntimeState> state = new AtomicReference<>(RuntimeState.NEW);

    /**
     * 状态锁：只用于"检查状态 + 迁移状态"这类瞬时操作。
     *
     * <p><b>不得</b>在持有它时执行配置文件 IO、RCON 连接、WebSocket 停止/启动或线程 join。
     * 长操作由 {@link #operationLock} 串行化。
     */
    private final Object lifecycleLock = new Object();

    /**
     * 操作锁：串行化 {@code start()} / {@code reload()} / {@code shutdown()} 的<b>长操作</b>
     *
     * <p>它保证"配置加载、RCON 切换、WebSocket 停止/启动"这些慢步骤之间不会交错，
     * 也保证 {@code shutdown()} 不会与尚未完成的 {@code reload()} 并发销毁组件
     * （关闭会等当前操作结束后再开始清理）。
     *
     * <p>与 {@link #lifecycleLock} 的获取顺序固定为 {@code operationLock → lifecycleLock}，
     * 不存在反向路径，因此不会死锁。
     */
    private final Object operationLock = new Object();

    // ------------------------------------------------------------------
    // 构造后不再变化的字段：用 final 保证安全发布
    // ------------------------------------------------------------------

    /**
     * Runtime 作用域辅助能力，随 Runtime 创建一次后不再替换。
     */
    public final RuntimeUtils utils;

    private final Gson gson;

    /**
     * 协议分发入口，与传输方式无关；构造后不可变，可跨连接与线程共享。
     */
    private final HandleProtocolMessage handleProtocolMessage;

    /**
     * 服务器状态采集器。实例级持有，不与其他 Runtime 共享状态；生命周期由 Runtime
     * 管理（start 启动、reload 刷新、shutdown 停止）。
     */
    private final ServerStatusCollector serverStatusCollector;

    /**
     * 动态命令服务：管理动态命令注册、平台同步与持久化。
     */
    private final DynamicCommandService dynamicCommandService;

    // ------------------------------------------------------------------
    // 会随 start / reload / shutdown 变化的字段
    //
    // 标记为 volatile 只保证单字段可见性；并发 reload 期间可能瞬时读到新旧混合的值。
    // ------------------------------------------------------------------

    /**
     * 配置 Schema（整个 Runtime 只有一份）
     */
    private final ConfigRegistry configRegistry;

    /**
     * 配置运行时状态（<b>唯一</b>配置状态来源）
     */
    private volatile Config config;

    /**
     * 当前配置文档，保留未知字段与原始结构，供 Writer / Checker / Synchronizer 使用。
     */
    private volatile ConfigDocument configDocument;

    /**
     * 日志实现。非 final 以支持 {@link #setLogger(Logger)}；已在构造时捕获 logger 的
     * 协作者不受运行期替换影响。
     */
    private volatile Logger logger;

    /**
     * 平台上下文，构造时注入，之后不再变化。
     */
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

    /**
     * 最近一次关闭流程中<b>观察到的</b>明确失败或未能确认的停止结果
     *
     * <p>空列表表示：本次关闭流程<b>没有观察到明确的资源停止失败</b>。
     * 它<b>不</b>表示所有资源都已确认释放——例如 WebSocket Client 采用异步 close，
     * 关闭请求发出后不等对端握手完成，因此"没有失败记录"不等于"连接已完全关闭"。
     *
     * <p>非空表示关闭流程<b>已执行完毕</b>，但下列资源未能确认停止（详见对应 ERROR 日志）。
     *
     * <p>存在的原因：{@link RuntimeState#STOPPED} 只能表达"关闭流程结束"，
     * 不能表达"所有底层资源都已释放"。本字段是二者的最小区分手段，
     * 不引入历史实例管理，也不改变状态机。
     */
    private volatile List<String> shutdownFailures = Collections.emptyList();

    /**
     * RCON 的不可变状态快照
     *
     * <p>"是否启用"与"当前客户端"必须<b>同时生效</b>：若用两个独立的 volatile 字段表达，
     * 调用方就可能读到"新配置 + 旧客户端"的混合状态（reload 期间命令被发往旧 Host）。
     * {@link #sendRconCommand(String)} 只读取一次快照，因此每次调用看到的都是完整状态。
     *
     * <p>实例一旦发布就不再修改；切换时构造新实例并整体替换。
     */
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

    /**
     * RCON 切换代次
     *
     * <p>每次"摘除旧引用"时递增。切换流程在锁外建连完成后，只有代次未变时才允许发布
     * 新客户端——避免迟到的切换结果覆盖更新的状态（例如已进入关闭流程）。
     * 由 {@link #rconLifecycleLock} 保护。
     */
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
        // 配置系统接线：Schema 只注册一次，Config 只建一份，全局唯一配置状态
        this.configRegistry = new ConfigRegistry();
        ConfigKeys.registerAll(this.configRegistry);
        this.config = new Config(this.configRegistry);
        this.configDocument = ConfigDocument.empty();
        // Runtime 作用域辅助能力：只依赖 Config 与 Logger，不反向持有 Runtime
        this.utils = new RuntimeUtils(this.config, this.logger);
        // 状态采集器为实例级：先于协议层创建，再注入给协议分发链。
        // 平台类型与版本以 Supplier 形式传入，采集快照时才现取——这样平台可以先 create()
        // 再等服务器启动完成，不必在构造瞬间就拿到版本。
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
        // 协议层接线（固定顺序，全部发生在 ProtocolRouter 构造之前）：
        //   1. 铺默认批次   2. 交给使用方自由增删（自愿注册）   3. 安装 Extension 贡献的 API
        // 三者写入的是<b>同一份</b>列表，因此 Extension 与内置 API 共享同一张路由表，
        // 不存在第二套路由，也不会因为"来源不同"而产生行为差异。
        // 这里传入 this::sendRconCommand 是安全的：该 lambda 只在收到请求时才会被调用，
        // 此时对象早已构造完成（构造期间不会被发布）。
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
     * 安装 Extension：把每个扩展贡献的 API 加入同一份最终 API 集合
     *
     * <p>注册阶段结束时<b>无条件 seal</b>（含异常路径）：扩展即使保存了 context 引用，
     * 也无法在装配结束后再向路由表追加 API，从而保住"路由表构造后不可变"这一不变量。
     *
     * <p><b>fail-fast</b>：集合含 null 元素、或任一扩展的 register 抛异常时，
     * 直接让 Runtime 构造失败。不采用"记日志后继续启动"——因为此时已可能有部分 API
     * 被注册，继续启动会得到一个状态不明确的 Runtime。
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
     * 创建运行时，并安装平台宿主提供的 {@link QueQiaoExtension}。
     *
     * <p>API 装配顺序：默认批次 → {@code apiConfigurer} → Extensions → seal；
     * 扩展与内置 API 进入同一份最终集合，共用同一套路由与 echo 机制。
     *
     * <p>fail-fast：{@code extensions} 为 null、含 null 元素，或任一扩展的
     * {@link QueQiaoExtension#register} 抛异常时直接失败，不会返回半装配的 Runtime。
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

    // ------------------------------------------------------------------
    // 便捷启动 API
    //
    // 普通平台只需要"平台上下文"（以及可选的扩展来源）这两样东西。
    // 上面的完整 create(...) 仍然保留，供 Core 测试、需要自定义 configurer /
    // apiConfigurer 的高级 Host 使用。
    // ------------------------------------------------------------------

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
     * 创建并启动运行时，不安装任何扩展。
     *
     * <p>等价于 {@code create(platformContext)} + {@code runtime.start()}；启动失败沿用
     * {@link #start()} 的语义，抛异常且 Runtime 已完成自清理。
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
     * 创建并启动运行时，扩展由平台的 {@link QueQiaoExtensionDiscovery} 发现。
     *
     * <p>支持扩展的平台最常用这一条：
     * {@code runtime = QueQiaoRuntime.start(platform, FabricExtensionDiscovery::discover);}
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
     * 创建本 Runtime 的命令路由。
     *
     * <p>前置条件：Runtime 必须已 {@link #start()} 成功 —— {@code WebsocketManager}
     * 只在 start 之后存在。{@code NCS} 是方法级泛型，Runtime 自身不被参数化。
     *
     * @param <NCS> 平台原生命令来源类型
     * @return 命令路由
     */
    public <NCS> CommandRouter<NCS> createCommandRouter() {
        return new CommandRouter<>(logger, config, websocketManager, this::reload, this::sendEvent);
    }

    /**
     * 创建一棵<b>在 Runtime 启动之前</b>即可构建的完整命令树。
     *
     * <p>调用时 Runtime 可以尚不存在：{@code Config}、{@code WebsocketManager} 与 reload
     * 都通过 {@code runtimeSupplier} 延迟获取，只有命令真正执行时才取值。
     * 因此节点名称、子节点与权限元数据在 Runtime 未启动时也可读取，平台可以在注册命令时
     * 就把整棵树映射到自己的命令 API，无需自行解析路径或实现补全。
     *
     * <p>返回的树已冻结（结构不可再修改），Runtime 被替换后
     * 也无需重建命令树 —— 下一次执行会通过供应商取到新实例。
     *
     * <p>Runtime 未就绪（供应商返回 null，或状态不是 {@link RuntimeState#RUNNING}）时，
     * 依赖运行状态的命令回执 {@link CommandConstant#RUNTIME_NOT_READY} 并安全返回，不抛异常。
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
            // 事件生命周期门控统一由 Runtime#sendEvent → WebsocketManager 负责，
            // 不在此处额外检查 state：与 shutdown 的非原子二次判断会制造虚假的保证。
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

    /**
     * 加载配置文件并提交到 {@link Config}。
     *
     * <p>{@code MISSING} / {@code EMPTY} 时使用 Schema 默认值并生成带注释的
     * {@code config.yml}；{@code VALID} 时只读不写；{@code INVALID} 时抛异常且不修改运行时状态。
     */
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

    /**
     * 用当前 Schema + 运行时值 + 文档生成 config.yml（唯一 YAML 输出入口）
     */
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

    /**
     * 启动运行时，只能启动一次。
     *
     * <p>仅 {@link RuntimeState#NEW} 状态可调用，其余状态抛 {@link IllegalStateException}；
     * 需要重启时应创建新的 Runtime 实例。
     *
     * <p>启动失败时先清理已创建的资源、把状态置为 {@link RuntimeState#FAILED}，
     * 再抛出原始异常（不包装）。因此平台不需要自己写 try/catch + rollback，
     * 也不会出现"抛异常却留下半启动 Runtime"的状态。
     */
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

        // §6 固定顺序：先把配置加载并提交，再启动任何依赖配置的服务。
        // 配置非法时这里会抛异常，从而不会出现"半套配置 + 服务已启动"的状态（§12/§38）。
        loadConfig();

        logger.info(BaseConstant.INITIALIZED);

        messagePrefixJsonElement = initMessagePrefixJsonObject(config.get(ConfigKeys.MESSAGE_PREFIX));
        // 翻译服务归属平台：Runtime 只按配置调度它的生命周期，不持有、也不自行创建。
        platformContext.getTranslationService()
                .reload(config.get(ConfigKeys.ENABLE_TRANSLATION));
        serverStatusCollector.initPingTarget();
        serverStatusCollector.startRefreshScheduler(
                config.get(ConfigKeys.Status.REFRESH_INTERVAL_SECONDS));
        // 先初始化 RCON，再开放 WebSocket：避免"WebSocket 已经在接收请求，而 RCON 还没准备好"
        // 的启动窗口。RCON 连接失败只会让 RCON 请求得到明确的不可用响应，不影响其它功能启动。
        initRconClient();
        dynamicCommandService.start();
        initWebsocketManager();
    }

    /**
     * 重载配置，并同步刷新依赖配置的组件（WebSocket、RCON、状态采集、翻译）。
     *
     * <p>只允许对 {@link RuntimeState#RUNNING} 的 Runtime 调用，其余状态抛
     * {@link IllegalStateException}。
     *
     * <p><b>时序</b>：先暂停 WebSocket 接入 → 加载配置 → <b>切换 RCON</b> →
     * 更新其它依赖配置的组件 → 最后按（新）配置恢复 WebSocket。
     * RCON 切换紧跟配置加载，保证 WebSocket 恢复时使用的 RCON 客户端已与当前配置一致；
     * 这样新旧连接也不会在"请求仍在流入"的窗口内交错，关闭旧 RCON 更不需要等待在途命令。
     *
     * <p><b>恢复必须发生</b>：Endpoint 的恢复位于 {@code finally}，即使配置非法或
     * RCON 切换失败也不会让 WebSocket 永久停服；若恢复本身失败且已有原始异常，
     * 两个异常都会被保留（后者作为 suppressed）。
     *
     * <p>不回执：进度消息作为 {@link ReloadResult} 返回，由调用方决定如何展示。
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
                // RCON 引用切换放在配置加载之后的第一位：
                //   1. finally 恢复 WebSocket 时，实际生效的 RCON 客户端一定与当前配置一致；
                //   2. 旧客户端的在途命令会被立即中止，从而释放占着解码线程的协议回调——
                //      正是它让 selector 卡在缓冲区等待上（见 WebsocketManager#suspend 的有界等待）。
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
     * 关闭运行时，幂等。
     *
     * <p>只有 {@link RuntimeState#RUNNING} 会真正清理资源并迁移到 {@code STOPPING → STOPPED}；
     * {@code NEW} 与 {@code FAILED} 保持原状态不变（因此"先 shutdown 再 start"仍然可行），
     * {@code STOPPED} / {@code STOPPING} 为 no-op。
     *
     * <p><b>关闭结果语义</b>：{@link RuntimeState#STOPPED} 表示<b>关闭流程已执行完毕</b>，
     * 不代表所有底层资源都已确认释放。各资源的确认程度不同（详见 {@link #shutdownResources()}），
     * 其中 WebSocket Client 采用异步 close，不等待对端关闭握手完成。
     *
     * <p><b>各资源独立清理</b>：某项失败不会阻止其余资源继续停止。失败会记 ERROR 日志，
     * 并可通过 {@link #getShutdownFailures()} 读取；该列表为空只表示
     * <b>没有观察到明确的资源停止失败</b>。
     *
     * <p>与 {@link #start()} 共享 {@link #operationLock}：不会中断进行中的启动，
     * 也会等待尚未完成的 {@code reload()} 结束后才开始清理，避免并发销毁组件。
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

    /**
     * 清理 Runtime 管理生命周期的资源，并停用平台翻译服务；
     * 顺序为状态采集器 → 动态命令 → WebSocket → RCON → 翻译服务。
     *
     * <p><b>各步骤相互隔离</b>：任何一步抛出异常或报告失败，都不会阻止后续步骤执行。
     * 失败会记录 ERROR 日志并汇总到 {@link #getShutdownFailures()}。
     *
     * <p><b>各资源的确认程度不同</b>，这正是"关闭流程执行完毕"不等于"所有资源已释放"的原因：
     * <ul>
     *     <li>{@code ServerStatusCollector}：只确认 {@code stopRefreshScheduler()} 正常返回，
     *         不推断其内部任务已瞬间终止；</li>
     *     <li>{@code WebsocketManager}：只确认 WebSocket Server 的 selector 线程已退出
     *         （{@link WebsocketManager.StopResult#isServerStopped()}）；
     *         <b>不</b>保证 WebSocket Client 的关闭握手已完成（那是异步 close）；</li>
     *     <li>{@code RconClient}：只确认 {@code abort()} 成功且连接引用被清除
     *         （{@code isConnected()} 为 false），不推断对端已处理完关闭；</li>
     *     <li>{@code TranslationService}：只确认 {@code disable()} 正常返回，
     *         不推断平台外部资源状态。</li>
     * </ul>
     *
     * <p>每一项自身幂等，因此本方法可被"启动失败回滚"与"正常关闭"共用。
     */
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
            // 只有确认 Server 已停止才断开管理入口：否则 Manager 内仍保留着未终止的 Server，
            // 清空引用会让它彻底失联（既无法再停止，也无法判断端口是否仍被占用）。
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
                // stop() 内部会吞掉 abort 异常并保留连接引用，因此"没抛异常"不等于"已释放"。
                // isConnected() 在这里的含义是"仍持有连接引用"，即未能确认释放。
                if (client.isConnected()) {
                    String detail = "连接未确认释放（abort 失败，连接引用仍被保留）";
                    failures.add("RconClient: " + detail);
                    logger.error("关闭资源失败：RconClient - {}", detail);
                }
            } catch (RuntimeException | Error e) {
                recordShutdownFailure(failures, "RconClient", e);
            }
        }

        // 翻译服务由平台持有，这里只负责按生命周期停用。disable() 幂等，
        // 且 TranslationService 构造不读磁盘，因此"从未加载过"时调用也无副作用。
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
     * 返回关闭过程中观察到的明确失败或未能确认的停止结果
     *
     * <p>空列表只代表<b>没有观察到明确的资源停止失败</b>，不代表所有资源都已释放：
     * 各资源的确认程度本就不同（见 {@link #shutdownResources()}），
     * 其中 WebSocket Client 是异步关闭，不会等待对端关闭握手完成。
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

    /**
     * 按当前配置初始化 RCON 客户端
     *
     * <p>建连是网络 IO，必须在 {@code rconLifecycleLock} 之外进行；锁只用于发布引用。
     * 连接失败不抛异常——客户端保持未连接状态，后续 RCON 请求得到明确的不可用结果，
     * 其它功能（含 WebSocket）照常启动。
     */
    private void initRconClient() {
        if (!switchRconClient(config.snapshot())) {
            logger.info("Rcon 未启用，跳过 Rcon 客户端初始化");
        }
    }

    /**
     * 按当前配置替换 RCON 客户端
     *
     * <p>顺序（锁内只做引用操作，锁外做网络操作）：
     * <ol>
     *     <li>锁内<b>摘除</b>旧引用并递增代次——此后 {@code sendRconCommand()} 一律得到
     *         {@code DISCONNECTED}，绝不会再使用旧客户端；</li>
     *     <li>锁外停止旧客户端（不等待在途命令）；</li>
     *     <li>锁外建立新连接；</li>
     *     <li>锁内按代次发布——只有本次切换仍然有效时才发布。</li>
     * </ol>
     *
     * <p>连接失败（IO / 认证）只让新客户端保持未连接状态，<b>不回退</b>到旧客户端；
     * 非受检异常原样抛给调用方，此时旧客户端已停止、新客户端未发布，RCON 保持不可用。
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
            // 一次性发布"新配置 + 无客户端"：切换期间命令一律得到 DISCONNECTED，
            // 绝不会出现"新配置 + 旧客户端"的组合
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
     * 替换运行时配置状态（供测试与工具注入；正常流程由 {@code loadConfig()} 完成）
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
