package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.config.schema.ConfigKey;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.extension.QueQiaoExtension;
import io.github.theword.queqiao.core.extension.QueQiaoExtensionDiscovery;
import io.github.theword.queqiao.core.lifecycle.RuntimeService;
import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.platform.PlatformMetadata;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 单线程、一次性装配。初始只有配置和空路由。选择路由不会自动打开网络监听。
 * 宿主保留此对象，只把所需函数和业务依赖交给附属。
 */
public final class RuntimeBuilder {
    final PlatformMetadata platform;
    final RuntimeConfig config = new RuntimeConfig();
    Function<ConfigSnapshot, Collection<RuntimeCapabilities.Entry>> capabilities;
    Consumer<List<Api<?, ?>>> configureApis;
    final List<Api<?, ?>> apis = new ArrayList<>();
    final List<QueQiaoExtension> extensions = new ArrayList<>();
    final List<RuntimeService> services = new ArrayList<>();
    final List<Consumer<ConfigRegistry>> declarations = new ArrayList<>();
    final Access access = new Access();
    int websocketIndex = -1;
    private boolean built;
    Logger logger;

    /** 构建前选择日志出口。未指定时采用 JDK 日志。 */
    public RuntimeBuilder logger(Logger logger) {
        checkOpen();
        Objects.requireNonNull(logger, "logger");
        if (this.logger != null && this.logger != logger) {
            throw new IllegalStateException("Logger already bound");
        }
        this.logger = logger;
        return this;
    }

    RuntimeBuilder(PlatformMetadata platform) {
        this.platform = Objects.requireNonNull(platform, "platform");
    }

    private void checkOpen() {
        if (built) throw new IllegalStateException("Runtime assembly already closed");
    }

    /** 注册传输协调器。首次登记的位置决定逆序清理时机。 */
    public RuntimeBuilder websocket() {
        checkOpen();
        if (websocketIndex < 0) websocketIndex = services.size();
        return this;
    }

    /** 供宿主为服务注入当前配置。只向附属提供 setting 返回的只读函数。 */
    public Supplier<Config> configuration() {
        checkOpen();
        return config::current;
    }

    /** 宿主统一提供一个声明来源，按通知时的配置快照求值。路由表由已注册的 API 决定。 */
    public RuntimeBuilder capabilities(Function<ConfigSnapshot, Collection<RuntimeCapabilities.Entry>> source) {
        checkOpen();
        if (capabilities != null) throw new IllegalStateException("Capabilities already configured");
        capabilities = Objects.requireNonNull(source, "source");
        return this;
    }

    /** 宿主可提供一次批量编辑。构建时先编辑，再由附属向同一列表追加，最后冻结路由。 */
    public RuntimeBuilder configureApis(Consumer<List<Api<?, ?>>> configure) {
        checkOpen();
        if (configureApis != null) throw new IllegalStateException("API batch already configured");
        configureApis = Objects.requireNonNull(configure, "configure");
        return this;
    }

    public RuntimeBuilder api(Api<?, ?> api) {
        checkOpen();
        apis.add(Objects.requireNonNull(api, "api"));
        return this;
    }

    public RuntimeBuilder extension(QueQiaoExtension extension) {
        checkOpen();
        extensions.add(Objects.requireNonNull(extension, "extension"));
        return this;
    }

    public RuntimeBuilder discover(QueQiaoExtensionDiscovery discovery) {
        checkOpen();
        Objects.requireNonNull(discovery, "discovery");
        Objects.requireNonNull(discovery.discover(), "discovery.discover() returned null").forEach(this::extension);
        return this;
    }

    /** 先注册依赖，再注册使用者。同一对象只登记一次。 */
    public RuntimeBuilder service(RuntimeService service) {
        checkOpen();
        Objects.requireNonNull(service, "service");
        if (services.stream().noneMatch(existing -> existing == service)) {
            services.add(service);
        }
        return this;
    }

    /** 声明一个配置项，返回在服务启动至停止期间有效的只读访问函数。 */
    public <T> Supplier<T> setting(ConfigKey<T> key) {
        checkOpen();
        Objects.requireNonNull(key, "key");
        declarations.add(registry -> registry.register(key));
        return access.reader(key);
    }

    /** 仅在 RUNNING 阶段发布。未启动、无连接或已关闭时不缓存。 */
    public Consumer<BaseEvent> events() {
        checkOpen();
        return access::publish;
    }

    public QueQiaoRuntime build() {
        checkOpen();
        built = true;
        if (capabilities == null) capabilities = snapshot -> Collections.emptyList();
        return new QueQiaoRuntime(this);
    }

    /** 函数只捕获此句柄，不捕获 Builder。关闭后切断到宿主的强引用。 */
    static final class Access {
        volatile QueQiaoRuntime owner;

        <T> Supplier<T> reader(ConfigKey<T> key) {
            return () -> {
                QueQiaoRuntime current = owner;
                if (current == null) throw new IllegalStateException("Runtime configuration unavailable");
                return current.getConfig().get(key);
            };
        }

        void publish(BaseEvent event) {
            QueQiaoRuntime current = owner;
            if (current != null && current.getState() == RuntimeState.RUNNING) {
                current.sendEvent(event);
            }
        }
    }
}
