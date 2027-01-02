package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.defaults.Defaults;
import io.github.theword.queqiao.core.command.DefaultCommands;
import com.google.gson.JsonObject;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.api.SendCommandApi;
import io.github.theword.queqiao.core.command.CommandRouter;
import io.github.theword.queqiao.core.command.CommandNode;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.codec.StringCodec;
import io.github.theword.queqiao.core.exception.config.ConfigValidationException;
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
import java.lang.reflect.Field;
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
        QueQiaoRuntime runtime = Defaults.create(registry -> registry.register(model), platform, null);
        ConfigRegistry registry = runtime.getConfigRegistry();
        Config config = runtime.getConfig();
        assertFalse(registry.isFrozen());
        write(yaml(false, 18101));
        try {
            runtime.start();
            assertTrue(registry.isFrozen());
            assertFalse(runtime.utils.isDebugEnabled());
            assertEquals("default-model", config.get(model));
            CommandRouter<String> router = DefaultCommands.createCommandRouter(runtime);
            WebsocketManager manager = runtime.getWebsocketManager();
            assertServerPort(router, 18101);

            byte[] document = write(yaml(true, 18102) + "future_option: preserved\n"
                    + "addons:\n  ai:\n    model: custom\n    extra: retained\n");
            runtime.reload();

            assertSame(registry, runtime.getConfigRegistry());
            assertSame(config, runtime.getConfig());
            assertSame(manager, runtime.getWebsocketManager());
            assertTrue(runtime.getConfig().get(ConfigKeys.ENABLE_TRANSLATION));
            assertFalse(runtime.utils.isDebugEnabled());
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
        QueQiaoRuntime runtime = Defaults.start(platform);
        try {
            Config config = runtime.getConfig();
            ConfigDocument document = runtime.getConfigDocument();
            for (String invalid : new String[]{"[not-a-mapping]", yaml(false, 99999)}) {
                byte[] bytes = write(invalid);
                assertThrows(ConfigValidationException.class, runtime::reload);
                assertSame(config, runtime.getConfig());
                assertSame(document, runtime.getConfigDocument());
                assertTrue(runtime.getConfig().get(ConfigKeys.ENABLE_TRANSLATION));
                assertFalse(runtime.utils.isDebugEnabled());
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
        QueQiaoRuntime runtime = Defaults.create(null, platform, apis::addAll);
        try {
            runtime.start();
            Config original = runtime.getConfig();
            ConfigDocument document = runtime.getConfigDocument();
            CommandRouter<String> router = DefaultCommands.createCommandRouter(runtime);
            assertThrows(IllegalArgumentException.class, () -> runtime.setConfig(null));
            assertSame(original, runtime.getConfig());

            Config replacement = new Config(runtime.getConfigRegistry());
            replacement.set(ConfigKeys.ENABLE_TRANSLATION, true);
            replacement.set(ConfigKeys.WebSocket.ENABLE, false);
            replacement.set(ConfigKeys.WebSocket.PORT, 18102);
            replacement.set(ConfigKeys.Command.ENABLE, true);
            runtime.setConfig(replacement);

            assertSame(replacement, runtime.getConfig());
            assertSame(document, runtime.getConfigDocument());
            assertFalse(runtime.utils.isDebugEnabled());
            assertServerPort(router, 18101);
            assertServerPort(DefaultCommands.createCommandRouter(runtime), 18102);

            // 默认 send_command 在装配后仍应按请求查找当前配置。
            JsonObject payload = new JsonObject();
            payload.addProperty("command", "list");
            apis.stream().filter(SendCommandApi.class::isInstance).findFirst().get().execute(payload);
            assertEquals(Collections.singletonList("list"), platform.getExecutedCommands());
        } finally {
            runtime.shutdown();
        }
    }

    @Test
    void reloadAfterReplacementRebindsManagerButNotOriginalReaders() throws Exception {
        write(yaml(false, 18101));
        QueQiaoRuntime runtime = Defaults.start(platform);
        try {
            Config original = runtime.getConfig();
            WebsocketManager manager = runtime.getWebsocketManager();
            CommandRouter<String> oldRouter = DefaultCommands.createCommandRouter(runtime);
            CommandNode<String> deferred = DefaultCommands.createDeferredCommandTree(runtime.getLogger(), () -> runtime);
            Config replacement = new Config(runtime.getConfigRegistry());
            runtime.setConfig(replacement);
            CommandRouter<String> newRouter = DefaultCommands.createCommandRouter(runtime);
            assertSame(original, managerConfig(manager));

            write(yaml(true, 18103));
            runtime.reload();
            assertSame(manager, runtime.getWebsocketManager());
            assertSame(replacement, runtime.getConfig());
            assertSame(replacement, managerConfig(manager));
            assertTrue(replacement.get(ConfigKeys.ENABLE_TRANSLATION));
            assertFalse(runtime.utils.isDebugEnabled());
            assertServerPort(oldRouter, 18101);
            assertServerPort(newRouter, 18103);
            FakeCommandExecutionContext<String> context = new FakeCommandExecutionContext<>("console");
            child(child(deferred, "server"), "info").execute(context, Collections.emptyList());
            assertTrue(context.hasReplyContaining(":18103"));
        } finally {
            runtime.shutdown();
        }
    }

    @Test
    void replacementBeforeStartIsLoadedInPlaceButUtilsKeepsConstructionConfig() throws Exception {
        write(yaml(true, 18104));
        QueQiaoRuntime runtime = Defaults.create(platform);
        Config replacement = new Config(runtime.getConfigRegistry());
        runtime.setConfig(replacement);
        try {
            runtime.start();
            assertSame(replacement, managerConfig(runtime.getWebsocketManager()));
            assertTrue(replacement.get(ConfigKeys.ENABLE_TRANSLATION));
            assertFalse(runtime.utils.isDebugEnabled());
            assertServerPort(DefaultCommands.createCommandRouter(runtime), 18104);
        } finally {
            runtime.shutdown();
        }
    }

    @Test
    void suspendFailureStillRestartsAndKeepsPrimaryException() throws Exception {
        write(yaml(false, 18101));
        QueQiaoRuntime runtime = Defaults.start(platform);
        try {
            FailingManager manager = installManager(runtime);
            ConfigDocument original = runtime.getConfigDocument();
            write(yaml(true, 18102));
            manager.failSuspend = true;
            manager.failRestart = true;
            IllegalStateException error = assertThrows(IllegalStateException.class, runtime::reload);
            assertSame(manager.suspendFailure, error);
            assertArrayEquals(new Throwable[]{manager.restartFailure}, error.getSuppressed());
            assertEquals(1, manager.restarts);
            assertSame(runtime.getConfig(), manager.received);
            assertSame(original, runtime.getConfigDocument());
            assertFalse(runtime.utils.isDebugEnabled());
            assertEquals(RuntimeState.RUNNING, runtime.getState());

            manager.failSuspend = false;
            manager.failRestart = false;
            runtime.reload();
            assertEquals(2, manager.restarts);
            assertTrue(runtime.getConfig().get(ConfigKeys.ENABLE_TRANSLATION));
            assertFalse(runtime.utils.isDebugEnabled());
        } finally {
            runtime.shutdown();
        }
    }

    @Test
    void restartFailureAfterCommitDoesNotRollBackLoadedValues() throws Exception {
        write(yaml(false, 18101));
        QueQiaoRuntime runtime = Defaults.start(platform);
        try {
            FailingManager manager = installManager(runtime);
            manager.failRestart = true;
            write(yaml(true, 18102));
            assertSame(manager.restartFailure, assertThrows(IllegalStateException.class, runtime::reload));
            assertEquals(1, manager.restarts);
            assertSame(runtime.getConfig(), manager.received);
            assertTrue(runtime.getConfig().get(ConfigKeys.ENABLE_TRANSLATION));
            assertFalse(runtime.utils.isDebugEnabled());
            assertEquals(Boolean.TRUE, runtime.getConfigDocument().get("debug"));
            assertEquals(RuntimeState.RUNNING, runtime.getState());
        } finally {
            runtime.shutdown();
        }
    }

    private static CommandNode<String> child(CommandNode<String> parent, String name) {
        return parent.getChildren().stream().filter(node -> name.equals(node.getName())).findFirst().get();
    }

    private static Config managerConfig(WebsocketManager manager) throws Exception {
        Field field = WebsocketManager.class.getDeclaredField("config");
        field.setAccessible(true);
        return (Config) field.get(manager);
    }

    private static FailingManager installManager(QueQiaoRuntime runtime) throws Exception {
        runtime.getWebsocketManager().stop(1000, "handover");
        Field field = QueQiaoRuntime.class.getDeclaredField("websocketManager");
        field.setAccessible(true);
        FailingManager manager = new FailingManager(runtime);
        field.set(runtime, manager);
        return manager;
    }

    private static final class FailingManager extends WebsocketManager {
        final IllegalStateException suspendFailure = new IllegalStateException("suspend");
        final IllegalStateException restartFailure = new IllegalStateException("restart");
        boolean failSuspend;
        boolean failRestart;
        int restarts;
        Config received;

        FailingManager(QueQiaoRuntime runtime) {
            super(runtime.getLogger(), runtime.getGson(),
                    PlatformStubs.newDispatcher(runtime.getLogger(), runtime.getGson()),
                    runtime.getConfig(), runtime.utils);
        }

        @Override
        public List<String> suspend() {
            List<String> messages = super.suspend();
            if (failSuspend) {
                throw suspendFailure;
            }
            return messages;
        }

        @Override
        public List<String> restart(Config config) {
            restarts++;
            received = config;
            if (failRestart) {
                throw restartFailure;
            }
            return super.restart(config);
        }
    }

    private byte[] write(String yaml) throws IOException {
        byte[] bytes = yaml.getBytes(StandardCharsets.UTF_8);
        Files.write(ConfigStore.resolveConfigPath(directory), bytes);
        return bytes;
    }

    private static String yaml(boolean translation, int port) {
        return "debug: true\nenable_translation: " + translation + "\n"
                + "websocket_server:\n  enable: false\n  port: " + port + "\n"
                + "websocket_client:\n  enable: false\n";
    }

    private static void assertServerPort(CommandRouter<String> router, int port) {
        FakeCommandExecutionContext<String> context = new FakeCommandExecutionContext<>("console");
        router.execute(context, new String[]{"server", "info"});
        assertTrue(context.hasReplyContaining(":" + port), context.getReplies().toString());
    }
}
