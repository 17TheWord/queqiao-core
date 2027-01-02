package io.github.theword.queqiao.core.websocket;

import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.support.RawWebSocketPeer;
import com.google.gson.Gson;
import org.java_websocket.WebSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.Collections;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 使用受控真实对端验证 stop 与阻塞重连并发时的连接清理。 */
class WsClientStopDuringReconnectIntegrationTest {

    static {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(WsClientStopDuringReconnectIntegrationTest.class);
    private static final Gson GSON = new Gson();

    private ScheduledThreadPoolExecutor scheduler;
    private WsClient client;

    @AfterEach
    void tearDown() {
        if (client != null) {
            client.stopWithoutReconnect(1000, "test cleanup");
            client = null;
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    @Test
    @DisplayName("重连执行期间 stop：竞态建立的连接会被立即关闭，且不再处理消息")
    void stopDuringReconnectDiscardsEstablishedConnection() throws Exception {
        AtomicInteger handled = new AtomicInteger();
        try (RawWebSocketPeer peer = new RawWebSocketPeer()) {
            client = newClient(peer.getPort(), handled);

            client.connect();
            assertTrue(peer.awaitConnections(1, 5_000L), "客户端应建立第一条连接");
            assertTrue(awaitCondition(client::isOpen, 5_000L), "客户端应完成握手");

            peer.sendText(0, "{\"api\":\"send_rcon_command\"}");
            assertTrue(awaitCondition(() -> handled.get() == 1, 5_000L), "正常运行时应处理消息");

            // 重连开始：reset() 发出 close 帧后阻塞，对端此时故意不回应
            client.reconnectNow();
            assertTrue(
                    awaitCondition(client::isReconnectInProgress, 5_000L),
                    "重连应已开始执行（generation 已无法撤销这次重连）");

            client.stopWithoutReconnect(1000, "stop during reconnect");
            assertTrue(client.isStopped(), "客户端应已停止");

            assertTrue(peer.awaitCloseFrame(0, 5_000L), "reset() 应向旧连接发出 close 帧");
            peer.releaseClose(0);

            // 竞态结果：重连在 stop 之后仍然建立了第二条连接
            assertTrue(peer.awaitConnections(2, 5_000L), "竞态下重连确实建立了第二条连接");
            // 只断言迟到连接关闭：握手期间直接关闭 Socket 时可能没有 close 帧。
            assertTrue(
                    peer.awaitCloseFrame(1, 5_000L) || peer.awaitDisconnected(1, 5_000L),
                    "已停止的客户端必须关闭这条新连接（close 帧或直接断开均可）");
            assertTrue(awaitCondition(() -> !client.isOpen(), 5_000L), "客户端不应保留活动连接");

            assertEquals(1, handled.get(), "停止后不得再有消息进入协议处理");
        }
    }

    // 辅助

    private WsClient newClient(int port, AtomicInteger handled) {
        scheduler = new ScheduledThreadPoolExecutor(1);
        HandleProtocolMessage dispatcher = new HandleProtocolMessage(
                LOGGER, GSON, Collections.emptyList(), PlatformStubs.newRuntimeUtils(LOGGER)) {

            @Override
            public String handleWebsocketJson(WebSocket webSocket, String rawJsonMessage) {
                handled.incrementAndGet();
                return null;
            }
        };
        return new WsClient(
                URI.create("ws://127.0.0.1:" + port + "/queqiao"),
                LOGGER,
                scheduler,
                new ReconnectPolicy(1, 5),
                dispatcher,
                "TestServer",
                "",
                true,
                PlatformStubs.newRuntimeUtils(LOGGER));
    }

    private static boolean awaitCondition(BooleanSupplier condition, long timeoutMillis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10L);
        }
        return condition.getAsBoolean();
    }
}
