package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.defaults.Defaults;
import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.api.DefaultApis.Operation;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandDefinition;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.io.ConfigStore;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.lifecycle.RuntimeService;
import io.github.theword.queqiao.core.payload.EmptyPayload;
import io.github.theword.queqiao.core.support.FakeRconServer;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.support.RuntimeConfigFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class RuntimeAssemblyTest {
    @TempDir Path directory;
    private int syncs;
    private final PlatformStubs.RecordingPlatformContext platform = new PlatformStubs.RecordingPlatformContext() {
        @Override public Path getDataDirectory() { return directory; }

        @Override public PlatformResult<Void> syncDynamicCommands(List<DynamicCommandDefinition> definitions) {
            syncs++;
            return super.syncDynamicCommands(definitions);
        }
    };
    private final Defaults selection = new Defaults();
    private final List<String> calls = new ArrayList<>();

    private void configure(int port) throws Exception {
        String yaml = RuntimeConfigFixture.yaml(false, 25570, true, "127.0.0.1", port, "test-rcon-password");
        Files.write(ConfigStore.resolveConfigPath(directory), yaml.getBytes(StandardCharsets.UTF_8));
        Files.write(directory.resolve("custom-commands.json"),
                "[{\"name\":\"restored\",\"lifecycle\":\"persistent\"}]".getBytes(StandardCharsets.UTF_8));
        platform.setDynamicCommandsSupported(true);
    }

    @Test
    void blankIgnoresEvenEnabledConfigAndPersistentCommands() throws Exception {
        try (ServerSocket trap = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            trap.setSoTimeout(100);
            configure(trap.getLocalPort());
            QueQiaoRuntime runtime = selection.defaultsAll().defaultsNone().assemble(platform).build();
            try {
                runtime.start();
                runtime.reload();
                assertTrue(runtime.getConfig().get(ConfigKeys.Rcon.ENABLE));
                assertTrue(runtime.capabilities().routes.isEmpty());
                assertFalse(runtime.capabilities().websocketEnabled);
                assertNull(selection.getDynamicCommandService());
                assertNull(selection.getServerStatusCollector());
                assertNull(runtime.getWebsocketManager());
                assertTrue(platform.getSyncedDynamicCommands().isEmpty());
                assertEquals(RconException.Kind.DISABLED,
                        assertThrows(RconException.class, () -> selection.sendRconCommand("list")).getKind());
                assertThrows(SocketTimeoutException.class, trap::accept);
            } finally {
                runtime.shutdown();
            }
        }
    }

    @Test
    void servicesWithoutRoutesAreUsableAndReleased() throws Exception {
        try (FakeRconServer peer = new FakeRconServer("done", false, false)) {
            configure(peer.getPort());
            QueQiaoRuntime runtime = selection.dynamicCommands().rcon().assemble(platform).build();
            try {
                runtime.start();
                assertEquals("done", selection.sendRconCommand("list"));
                assertEquals(1, platform.getSyncedDynamicCommands().size());
                assertTrue(runtime.capabilities().routes.isEmpty());
                assertFalse(runtime.capabilities().websocketEnabled);
            } finally {
                runtime.shutdown();
            }
            assertTrue(peer.awaitClosedConnections(1));
            assertTrue(platform.getSyncedDynamicCommands().isEmpty());
        }
    }

    @Test
    void explicitAllPreservesLegacyRoutesAndLegacyFilteringKeepsServices() {
        QueQiaoRuntime legacy = Defaults.create(platform);
        QueQiaoRuntime all = selection.defaultsAll().websocket().translation().assemble(platform).build();
        assertEquals(13, all.capabilities().routes.values().stream().map(e -> e.primaryName).distinct().count());
        assertEquals(legacy.capabilities().routes.keySet(), all.capabilities().routes.keySet());
        assertEquals(Arrays.asList("broadcast", "send_msg", "send_title", "send_actionbar", "send_private_msg",
                "get_player", "get_player_list", "get_world_list", "get_world", "send_command",
                "send_rcon_command", "get_status", "register_command", "unregister_command"),
                new ArrayList<>(all.capabilities().routes.keySet()));
        Defaults full = new Defaults().defaultsAll().websocket().translation();
        QueQiaoRuntime filtered = full.assemble(platform, Logger.jdk("test"), List::clear).build();
        assertTrue(filtered.capabilities().routes.isEmpty());
        assertNotNull(full.getDynamicCommandService());
        assertNotNull(full.getServerStatusCollector());
    }

    @Test void noServicesOrApis() throws Exception { checkSelection(false, false); }
    @Test void explicitServicesOnly() throws Exception { checkSelection(true, false); }
    @Test void selectedApisSupplyServices() throws Exception { checkSelection(false, true); }
    @Test void explicitAndImpliedServicesAreShared() throws Exception { checkSelection(true, true); }

    private void checkSelection(boolean explicit, boolean exposed) throws Exception {
        try (FakeRconServer peer = new FakeRconServer("done", false, false)) {
            configure(peer.getPort());
            if (explicit) selection.rcon().status().dynamicCommands();
            if (exposed) selection.defaultsAll().defaultsOnly(Operation.DYNAMIC_COMMANDS, Operation.GET_STATUS,
                    Operation.SEND_RCON_COMMAND, Operation.SEND_RCON_COMMAND);
            RuntimeBuilder plan = selection.assemble(platform);
            assertThrows(IllegalStateException.class, () -> selection.assemble(platform));
            assertThrows(IllegalStateException.class, () -> plan.capabilities(c -> Collections.emptyList()));
            QueQiaoRuntime runtime = plan.build();
            boolean enabled = explicit || exposed;
            assertEquals(enabled, selection.getDynamicCommandService() != null);
            assertEquals(enabled, selection.getServerStatusCollector() != null);
            assertEquals(0, syncs);
            assertEquals(0, peer.getConnectionCount());
            try {
                runtime.start();
                assertEquals(exposed ? Arrays.asList("send_rcon_command", "get_status", "register_command",
                        "unregister_command") : Collections.emptyList(), new ArrayList<>(runtime.capabilities().routes.keySet()));
                assertEquals(enabled ? 1 : 0, syncs);
                assertEquals(enabled ? 1 : 0, peer.getConnectionCount());
                if (enabled) {
                    assertEquals("done", selection.sendRconCommand("list"));
                    assertFalse(QueQiaoRuntimeIsolationTest.readRefreshExecutor(selection.getServerStatusCollector()).isShutdown());
                }
            } finally {
                runtime.shutdown();
            }
            assertTrue(runtime.getShutdownFailures().isEmpty());
            if (enabled) assertTrue(peer.awaitClosedConnections(1));
            assertTrue(platform.getSyncedDynamicCommands().isEmpty());
        }
    }

    @Test
    void rconNameDoesNotGrantDefaultCapabilities() {
        String name = "send_rcon_command";
        QueQiaoRuntime custom = selection.assemble(platform).api(named(name)).build();
        assertEquals(RuntimeCapabilities.State.UNKNOWN, custom.capabilities().routes.get(name).state);
        assertEquals(RconException.Kind.DISABLED, assertThrows(RconException.class,
                () -> selection.sendRconCommand("list")).getKind());

        QueQiaoRuntime replaced = new Defaults().defaultsOnly(Operation.SEND_RCON_COMMAND)
                .assemble(platform, Logger.jdk("test"), list -> list.set(0, named(name))).build();
        assertEquals(RuntimeCapabilities.State.UNKNOWN, replaced.capabilities().routes.get(name).state);
        assertThrows(IllegalArgumentException.class, () -> new Defaults().defaultsOnly(Operation.SEND_RCON_COMMAND)
                .assemble(platform).api(named(name)).build());
    }

    @Test
    void statusThreadTerminatesAndFailedValidationSkipsServiceReload() throws Exception {
        configure(25575);
        QueQiaoRuntime runtime = selection.status().assemble(platform).service(new Service("A")).build();
        runtime.start();
        ScheduledThreadPoolExecutor executor;
        try {
            executor = QueQiaoRuntimeIsolationTest.readRefreshExecutor(selection.getServerStatusCollector());
            assertFalse(executor.isShutdown());
            Files.write(ConfigStore.resolveConfigPath(directory), "invalid-mapping".getBytes(StandardCharsets.UTF_8));
            assertThrows(io.github.theword.queqiao.core.exception.config.ConfigValidationException.class,
                    runtime::reload);
            assertSame(executor, QueQiaoRuntimeIsolationTest.readRefreshExecutor(selection.getServerStatusCollector()));
        } finally {
            runtime.shutdown();
        }
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        assertEquals(Arrays.asList("startA", "stopA"), calls);
    }

    private Api<?, ?> named(String name) {
        return new Api<EmptyPayload, String>(EmptyPayload.class, Logger.jdk("test")) {
            @Override public String name() { return name; }
            @Override protected String doExecute(EmptyPayload ignored) { return "ok"; }
        };
    }

    @Test
    void onlyExplicitSelectionCanEnableServiceAndAliasesStillConflict() {
        QueQiaoRuntime runtime = new Defaults().assemble(platform).api(named("get_status")).build();
        assertEquals(RuntimeCapabilities.State.UNKNOWN, runtime.capabilities().routes.get("get_status").state);
        assertThrows(IllegalArgumentException.class, () -> new Defaults().defaultsOnly(Operation.BROADCAST).assemble(platform).api(named("send_msg")).build());
        QueQiaoRuntime selected = selection.defaultsOnly(Operation.GET_STATUS).assemble(platform).build();
        assertNotNull(selection.getServerStatusCollector());
        assertNull(selection.getDynamicCommandService());
        assertEquals(Collections.singleton("get_status"), selected.capabilities().routes.keySet());
    }

    private class Service implements RuntimeService {
        final String id;
        boolean failStart, failReload, failStop;
        Service(String id) { this.id = id; }
        @Override public void start() { record("start", failStart); }
        @Override public void reload() { record("reload", failReload); }
        @Override public void stop() { record("stop", failStop); }
        private void record(String operation, boolean fail) {
            calls.add(operation + id);
            if (fail) throw new IllegalStateException(operation + id);
        }
    }

    @Test
    void partialStartRollsBackOnlyEnteredStepsAndPreservesCause() throws Exception {
        try (FakeRconServer peer = new FakeRconServer("done", false, false)) {
            configure(peer.getPort());
            Service a = new Service("A"), b = new Service("B");
            a.failStop = b.failStop = b.failStart = true;
            QueQiaoRuntime runtime = selection.websocket().status().dynamicCommands().rcon().assemble(platform)
                    .service(a).service(b).service(new Service("C")).build();
            Throwable error = assertThrows(IllegalStateException.class, runtime::start);
            assertEquals("startB", error.getMessage());
            assertEquals(2, error.getSuppressed().length);
            assertEquals(2, runtime.getShutdownFailures().size());
            assertEquals(RuntimeState.FAILED, runtime.getState());
            assertNull(runtime.getWebsocketManager());
            assertTrue(peer.awaitClosedConnections(1));
            assertTrue(platform.getSyncedDynamicCommands().isEmpty());
            runtime.shutdown();
            assertEquals(Arrays.asList("startA", "startB", "stopB", "stopA"), calls);
        }
    }

    @Test
    void duplicateIdentityAndFailedReloadDoNotRestartOrSkipCleanup() throws Exception {
        configure(25575);
        Service a = new Service("A"), b = new Service("B");
        a.failReload = b.failReload = b.failStop = true;
        RuntimeBuilder plan = QueQiaoRuntime.builder(platform).service(a).service(b).service(a);
        QueQiaoRuntime runtime = plan.build();
        assertThrows(IllegalStateException.class, plan::build);
        runtime.start();
        try {
            Throwable failure = assertThrows(IllegalStateException.class, runtime::reload);
            assertEquals("reloadA", failure.getMessage());
            assertEquals("reloadB", failure.getSuppressed()[0].getMessage());
            assertEquals(RuntimeState.RUNNING, runtime.getState());
        } finally {
            runtime.shutdown();
            runtime.shutdown();
        }
        assertEquals(1, runtime.getShutdownFailures().size());
        assertEquals(Arrays.asList("startA", "startB", "reloadA", "reloadB", "stopB", "stopA"), calls);
    }
}
