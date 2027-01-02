package io.github.theword.queqiao.core.defaults;

import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.api.DefaultApis;
import io.github.theword.queqiao.core.api.DefaultApis.Operation;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandService;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandStore;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.constant.BaseConstant;
import io.github.theword.queqiao.core.event.model.ServerPerformance;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.extension.QueQiaoExtension;
import io.github.theword.queqiao.core.extension.QueQiaoExtensionDiscovery;
import io.github.theword.queqiao.core.lifecycle.RuntimeService;
import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.DynamicCommandSync;
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider;
import io.github.theword.queqiao.core.platform.PlatformMetadata;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.ServerMetrics;
import io.github.theword.queqiao.core.protocol.handler.status.ServerStatusCollector;
import io.github.theword.queqiao.core.rcon.RconClient;
import io.github.theword.queqiao.core.rcon.RconService;
import io.github.theword.queqiao.core.runtime.QueQiaoRuntime;
import io.github.theword.queqiao.core.runtime.RuntimeBuilder;
import io.github.theword.queqiao.core.translation.TranslationService;
import io.github.theword.queqiao.core.utils.GsonUtils;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 单个宿主的一次性默认装配。初始选择为空，assemble 返回通用装配器，供宿主继续登记附属和服务。
 * 需要直接使用采集器、动态命令或 RCON 时，由宿主保留该实例。
 */
public final class Defaults {
    private final EnumSet<Operation> operations = EnumSet.noneOf(Operation.class);
    private final EnumSet<Operation> explicitServices = EnumSet.noneOf(Operation.class);
    private boolean translation, websocket, assembled;
    private RconService rcon;
    private ServerStatusCollector collector;
    private DynamicCommandService commands;

    private void checkOpen() {
        if (assembled) throw new IllegalStateException("Defaults already assembled");
    }

    public Defaults defaultsAll() { return defaultsOnly(Operation.values()); }
    public Defaults defaultsNone() { return defaultsOnly(); }

    /** 替换操作集合，不影响显式服务。 */
    public Defaults defaultsOnly(Operation... selected) {
        checkOpen();
        operations.clear();
        Collections.addAll(operations, selected);
        return this;
    }

    public Defaults translation() { checkOpen(); translation = true; return this; }
    public Defaults status() { return service(Operation.GET_STATUS); }
    public Defaults rcon() { return service(Operation.SEND_RCON_COMMAND); }
    public Defaults websocket() { checkOpen(); websocket = true; return this; }
    public Defaults dynamicCommands() { return service(Operation.DYNAMIC_COMMANDS); }

    private Defaults service(Operation operation) {
        checkOpen();
        explicitServices.add(operation);
        return this;
    }

    public RuntimeBuilder assemble(PlatformMetadata platform) {
        return assemble(platform, Logger.jdk(BaseConstant.MODULE_NAME));
    }

    public RuntimeBuilder assemble(PlatformMetadata platform, Logger logger) {
        return assemble(platform, logger, null);
    }

    public RuntimeBuilder assemble(PlatformMetadata platform, Logger logger, Consumer<List<Api<?, ?>>> edit) {
        checkOpen();
        RuntimeBuilder plan = QueQiaoRuntime.builder(platform).logger(logger);
        Supplier<Config> config = plan.configuration();
        assembled = true;
        if (translation) {
            if (!(platform instanceof AbstractPlatformContext)) {
                throw new IllegalArgumentException("Translation requires AbstractPlatformContext");
            }
            plan.service(new Translation(((AbstractPlatformContext<?, ?, ?>) platform)::getTranslationService, config, logger));
        }
        // 只用 operations 决定公开路由。补选服务不增加路由，两个集合选中同一功能时只登记一次。
        EnumSet<Operation> required = operations.clone();
        required.addAll(explicitServices);
        if (required.contains(Operation.GET_STATUS)) registerStatus(plan, platform, config, logger);
        if (required.contains(Operation.SEND_RCON_COMMAND)) registerRcon(plan, config, logger);
        if (websocket) plan.websocket();
        if (required.contains(Operation.DYNAMIC_COMMANDS)) registerDynamicCommands(plan, platform, logger);

        // 生命周期顺序与协议列表顺序不同，由唯一的纯工厂按原顺序绑定上述服务。
        List<Api<?, ?>> originals = DefaultApis.selected(operations, platform, collector, rcon,
                config, logger, commands);
        originals.forEach(plan::api);
        Set<String> retained = new HashSet<>();
        plan.configureApis(selected -> {
            if (edit != null) edit.accept(selected);
            // 同名替换不继承旧实现的开关和平台声明。
            for (Api<?, ?> api : originals) {
                if (selected.stream().anyMatch(candidate -> candidate == api)) retained.add(api.name());
            }
        });
        PlatformCapabilityProvider provider = platform instanceof PlatformCapabilityProvider
                ? (PlatformCapabilityProvider) platform : null;
        RconService connection = rcon;
        return plan.capabilities(snapshot -> DefaultCapabilities.snapshot(retained, provider, snapshot, connection));
    }

