package example.blocks;

import io.github.theword.queqiao.core.defaults.Defaults;
import io.github.theword.queqiao.core.logging.Logger;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.theword.queqiao.core.api.DefaultApis.Operation;
import io.github.theword.queqiao.core.lifecycle.RuntimeService;
import io.github.theword.queqiao.core.runtime.RuntimeBuilder;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.codec.BooleanCodec;
import io.github.theword.queqiao.core.config.io.ConfigStore;
import io.github.theword.queqiao.core.config.schema.ConfigKey;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.extension.QueQiaoExtensionContext;
import io.github.theword.queqiao.core.runtime.QueQiaoRuntime;
import io.github.theword.queqiao.core.runtime.RuntimeState;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.support.RuntimeConfigFixture;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** 仅在回环 WS 上运行，游戏线程和方块均为测试替身。 */
class AddonAssemblyTest {
    private static final ConfigKey<Boolean> WRITE = ConfigKey
            .builder("addons.builder.write", BooleanCodec.INSTANCE).defaultValue(false).build();
    private static final String AREA =
            "{\"world\":\"demo\",\"x\":1,\"y\":2,\"z\":3,\"dx\":2,\"dy\":1,\"dz\":1}";
    private static final String FILL = AREA.replace("}", ",\"state\":\"stone\"}");

    @TempDir Path directory;
    private final MemoryGame game = new MemoryGame();
    private final List<Peer> peers = new ArrayList<>();
    private QueQiaoRuntime runtime;

    private class Platform extends PlatformStubs.RecordingPlatformContext {
        @Override public Path getDataDirectory() { return directory; }
    }

    private BlockAddon addon(Supplier<Boolean> allowed) {
        // 仅测试：整个回环端点共用一条策略。连接 ID 不是用户身份。
        return new BlockAddon(game, (source, area, write) ->
                source.getConnectionId() != null && "demo".equals(area.world)
                        && (!write || allowed.get()),
                game, Logger.jdk("blocks"));
    }

    @Test
    void hostSelectsDefaultsAndKeepsAddonAcrossReload() throws Exception {
        Defaults selection = new Defaults().websocket().defaultsOnly(Operation.BROADCAST);
        RuntimeBuilder plan = selection.assemble(new Platform());
        Supplier<Boolean> allowed = plan.setting(WRITE);
        BlockAddon blocks = addon(allowed);
        AtomicReference<QueQiaoExtensionContext> captured = new AtomicReference<>();
        runtime = plan.extension(context -> {
            captured.set(context);
            blocks.register(context);
        }).build();
        assertThrows(IllegalStateException.class, allowed::get);
        assertThrows(IllegalStateException.class, () -> blocks.register(captured.get()));
        int port = configure(false);
        runtime.start();
        assertNull(selection.getServerStatusCollector());
        assertNull(selection.getDynamicCommandService());
        Config initial = runtime.getConfig();
        assertTrue(runtime.getConfigRegistry().isFrozen());
        Peer first = connect(port);
        Map<String, JsonObject> routes = first.notice(3);
        assertEquals("send_msg", routes.get("broadcast").getAsJsonArray("aliases").get(0).getAsString());
        assertEquals("unknown", routes.get("set_blocks").get("state").getAsString());
        first.request("get_status", "{}", 404);
        JsonObject denied = first.request("set_blocks", FILL, 403);
        assertEquals("building:REGION_DENIED", denied.get("error_code").getAsString());
        assertEquals("FAILED", denied.get("status").getAsString());
        assertEquals("air", first.readState());

        int next = configure(true);
        runtime.reload();
        assertTrue(first.closed.await(8, TimeUnit.SECONDS));
        assertSame(initial, runtime.getConfig());
        assertTrue(initial.get(WRITE));
        Peer second = connect(next);
        assertEquals(routes, second.notice(3));
        second.request("set_blocks", FILL, 200);
        assertEquals("stone", second.readState());
        runtime.shutdown();
        assertThrows(IllegalStateException.class, allowed::get);
    }

