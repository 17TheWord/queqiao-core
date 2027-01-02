package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.defaults.Defaults;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.theword.queqiao.core.config.io.ConfigStore;
import io.github.theword.queqiao.core.event.PlayerAchievementEvent;
import io.github.theword.queqiao.core.event.PlayerCallbackEvent;
import io.github.theword.queqiao.core.event.PlayerChatEvent;
import io.github.theword.queqiao.core.event.PlayerCommandEvent;
import io.github.theword.queqiao.core.event.PlayerDeathEvent;
import io.github.theword.queqiao.core.event.PlayerJoinEvent;
import io.github.theword.queqiao.core.event.PlayerQuitEvent;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.event.model.TranslateModel;
import io.github.theword.queqiao.core.event.model.achievement.AchievementModel;
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider;
import io.github.theword.queqiao.core.platform.QueQiaoVersionProvider;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.support.RuntimeConfigFixture;
import io.github.theword.queqiao.core.utils.GsonUtils;
import io.github.theword.queqiao.core.websocket.WsClient;
import org.java_websocket.WebSocket;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.drafts.Draft;
import org.java_websocket.exceptions.InvalidDataException;
import org.java_websocket.exceptions.InvalidHandshakeException;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.handshake.ServerHandshake;
import org.java_websocket.handshake.ServerHandshakeBuilder;
import org.java_websocket.server.WebSocketServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 真实 Runtime 与本地回环对端。对端只认旧请求/响应也能跳过未知通知继续通信。 */
class CapabilityNoticeIntegrationTest {

    private static final String REQUEST = "{\"api\":\"no_such_api\",\"echo\":\"legacy\"}";
    private static final int WAIT = 8;

    @TempDir
    Path directory;

    @Test
    void forwardRejectsBadTokenAndOnlyNotifiesTheNewConnection() throws Exception {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        String yaml = config(true, port);
        write(yaml);
        Platform platform = new Platform();
        QueQiaoRuntime runtime = Defaults.create(platform);
        Probe denied = new Probe(port, "wrong");
        Probe first = new Probe(port, "fixture-key");
        Probe second = new Probe(port, "fixture-key");
        Probe restored = new Probe(port, "fixture-key");
        try {
            runtime.start();
            awaitListener(port);
            denied.connect();
            assertTrue(denied.closed.await(WAIT, TimeUnit.SECONDS));
            assertEquals(1008, denied.closeCode);
            assertTrue(denied.messages.isEmpty());
            assertEquals(0, platform.reads.get());

            assertTrue(first.connectBlocking(WAIT, TimeUnit.SECONDS));
            assertTrue(platform.entered.await(WAIT, TimeUnit.SECONDS));
            // 故意令元数据读取停在闩锁上。握手和旧路由仍可独立完成。
            first.send(REQUEST);
            assertLegacyResponse(take(first.messages));
            platform.release.countDown();
            JsonObject notice = assertNotice(take(first.messages), "disabled");
            assertPublishedEvents(runtime, first, notice);

            second.connect();
            assertNotice(take(second.messages), "disabled");
            first.send(REQUEST);
            assertLegacyResponse(take(first.messages)); // 新连接不向旧连接广播
            second.send(REQUEST);
            assertLegacyResponse(take(second.messages));
            assertEquals(2, platform.reads.get());

            write(yaml + "command:\n  enable: true\n");
            runtime.reload();
            assertTrue(first.closed.await(WAIT, TimeUnit.SECONDS));
            assertTrue(second.closed.await(WAIT, TimeUnit.SECONDS));
            awaitListener(port);
            restored.connect();
            assertNotice(take(restored.messages), "unknown");
            assertEquals(3, platform.reads.get());
        } finally {
            platform.release.countDown();
            denied.close();
            first.close();
            second.close();
            restored.close();
            runtime.shutdown();
        }
    }

    @Test
    void reverseRejectsAnUpgradeThenAnnouncesOncePerAcceptedEngine() throws Exception {
        ReversePeer peer = new ReversePeer(true);
        Platform platform = new Platform();
        platform.release.countDown();
        QueQiaoRuntime runtime = Defaults.create(platform);
        peer.start();
        try {
            assertTrue(peer.started.await(WAIT, TimeUnit.SECONDS));
            write(reverseConfig(peer));
            runtime.start();
            ClientHandshake denied = take(peer.handshakes);
            assertEquals("TestServer", denied.getFieldValue("x-self-name"));
            assertEquals("minecraft", denied.getFieldValue("x-client-origin"));
            assertEquals("Bearer fixture-key", denied.getFieldValue("Authorization"));
            ClientHandshake accepted = take(peer.handshakes);
            assertEquals("/minecraft/ws", accepted.getResourceDescriptor());
            Frame first = take(peer.frames);
            assertNotice(first.text, "disabled");
            assertEquals(1, platform.reads.get());

            WsClient client = runtime.getWebsocketManager().getWsClientList().get(0);
            String owner = client.getConnectionId();
            client.onOpen(null); // 同一物理连接的重复回调
            assertEquals(owner, client.getConnectionId());
            first.socket.send(REQUEST);
            Frame echo = take(peer.frames);
            assertSame(first.socket, echo.socket);
            assertLegacyResponse(echo.text);

            first.socket.close(1000, "reconnect");
            take(peer.handshakes);
            Frame next = take(peer.frames);
            assertNotSame(first.socket, next.socket);
            assertNotEquals(owner, client.getConnectionId());
            assertNotice(next.text, "disabled");
            assertEquals(2, platform.reads.get());
            runtime.shutdown();
            client.onOpen(null);
            assertTrue(client.isStopped());
            assertEquals(2, platform.reads.get());
        } finally {
            runtime.shutdown();
            peer.stop(1000);
        }
    }

