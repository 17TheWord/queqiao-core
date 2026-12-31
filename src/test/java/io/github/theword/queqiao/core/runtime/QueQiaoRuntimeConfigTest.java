package io.github.theword.queqiao.core.runtime;

import com.google.gson.JsonObject;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.api.SendCommandApi;
import io.github.theword.queqiao.core.command.CommandRouter;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.codec.StringCodec;
import io.github.theword.queqiao.core.config.exception.ConfigValidationException;
import io.github.theword.queqiao.core.config.io.ConfigDocument;
import io.github.theword.queqiao.core.config.io.ConfigStore;
import io.github.theword.queqiao.core.config.schema.ConfigKey;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.support.FakeCommandExecutionContext;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.utils.WebsocketManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueQiaoRuntimeConfigTest {

    @TempDir
    Path directory;

    private final PlatformStubs.RecordingPlatformContext platform = new PlatformStubs.RecordingPlatformContext() {
        @Override
        public Path getDataDirectory() {
            return directory;
        }
    };

    @Test
    void reloadUpdatesExistingReadersAndKeepsUnknownFieldsOnDisk() throws Exception {
        ConfigKey<String> model = ConfigKey.builder("addons.ai.model", StringCodec.INSTANCE)
                .defaultValue("default-model").build();
        QueQiaoRuntime runtime = QueQiaoRuntime.create(registry -> registry.register(model), platform, null);
        ConfigRegistry registry = runtime.getConfigRegistry();
        Config config = runtime.getConfig();
        assertFalse(registry.isFrozen());
        write(yaml(false, 18101));
        try {
            runtime.start();
            assertTrue(registry.isFrozen());
            assertFalse(runtime.utils.isDebugEnabled());
            assertEquals("default-model", config.get(model));
            CommandRouter<String> router = runtime.createCommandRouter();
            WebsocketManager manager = runtime.getWebsocketManager();
            assertServerPort(router, 18101);

            byte[] document = write(yaml(true, 18102) + "future_option: preserved\n"
                    + "addons:\n  ai:\n    model: custom\n    extra: retained\n");
            runtime.reload();

            assertSame(registry, runtime.getConfigRegistry());
            assertSame(config, runtime.getConfig());
            assertSame(manager, runtime.getWebsocketManager());
            assertTrue(runtime.utils.isDebugEnabled());
            assertServerPort(router, 18102);
            assertEquals("custom", config.get(model));
            assertEquals("preserved", runtime.getConfigDocument().get("future_option"));
            assertEquals("retained", runtime.getConfigDocument().get("addons.ai.extra"));
            assertArrayEquals(document, Files.readAllBytes(ConfigStore.resolveConfigPath(directory)));
        } finally {
            runtime.shutdown();
        }
    }

    @Test
    void rejectedReloadPreservesValuesDocumentAndInvalidFile() throws Exception {
        write(yaml(true, 18101));
        QueQiaoRuntime runtime = QueQiaoRuntime.start(platform);
        try {
            Config config = runtime.getConfig();
            ConfigDocument document = runtime.getConfigDocument();
            for (String invalid : new String[]{"[not-a-mapping]", yaml(false, 99999)}) {
                byte[] bytes = write(invalid);
                assertThrows(ConfigValidationException.class, runtime::reload);
                assertSame(config, runtime.getConfig());
                assertSame(document, runtime.getConfigDocument());
                assertTrue(runtime.utils.isDebugEnabled());
                assertEquals(Integer.valueOf(18101), config.get(ConfigKeys.WebSocket.PORT));
                assertArrayEquals(bytes, Files.readAllBytes(ConfigStore.resolveConfigPath(directory)));
                assertEquals(RuntimeState.RUNNING, runtime.getState());
            }
        } finally {
            runtime.shutdown();
        }
    }

    @Test
    void setConfigReplacesReferenceWithoutRewiringExistingReaders() throws Exception {
        write(yaml(false, 18101));
        List<Api<?, ?>> apis = new ArrayList<>();
        QueQiaoRuntime runtime = QueQiaoRuntime.create(null, platform, apis::addAll);
        try {
            runtime.start();
            Config original = runtime.getConfig();
            ConfigDocument document = runtime.getConfigDocument();
            CommandRouter<String> router = runtime.createCommandRouter();
            assertThrows(IllegalArgumentException.class, () -> runtime.setConfig(null));
            assertSame(original, runtime.getConfig());

            Config replacement = new Config(runtime.getConfigRegistry());
            replacement.set(ConfigKeys.DEBUG, true);
            replacement.set(ConfigKeys.WebSocket.ENABLE, false);
            replacement.set(ConfigKeys.WebSocket.PORT, 18102);
            replacement.set(ConfigKeys.Command.ENABLE, true);
            runtime.setConfig(replacement);

            assertSame(replacement, runtime.getConfig());
            assertSame(document, runtime.getConfigDocument());
            assertFalse(runtime.utils.isDebugEnabled());
            assertServerPort(router, 18101);
            assertServerPort(runtime.createCommandRouter(), 18102);

            // 默认 send_command 在装配后仍应按请求查找当前配置。
            JsonObject payload = new JsonObject();
            payload.addProperty("command", "list");
            apis.stream().filter(SendCommandApi.class::isInstance).findFirst().get().execute(payload);
            assertEquals(Collections.singletonList("list"), platform.getExecutedCommands());
        } finally {
            runtime.shutdown();
        }
    }

    private byte[] write(String yaml) throws IOException {
        byte[] bytes = yaml.getBytes(StandardCharsets.UTF_8);
        Files.write(ConfigStore.resolveConfigPath(directory), bytes);
        return bytes;
    }

    private static String yaml(boolean debug, int port) {
        return "debug: " + debug + "\nenable_translation: false\n"
                + "websocket_server:\n  enable: false\n  port: " + port + "\n"
                + "websocket_client:\n  enable: false\n";
    }

    private static void assertServerPort(CommandRouter<String> router, int port) {
        FakeCommandExecutionContext<String> context = new FakeCommandExecutionContext<>("console");
        router.execute(context, new String[]{"server", "info"});
        assertTrue(context.hasReplyContaining(":" + port), context.getReplies().toString());
    }
}