    @Test
    void independentInstanceKeepsOnlyBlockRoutes() throws Exception {
        RuntimeBuilder plan = QueQiaoRuntime.builder(new Platform()).websocket();
        runtime = plan.extension(addon(plan.setting(WRITE))).build();
        int port = configure(true);
        runtime.start();
        assertNotNull(runtime.getWebsocketManager());
        Peer peer = connect(port);
        Map<String, JsonObject> routes = peer.notice(2);
        assertEquals("unknown", routes.get("get_blocks").get("support").getAsString());
        assertTrue(routes.containsKey("set_blocks"));
        peer.request("send_command", "{}", 404);
        peer.request("get_blocks", AREA.replace("demo", "other"), 403);
        peer.request("set_blocks", FILL.replace("\"dx\":2", "\"dx\":9"), 400);
        peer.request("set_blocks", FILL.replace("stone", "unknown"), 400);
        assertEquals("air", peer.readState());
        peer.request("set_blocks", FILL, 200);
        assertEquals("stone", peer.readState());
        Peer other = connect(port);
        assertEquals(routes, other.notice(2));
        assertEquals("stone", other.readState());
    }

    @Test
    void eventOnlyHasEmptyNoticeAndStillPublishes() throws Exception {
        RuntimeBuilder plan = QueQiaoRuntime.builder(new Platform()).websocket();
        Consumer<BaseEvent> publish = plan.events();
        runtime = plan.build();
        int port = configure(false);
        runtime.start();
        assertNotNull(runtime.getWebsocketManager());
        Peer peer = connect(port);
        peer.notice(0);
        peer.request("get_status", "{}", 404);
        publish.accept(new BuildEvent());
        assertEquals("BuildEvent", peer.receive().get("event_name").getAsString());
    }

    @Test
    void simultaneousHostsHaveIndependentConnectionsCommandsAndSettings() throws Exception {
        Path rightDir = Files.createDirectory(directory.resolve("other"));
        Platform left = new Platform(), right = new Platform() {
            @Override public Path getDataDirectory() { return rightDir; }
        };
        left.setDynamicCommandsSupported(true);
        right.setDynamicCommandsSupported(true);
        Defaults leftDefaults = new Defaults().websocket().defaultsOnly(Operation.DYNAMIC_COMMANDS);
        RuntimeBuilder first = leftDefaults.assemble(left);
        Defaults rightDefaults = new Defaults().websocket().defaultsOnly(Operation.DYNAMIC_COMMANDS);
        RuntimeBuilder second = rightDefaults.assemble(right);
        Supplier<Boolean> a = first.setting(WRITE), b = second.setting(WRITE);
        CountDownLatch disconnected = new CountDownLatch(1);
        runtime = first.service(new RuntimeService() {
            @Override public void start() {}
            @Override public void onConnectionClosed(String id) { disconnected.countDown(); }
            @Override public void stop() {}
        }).build();
        QueQiaoRuntime other = second.build();
        String name = "{\"name\":\"demoaction\"}";
        try {
            int port = configure(false);
            runtime.start();
            Peer one = connect(port);
            one.notice(2);
            int rightPort = configure(rightDir, true);
            other.start();
            Peer two = connect(rightPort);
            two.notice(2);
            assertNotSame(runtime.getConfigRegistry(), other.getConfigRegistry());
            assertNotSame(leftDefaults.getDynamicCommandService(), rightDefaults.getDynamicCommandService());
            assertNotSame(runtime.getWebsocketManager(), other.getWebsocketManager());
            assertFalse(a.get());
            assertTrue(b.get());
            one.request("register_command", name, 200);
            two.request("register_command", name, 200);
            assertEquals(1, left.getSyncedDynamicCommands().size());
            one.close();
            assertTrue(disconnected.await(8, TimeUnit.SECONDS));
            assertTrue(left.getSyncedDynamicCommands().isEmpty());
            runtime.shutdown();
            assertTrue(runtime.getShutdownFailures().isEmpty());
            assertThrows(IllegalStateException.class, a::get);
            assertTrue(b.get());
            assertEquals(1, right.getSyncedDynamicCommands().size());
            two.request("unregister_command", name, 200);
            assertTrue(right.getSyncedDynamicCommands().isEmpty());
        } finally {
            other.shutdown();
            assertTrue(other.getShutdownFailures().isEmpty());
        }
    }

    private static final class BuildEvent extends BaseEvent {
        BuildEvent() { super("BuildEvent", "notice", "build"); }
    }

    private int configure(boolean write) throws IOException {
        return configure(directory, write);
    }

    private int configure(Path directory, boolean write) throws IOException {
        int port;
        try (ServerSocket free = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = free.getLocalPort();
        }
        String yaml = RuntimeConfigFixture.yaml(true, port, false, "127.0.0.1", 25575, "unused")
                .replace("access_token: \"\"", "access_token: \"test-only\"")
                + "addons:\n  builder:\n    write: " + write + "\n";
        Files.write(ConfigStore.resolveConfigPath(directory), yaml.getBytes(StandardCharsets.UTF_8));
        return port;
    }

