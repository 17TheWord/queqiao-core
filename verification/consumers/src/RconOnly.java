import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.theword.queqiao.core.api.SendRconCommandApi;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider.Support;
import io.github.theword.queqiao.core.platform.PlatformMetadata;
import io.github.theword.queqiao.core.rcon.RconClient;
import io.github.theword.queqiao.core.rcon.RconService;
import io.github.theword.queqiao.core.runtime.QueQiaoRuntime;
import io.github.theword.queqiao.core.runtime.RuntimeBuilder;
import io.github.theword.queqiao.core.runtime.RuntimeCapabilities;
import io.github.theword.queqiao.core.runtime.RuntimeCapabilities.State;
import io.github.theword.queqiao.core.support.FakeRconServer;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Public consumer of core + core-rcon. Run against Maven Local with verifyConsumers. */
public final class RconOnly implements PlatformMetadata {
    private static final String API = "send_rcon_command";
    private final String token = UUID.randomUUID().toString();
    private final Path directory;
    private final int port;

    private RconOnly() throws IOException {
        try (ServerSocket reserved = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            port = reserved.getLocalPort();
        }
        directory = Files.createTempDirectory("rcon-only");
    }

    public String getServerType() { return "tool"; }
    public String getServerVersion() { return "test"; }
    public Path getDataDirectory() { return directory; }

    static QueQiaoRuntime assemble(PlatformMetadata metadata, Logger log) {
        RuntimeBuilder plan = QueQiaoRuntime.builder(metadata).logger(log);
        Supplier<Config> config = plan.configuration();
        RconService service = new RconService(() -> {
            ConfigSnapshot c = config.get().snapshot();
            if (!c.valueOf(ConfigKeys.Rcon.ENABLE)) return Optional.empty();
            return Optional.of(new RconClient(log, c.valueOf(ConfigKeys.Rcon.HOST),
                    c.valueOf(ConfigKeys.Rcon.PORT), c.valueOf(ConfigKeys.Rcon.PASSWORD)));
        });
        SendRconCommandApi api = new SendRconCommandApi(log, service);
        return plan.service(service).api(api).capabilities(c -> {
            State state = !c.valueOf(ConfigKeys.Rcon.ENABLE) ? State.DISABLED
                    : service.availability() == RconService.Availability.CONNECTED
                    ? State.SUPPORTED : State.TEMPORARILY_UNAVAILABLE;
            return Collections.singletonList(new RuntimeCapabilities.Entry(api.name(), Support.SUPPORTED, state));
        }).websocket().build();
    }

    private void configure(FakeRconServer peer, boolean enabled, String password) throws IOException {
        String yaml = "enable: true\nserver_name: Fixture\naccess_token: '" + token
                + "'\nwebsocket_server:\n  enable: true\n  host: 127.0.0.1\n  port: " + port
                + "\nwebsocket_client:\n  enable: false\nrcon:\n  enable: " + enabled
                + "\n  host: 127.0.0.1\n  port: " + peer.getPort() + "\n  password: '" + password + "'\n";
        Files.write(directory.resolve("config.yml"), yaml.getBytes(StandardCharsets.UTF_8));
    }

    private final class Peer extends WebSocketClient implements AutoCloseable {
        private final LinkedBlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private int sequence;

        Peer(String key) {
            super(URI.create("ws://127.0.0.1:" + RconOnly.this.port + "/"));
            addHeader("x-self-name", "Fixture");
            addHeader("x-client-origin", "published-consumer");
            addHeader("Authorization", "Bearer " + key);
        }

        public void onOpen(ServerHandshake handshake) {}
        public void onClose(int code, String reason, boolean remote) { frames.add("close:" + code); }
        public void onMessage(String message) { frames.add(message); }
        public void onError(Exception error) { frames.add(error.getClass().getSimpleName()); }

        JsonObject next() throws InterruptedException {
            String frame = frames.poll(8, TimeUnit.SECONDS);
            if (frame == null || !frame.startsWith("{")) throw new AssertionError("Missing JSON frame");
            return new JsonParser().parse(frame).getAsJsonObject();
        }

        void notice(String version, String state) throws Exception {
            connect();
            JsonObject event = next();
            assert event.get("core_version").getAsString().equals(version);
            assert event.get("event_name").getAsString().equals("ServerCapabilitiesEvent");
            assert event.getAsJsonArray("apis").size() == 1;
            JsonObject api = event.getAsJsonArray("apis").get(0).getAsJsonObject();
            assert API.equals(api.get("name").getAsString()) && api.getAsJsonArray("aliases").size() == 0;
            assert "supported".equals(api.get("support").getAsString());
            assert state.equals(api.get("state").getAsString());
            System.out.println("notice " + API + " " + state);
        }