    @Test
    void reloadRetiresAnInFlightNoticeAndResumesWithFreshState() throws Exception {
        ReversePeer peer = new ReversePeer(false);
        Platform platform = new Platform();
        QueQiaoRuntime runtime = Defaults.create(platform);
        peer.start();
        try {
            assertTrue(peer.started.await(WAIT, TimeUnit.SECONDS));
            String yaml = reverseConfig(peer);
            write(yaml);
            runtime.start();
            WebSocket old = take(peer.opened);
            assertTrue(platform.entered.await(WAIT, TimeUnit.SECONDS));
            WsClient retired = runtime.getWebsocketManager().getWsClientList().get(0);
            write(yaml + "command:\n  enable: true\n");
            runtime.reload();
            assertTrue(retired.isStopped());
            retired.onOpen(null);
            WebSocket current = take(peer.opened);
            assertNotSame(old, current);
            platform.release.countDown();
            Frame notice = take(peer.frames);
            assertSame(current, notice.socket);
            assertNotice(notice.text, "unknown");
            current.send(REQUEST);
            assertLegacyResponse(take(peer.frames).text);
            assertEquals(2, platform.reads.get());
        } finally {
            platform.release.countDown();
            runtime.shutdown();
            peer.stop(1000);
        }
    }

    private static String reverseConfig(ReversePeer peer) {
        String url = "ws://127.0.0.1:" + peer.getPort() + "/minecraft/ws";
        return config(false, 25566)
                .replace("websocket_client:\n  enable: false", "websocket_client:\n  enable: true")
                .replace("url_list: []", "url_list: [\"" + url + "\"]");
    }

    private static String config(boolean server, int port) {
        return RuntimeConfigFixture.yaml(server, port, false, "127.0.0.1", 25575, "unused")
                .replace("access_token: \"\"", "access_token: \"fixture-key\"");
    }

    private void write(String yaml) throws IOException {
        Files.write(ConfigStore.resolveConfigPath(directory), yaml.getBytes(StandardCharsets.UTF_8));
    }