    private Peer connect(int port) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (true) {
            try (Socket ignored = new Socket("127.0.0.1", port)) {
                break;
            } catch (IOException e) {
                if (System.nanoTime() >= deadline) throw e;
                Thread.sleep(20);
            }
        }
        Peer peer = new Peer(port);
        peers.add(peer);
        assertTrue(peer.connectBlocking(8, TimeUnit.SECONDS));
        return peer;
    }

    @AfterEach
    void stop() throws InterruptedException {
        try {
            peers.forEach(Peer::close);
            if (runtime != null && runtime.getState() == RuntimeState.RUNNING) {
                runtime.shutdown();
                assertEquals(RuntimeState.STOPPED, runtime.getState());
                assertTrue(runtime.getShutdownFailures().isEmpty());
            }
        } finally {
            game.executor.shutdownNow();
            assertTrue(game.executor.awaitTermination(8, TimeUnit.SECONDS));
        }
    }

    private static final class Peer extends WebSocketClient {
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final CountDownLatch closed = new CountDownLatch(1);

        Peer(int port) {
            super(URI.create("ws://127.0.0.1:" + port + "/"));
            addHeader("x-self-name", "TestServer");
            addHeader("x-client-origin", "addon-test");
            addHeader("Authorization", "Bearer test-only");
        }

        @Override public void onOpen(ServerHandshake handshake) {}
        @Override public void onMessage(String text) { messages.add(text); }
        @Override public void onClose(int code, String reason, boolean remote) { closed.countDown(); }
        @Override public void onError(Exception error) { messages.add(error.toString()); }

        JsonObject receive() throws InterruptedException {
            String text = messages.poll(8, TimeUnit.SECONDS);
            assertNotNull(text, "WS response timeout");
            return new JsonParser().parse(text).getAsJsonObject();
        }

        Map<String, JsonObject> notice(int size) throws InterruptedException {
            JsonObject notice = receive();
            assertEquals("server_capabilities", notice.get("sub_type").getAsString());
            Map<String, JsonObject> routes = new HashMap<>();
            for (JsonElement api : notice.getAsJsonArray("apis")) {
                JsonObject info = api.getAsJsonObject();
                assertNull(routes.put(info.get("name").getAsString(), info));
            }
            assertEquals(size, routes.size());
            return routes;
        }

        JsonObject request(String api, String area, int code) throws InterruptedException {
            send("{\"api\":\"" + api + "\",\"data\":" + area + ",\"echo\":\"check\"}");
            JsonObject reply = receive();
            assertEquals("check", reply.get("echo").getAsString());
            assertEquals(code, reply.get("code").getAsInt(), reply::toString);
            return reply;
        }

        String readState() throws InterruptedException {
            JsonElement data = request("get_blocks", AREA, 200).get("data");
            assertEquals(2, data.getAsJsonArray().size());
            JsonObject last = data.getAsJsonArray().get(1).getAsJsonObject();
            assertEquals(2, last.get("x").getAsInt());
            return last.get("state").getAsString();
        }
    }

    private static final class MemoryGame implements BlockAddon.GameThread, BlockAddon.WorldAccess {
        private final ExecutorService executor = Executors.newSingleThreadExecutor();
        private final Map<String, String> states = new HashMap<>();
        private Thread owner;

        @Override public <T> T call(Callable<T> task) throws ProtocolException {
            Future<T> future = executor.submit(() -> {
                owner = Thread.currentThread();
                return task.call();
            });
            try {
                return future.get(5, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof ProtocolException) throw (ProtocolException) e.getCause();
                throw new AssertionError(e.getCause());
            } catch (InterruptedException | TimeoutException e) {
                future.cancel(false);
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }

        @Override public List<BlockAddon.Block> read(BlockAddon.Area area) {
            return fill(area, null);
        }

        @Override public List<BlockAddon.Block> fill(BlockAddon.Area a, String state) {
            assertSame(owner, Thread.currentThread());
            List<BlockAddon.Block> result = new ArrayList<>();
            for (int x = a.x; x < a.x + a.dx; x++) {
                for (int y = a.y; y < a.y + a.dy; y++) {
                    for (int z = a.z; z < a.z + a.dz; z++) {
                        String key = a.world + ":" + x + ":" + y + ":" + z;
                        if (state != null) states.put(key, state);
                        result.add(new BlockAddon.Block(x, y, z, states.getOrDefault(key, "air")));
                    }
                }
            }
            return result;
        }
    }
}