    private void registerStatus(RuntimeBuilder plan, PlatformMetadata platform, Supplier<Config> config, Logger logger) {
        collector = new ServerStatusCollector(platform::getServerType, platform::getServerVersion,
                () -> performance(platform), logger);
        plan.service(new Status(collector, config));
    }

    private void registerRcon(RuntimeBuilder plan, Supplier<Config> config, Logger logger) {
        rcon = new RconService(() -> {
            ConfigSnapshot snapshot = config.get().snapshot();
            if (!snapshot.valueOf(ConfigKeys.Rcon.ENABLE)) return Optional.empty();
            return Optional.of(new RconClient(logger, snapshot.valueOf(ConfigKeys.Rcon.HOST),
                    snapshot.valueOf(ConfigKeys.Rcon.PORT), snapshot.valueOf(ConfigKeys.Rcon.PASSWORD)));
        });
        plan.service(rcon);
    }

    private void registerDynamicCommands(RuntimeBuilder plan, PlatformMetadata platform, Logger logger) {
        if (!(platform instanceof DynamicCommandSync)) {
            throw new IllegalArgumentException("Missing platform capability: DynamicCommandSync");
        }
        DynamicCommandStore store = new DynamicCommandStore(
                platform.getDataDirectory().resolve("custom-commands.json"), GsonUtils.getGson(), logger);
        commands = new DynamicCommandService(logger, (DynamicCommandSync) platform, store);
        plan.service(new DynamicCommands(commands));
    }

    private static ServerPerformance performance(PlatformMetadata platform) {
        if (!(platform instanceof ServerMetrics)) return null;
        PlatformResult<ServerPerformance> result = ((ServerMetrics) platform).getServerPerformance();
        return result == null || !result.isSuccess() ? null : result.getData();
    }

    public ServerStatusCollector getServerStatusCollector() { return collector; }
    public DynamicCommandService getDynamicCommandService() { return commands; }

    public String sendRconCommand(String command) throws RconException {
        if (!assembled) throw new IllegalStateException("Defaults not assembled");
        if (rcon == null) throw RconException.disabled();
        return rcon.execute(command);
    }

    private static final class Translation implements RuntimeService {
        private final Supplier<TranslationService> translation;
        private final Supplier<Config> config;
        private final Logger logger;

        Translation(Supplier<TranslationService> translation, Supplier<Config> config, Logger logger) {
            this.translation = translation;
            this.config = config;
            this.logger = logger;
        }

        @Override public void start() { reload(); }
        @Override public void reload() {
            translation.get().reload(config.get().get(ConfigKeys.ENABLE_TRANSLATION), logger);
        }
        @Override public void stop() { translation.get().disable(); }
    }

    private static final class Status implements RuntimeService {
        private final ServerStatusCollector collector;
        private final Supplier<Config> config;

        Status(ServerStatusCollector collector, Supplier<Config> config) {
            this.collector = collector;
            this.config = config;
        }

        @Override public void start() {
            collector.initPingTarget();
            collector.startRefreshScheduler(config.get().get(ConfigKeys.Status.REFRESH_INTERVAL_SECONDS));
        }
        @Override public void reload() {
            collector.initPingTarget();
            collector.updateRefreshInterval(config.get().get(ConfigKeys.Status.REFRESH_INTERVAL_SECONDS));
        }
        @Override public void stop() { collector.stopRefreshScheduler(); }
    }

    private static final class DynamicCommands implements RuntimeService {
        private final DynamicCommandService commands;

        DynamicCommands(DynamicCommandService commands) { this.commands = commands; }

        @Override public void start() { commands.start(); }
        @Override public void onConnectionClosed(String id) { commands.onConnectionClosed(id); }
        @Override public void stop() {
            PlatformResult<Void> result = commands.stop();
            if (!result.isSuccess()) throw new IllegalStateException("DynamicCommandService: " + result.getMessage());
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
        RuntimeBuilder plan = new Defaults().defaultsAll().translation().websocket()
                .assemble(platformContext, Logger.jdk(BaseConstant.MODULE_NAME), apiConfigurer);
        extensions.forEach(plan::extension);
        QueQiaoRuntime runtime = plan.build();
        if (configurer != null) {
            configurer.accept(runtime.getConfigRegistry());
        }
        return runtime;
    }

    /**
     * 兼容入口，启用全部默认 API 与服务，不安装扩展。按需装配请使用 {@link #assemble(PlatformMetadata)}。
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
}