    private static void awaitListener(int port) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT);
        while (System.nanoTime() < deadline) {
            try (Socket probe = new Socket("127.0.0.1", port)) {
                return;
            } catch (IOException e) {
                Thread.sleep(20);
            }
        }
        throw new AssertionError("Core 未开始监听回环端口");
    }

    private static <T> T take(BlockingQueue<T> queue) throws InterruptedException {
        T value = queue.poll(WAIT, TimeUnit.SECONDS);
        assertNotNull(value, "等待回环对端消息超时");
        return value;
    }

    private static final class ExtensionEvent extends BaseEvent {
        private final String detail = "custom";

        ExtensionEvent() {
            super("ExtensionEvent", "notice", "extension");
        }
    }

    private static void assertPublishedEvents(QueQiaoRuntime runtime, Probe peer, JsonObject notice)
            throws InterruptedException {
        PlayerModel player = new PlayerModel("Alex");
        for (BaseEvent event : Arrays.asList(
                new PlayerChatEvent(player, "1", "hello", "hello"),
                new PlayerCommandEvent(player, "2", "/help", "help"),
                new PlayerJoinEvent(player),
                new PlayerQuitEvent(player),
                new PlayerAchievementEvent(player, new AchievementModel("story/root", null, null)),
                new PlayerDeathEvent(player, TranslateModel.of("Alex fell")),
                new PlayerCallbackEvent(player, "callback-token"),
                new ExtensionEvent())) {
            // 发布前只包含原始事件数据。发布后除共享上下文外，整个 JSON 结构应保持不变。
            JsonObject expected = GsonUtils.getGson().toJsonTree(event).getAsJsonObject();
            assertTrue(expected.get("core_version").isJsonNull());
            assertTrue(expected.get("queqiao_version").isJsonNull());
            for (String key : Arrays.asList("server_name", "server_type", "server_version",
                    "core_version", "queqiao_version")) {
                expected.add(key, notice.get(key));
            }
            runtime.sendEvent(event);
            JsonObject actual = new JsonParser().parse(take(peer.messages)).getAsJsonObject();
            assertEquals(expected, actual, event.getEventName());
            assertFalse(actual.has("server_info"));
            assertFalse(actual.has("schema_version"));
        }
    }

    private static JsonObject assertNotice(String text, String commandState) {
        JsonObject event = new JsonParser().parse(text).getAsJsonObject();
        assertEquals("ServerCapabilitiesEvent", event.get("event_name").getAsString());
        assertEquals("TestServer", event.get("server_name").getAsString());
        assertEquals("spigot", event.get("server_type").getAsString());
        assertEquals("1.20.1", event.get("server_version").getAsString());
        assertFalse(event.has("schema_version"));
        assertEquals(System.getProperty("queqiao.test.projectVersion"), event.get("core_version").getAsString());
        assertEquals("test-plugin-2.0", event.get("queqiao_version").getAsString());
        assertFalse(text.contains("fixture-key"));
        for (JsonElement element : event.getAsJsonArray("apis")) {
            JsonObject api = element.getAsJsonObject();
            if ("send_command".equals(api.get("name").getAsString())) {
                assertEquals(commandState, api.get("state").getAsString());
                return event;
            }
        }
        throw new AssertionError("缺少 send_command");
    }

    private static void assertLegacyResponse(String text) {
        JsonObject response = new JsonParser().parse(text).getAsJsonObject();
        assertFalse(response.has("core_version"));
        assertFalse(response.has("queqiao_version"));
        assertEquals(404, response.get("code").getAsInt());
        assertEquals("legacy", response.get("echo").getAsString());
        assertEquals("no_such_api", response.get("api").getAsString());
    }

    private final class Platform extends PlatformStubs.RecordingPlatformContext
            implements PlatformCapabilityProvider, QueQiaoVersionProvider {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger reads = new AtomicInteger();

        @Override public Path getDataDirectory() { return directory; }
        @Override public String getQueQiaoVersion() { return "test-plugin-2.0"; }

        @Override
        public Map<String, Support> platformApiSupport() {
            reads.incrementAndGet();
            entered.countDown();
            try {
                if (!release.await(2 * WAIT, TimeUnit.SECONDS)) {
                    throw new AssertionError("等待测试放行超时");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return Collections.emptyMap();
        }
    }

    private static final class Probe extends WebSocketClient {
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final CountDownLatch closed = new CountDownLatch(1);
        int closeCode;

        Probe(int port, String key) {
            super(URI.create("ws://127.0.0.1:" + port + "/"));
            addHeader("x-self-name", "TestServer");
            addHeader("x-client-origin", "probe");
            addHeader("Authorization", "Bearer " + key);
        }

        @Override public void onOpen(ServerHandshake handshake) {}
        @Override public void onMessage(String message) { messages.add(message); }
        @Override public void onError(Exception e) {}
        @Override public void onClose(int code, String reason, boolean remote) {
            if (closed.getCount() != 0) {
                closeCode = code;
                closed.countDown();
            }
        }
    }

    private static final class Frame {
        final WebSocket socket;
        final String text;

        Frame(WebSocket socket, String text) {
            this.socket = socket;
            this.text = text;
        }
    }

    private static final class ReversePeer extends WebSocketServer {
        final CountDownLatch started = new CountDownLatch(1);
        final BlockingQueue<ClientHandshake> handshakes = new LinkedBlockingQueue<>();
        final BlockingQueue<WebSocket> opened = new LinkedBlockingQueue<>();
        final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
        final AtomicBoolean rejectNext;

        ReversePeer(boolean rejectFirst) {
            super(new InetSocketAddress("127.0.0.1", 0), 1);
            rejectNext = new AtomicBoolean(rejectFirst);
        }

        @Override
        public ServerHandshakeBuilder onWebsocketHandshakeReceivedAsServer(
                WebSocket socket, Draft draft, ClientHandshake request) throws InvalidDataException {
            handshakes.add(request);
            if (rejectNext.getAndSet(false) || !"Bearer fixture-key".equals(request.getFieldValue("Authorization"))) {
                throw new InvalidHandshakeException("upgrade denied");
            }
            return super.onWebsocketHandshakeReceivedAsServer(socket, draft, request);
        }

        @Override public void onStart() { started.countDown(); }
        @Override public void onOpen(WebSocket socket, ClientHandshake handshake) { opened.add(socket); }
        @Override public void onClose(WebSocket socket, int code, String reason, boolean remote) {}
        @Override public void onError(WebSocket socket, Exception e) {}
        @Override public void onMessage(WebSocket socket, String text) { frames.add(new Frame(socket, text)); }
    }
}
