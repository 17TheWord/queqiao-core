package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.lifecycle.RuntimeService;
import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.payload.EmptyPayload;
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider.Support;
import io.github.theword.queqiao.core.platform.PlatformMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class StandaloneRuntimeTest {
    @TempDir Path directory;

    private final PlatformMetadata platform = new PlatformMetadata() {
        public String getServerType() { return "tool"; }
        public String getServerVersion() { return "test"; }
        public Path getDataDirectory() { return directory; }
    };

    @Test
    void standaloneClasspathAndServiceOrder() {
        ClassLoader loader = getClass().getClassLoader();
        String root = "io/github/theword/queqiao/core/";
        for (String path : Arrays.asList("api/DefaultApis", "defaults/Defaults", "command/RootCommand",
                "rcon/RconClient", "protocol/handler/status/ServerStatusCollector")) {
            assertNull(loader.getResource(root + path + ".class"), path);
        }
        List<String> calls = new ArrayList<>();
        class Service implements RuntimeService {
            private final String name;
            Service(String name) { this.name = name; }
            public void start() { calls.add("start" + name); }
            public void reload() { calls.add("reload" + name); }
            public void stop() { calls.add("stop" + name); }
        }
        Service shared = new Service("A");
        RuntimeBuilder plan = QueQiaoRuntime.builder(platform).service(shared).service(new Service("B")).service(shared);
        Consumer<BaseEvent> publish = plan.events();
        QueQiaoRuntime runtime = plan.build();
        try {
            runtime.start();
            assertTrue(runtime.capabilities().routes.isEmpty());
            publish.accept(new BaseEvent("ToolNotice", "notice", "ready"));
            runtime.reload();
        } finally {
            runtime.shutdown();
            runtime.shutdown();
        }
        assertEquals(Arrays.asList("startA", "startB", "reloadA", "reloadB", "stopB", "stopA"), calls);
        assertTrue(runtime.getShutdownFailures().isEmpty());
    }

    @Test
    void onlyRegisteredRoutesAreAnnounced() {
        Logger logger = Logger.jdk("tool");
        RuntimeBuilder plan = QueQiaoRuntime.builder(platform).logger(logger);
        assertThrows(IllegalStateException.class, () -> plan.logger(Logger.jdk("other")));
        QueQiaoRuntime runtime = plan.api(new Api<EmptyPayload, String>(EmptyPayload.class, logger) {
            public String name() { return "get_status"; }
            protected String doExecute(EmptyPayload payload) { return "pong"; }
        }).capabilities(config -> Collections.singletonList(new RuntimeCapabilities.Entry(
                "unregistered", Support.SUPPORTED, RuntimeCapabilities.State.SUPPORTED))).build();
        RuntimeCapabilities snapshot = runtime.capabilities();
        assertEquals(Collections.singleton("get_status"), snapshot.routes.keySet());
        assertEquals(RuntimeCapabilities.State.UNKNOWN, snapshot.routes.get("get_status").state);
    }
}
