package io.github.theword.queqiao.core.websocket;

import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.support.PlatformStubs;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证停止后迟到消息不派发，迟到连接不保留。 */
class WsClientStopTest {

    static {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(WsClientStopTest.class);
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
    @DisplayName("停止后收到的消息不再进入协议处理")
    void stoppedClientDoesNotDispatchMessages() {
        AtomicInteger handled = new AtomicInteger();
        client = newClient(handled);

        client.onMessage("{\"api\":\"send_rcon_command\"}");
        assertEquals(1, handled.get(), "正常运行时应进入协议处理");

        client.stopWithoutReconnect(1000, "test stop");

        client.onMessage("{\"api\":\"send_rcon_command\"}");
        assertEquals(1, handled.get(), "停止后不得再分发消息");
        assertTrue(client.isStopped(), "客户端应处于已停止状态");
    }

    @Test
    @DisplayName("停止后仍建立成功的连接会被立即丢弃，且不重置停止状态")
    void stoppedClientDiscardsConnectionEstablishedAfterStop() {
        AtomicInteger handled = new AtomicInteger();
        client = newClient(handled);

        client.stopWithoutReconnect(1000, "test stop");

        // 模拟竞态结果：super.reconnect() 在 stop() 之后完成了连接并回调 onOpen
        client.onOpen(null);

        assertTrue(client.isStopped(), "onOpen 不得把已停止的客户端重新视为运行中");
        assertFalse(client.isOpen(), "已停止的客户端不应保留活动连接");

        client.onMessage("{\"api\":\"send_rcon_command\"}");
        assertEquals(0, handled.get(), "竞态建立的连接也不得进入协议处理");
    }

    @Test
    @DisplayName("同一客户端再次握手不继承上一连接的命令归属")
    void reconnectUsesFreshOwner() {
        client = newClient(new AtomicInteger());
        client.onOpen(null);
        String first = HandleProtocolMessage.connectionIdOf(client);
        assertEquals(first, HandleProtocolMessage.connectionIdOf(client));
        client.onOpen(null);
        org.junit.jupiter.api.Assertions.assertNotEquals(first, HandleProtocolMessage.connectionIdOf(client));
    }

    private WsClient newClient(AtomicInteger handled) {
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
                URI.create("ws://127.0.0.1:1/not-connected"),
                LOGGER,
                scheduler,
                new ReconnectPolicy(1, 1),
                dispatcher,
                "TestServer",
                "",
                true,
                PlatformStubs.newRuntimeUtils(LOGGER));
    }
}