        void request(String api, String command, int code, String expected) throws Exception {
            String echo = "case-" + ++sequence;
            JsonObject data = new JsonObject();
            data.addProperty("command", command);
            JsonObject request = new JsonObject();
            request.addProperty("api", api);
            request.addProperty("echo", echo);
            request.add("data", data);
            send(request.toString());
            JsonObject result = next();
            assert api.equals(result.get("api").getAsString()) && echo.equals(result.get("echo").getAsString());
            assert result.get("code").getAsInt() == code : api + " expected " + code;
            assert (code == 200 ? "SUCCESS" : "FAILED").equals(result.get("status").getAsString());
            assert expected.equals(result.get(code == 200 ? "data" : "error_code").getAsString());
            assert code == 200 || !result.has("data") || result.get("data").isJsonNull();
            System.out.println(api + " " + code + (code == 200 ? "" : " " + expected));
        }
    }

    private void awaitListener() throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        do {
            try (Socket ignored = new Socket("127.0.0.1", port)) { return; }
            catch (IOException retry) { Thread.sleep(25); }
        } while (System.nanoTime() < end);
        throw new AssertionError("No WS listener");
    }

    private void run(String version) throws Exception {
        QueQiaoRuntime runtime = assemble(this, Logger.jdk("RconOnly"));
        try (FakeRconServer a = new FakeRconServer("fixture", "A", false);
             FakeRconServer b = new FakeRconServer("fixture", "B", false);
             FakeRconServer drop = new FakeRconServer("fixture", "", true)) {
            try {
                configure(a, true, "fixture");
                assert a.getConnectionCount() == 0;
                runtime.start();
                awaitListener();
                try (Peer denied = new Peer("wrong")) {
                    denied.connect();
                    assert "close:1008".equals(denied.frames.poll(8, TimeUnit.SECONDS));
                }
                try (Peer peer = new Peer(token)) {
                    peer.notice(version, "supported");
                    peer.request("get_status", "", 404, "API_NOT_FOUND");
                    peer.request("send_msg", "", 404, "API_NOT_FOUND");
                    peer.request(API, " ", 400, "INVALID_ARGUMENT");
                    peer.request(API, String.join("", Collections.nCopies(483, "界")), 400, "INVALID_ARGUMENT");
                    peer.request(API, "list", 200, "A");
                    assert a.getCommandCount() == 1;
                    configure(b, true, "fixture");
                    runtime.reload();
                    String closed = peer.frames.poll(8, TimeUnit.SECONDS);
                    assert closed != null && closed.startsWith("close:");
                }
                assert a.awaitClosedConnections(1);
                awaitListener();
                try (Peer peer = new Peer(token)) {
                    peer.notice(version, "supported");
                    peer.request(API, "list", 200, "B");
                }
                configure(b, true, "wrong");
                runtime.reload();
                assert b.awaitClosedConnections(2);
                awaitListener();
                try (Peer peer = new Peer(token)) {
                    peer.notice(version, "temporarily_unavailable");
                    peer.request(API, "list", 503, "SERVICE_UNAVAILABLE");
                }
                configure(drop, true, "fixture");
                runtime.reload();
                awaitListener();
                try (Peer peer = new Peer(token)) {
                    peer.notice(version, "supported");
                    peer.request(API, "list", 500, "INTERNAL_ERROR");
                    peer.request(API, "list", 503, "SERVICE_UNAVAILABLE");
                }
                configure(a, false, "fixture");
                runtime.reload();
                awaitListener();
                try (Peer peer = new Peer(token)) {
                    peer.notice(version, "disabled");
                    peer.request(API, "list", 503, "API_DISABLED");
                }
                assert a.getConnectionCount() == 1;
                configure(a, true, "fixture");
                runtime.reload();
                awaitListener();
                try (Peer peer = new Peer(token)) {
                    peer.notice(version, "supported");
                    peer.request(API, "list", 200, "A");
                }
                assert a.getCommandCount() == 2 && b.getCommandCount() == 1;
                assert drop.getCommandCount() == 1 && drop.getConnectionCount() == 1;
            } finally {
                runtime.shutdown();
                runtime.shutdown();
            }
            assert runtime.getShutdownFailures().isEmpty() && a.awaitClosedConnections(2);
            try (ServerSocket ignored = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) {
                System.out.println("PASS RCON-only " + System.getProperty("java.version") + " released " + port);
            }
        } finally {
            Files.deleteIfExists(directory.resolve("config.yml"));
            Files.delete(directory);
        }
    }

    public static void main(String[] args) throws Exception {
        new RconOnly().run(args[0]);
    }
}
