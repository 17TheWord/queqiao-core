package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.api.DefaultApis.Operation;
import io.github.theword.queqiao.core.config.schema.ConfigKey;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.extension.QueQiaoExtension;
import io.github.theword.queqiao.core.extension.QueQiaoExtensionDiscovery;
import io.github.theword.queqiao.core.lifecycle.RuntimeService;
import io.github.theword.queqiao.core.platform.PlatformMetadata;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 单线程、一次性装配。初始只有配置和空路由。选择路由不会自动打开网络监听。
 * 宿主保留此对象，只把所需函数和业务依赖交给附属。
 */
public final class RuntimeBuilder {
    final PlatformMetadata platform;
    final EnumSet<Operation> defaults = EnumSet.noneOf(Operation.class);
    final List<Api<?, ?>> apis = new ArrayList<>();
    final List<QueQiaoExtension> extensions = new ArrayList<>();
    final List<RuntimeService> services = new ArrayList<>();
    final List<Consumer<ConfigRegistry>> declarations = new ArrayList<>();
    final Access access = new Access();
    boolean websocket, status, rcon, dynamic, translation;
    private boolean built;
    Logger logger;

    /** 构建前选择日志出口。未指定时采用 JDK 日志。 */
    public RuntimeBuilder logger(Logger logger) {
        checkOpen();
        this.logger = Objects.requireNonNull(logger, "logger");
        return this;
    }

    RuntimeBuilder(PlatformMetadata platform) {
        this.platform = Objects.requireNonNull(platform, "platform");
    }

    private void checkOpen() {
        if (built) throw new IllegalStateException("Runtime assembly already closed");
    }

    /** 选择全部内置路由及其依赖。翻译和 WS 仍由宿主选择。 */
    public RuntimeBuilder defaultsAll() {
        return defaultsOnly(Operation.values());
    }

    /** 替换内置路由集合，显式启用的独立服务不受影响。 */
    public RuntimeBuilder defaultsOnly(Operation... operations) {
        checkOpen();
        EnumSet<Operation> selected = EnumSet.noneOf(Operation.class);
        Collections.addAll(selected, operations);
        defaults.clear();
        defaults.addAll(selected);
        return this;
    }

    public RuntimeBuilder defaultsNone() {
        return defaultsOnly();
    }

    public RuntimeBuilder websocket() {
        checkOpen();
        websocket = true;
        return this;
    }

    public RuntimeBuilder status() {
        checkOpen();
        status = true;
        return this;
    }

    public RuntimeBuilder rcon() {
        checkOpen();
        rcon = true;
        return this;
    }

    public RuntimeBuilder dynamicCommands() {
        checkOpen();
        dynamic = true;
        return this;
    }

    public RuntimeBuilder translation() {
        checkOpen();
        translation = true;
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
        discovery.discover().forEach(this::extension);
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
        return new QueQiaoRuntime(this, null);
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
