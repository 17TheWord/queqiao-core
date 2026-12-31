package io.github.theword.queqiao.core.websocket;

import org.java_websocket.WebSocket;
import org.java_websocket.handshake.HandshakeImpl1Client;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionAnnouncementsTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConnectionAnnouncementsTest.class);
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final AtomicInteger reads = new AtomicInteger();
    private final ConnectionAnnouncements notices = new ConnectionAnnouncements(
            tasks::add, () -> "notice-" + reads.incrementAndGet(), LOGGER);

    @Test
    void onlyAcceptedEnabledSocketsScheduleOnceAndNeverBroadcast() {
        Peer first = new Peer();
        Peer second = new Peer();
        Peer denied = new Peer();
        WsServer server = endpoint(true);
        server.onOpen(denied.socket, handshake("bad"));
        assertEquals(1008, denied.closeCode);
        endpoint(false).onOpen(new Peer().socket, handshake("ok"));
        assertTrue(tasks.isEmpty());

        server.onOpen(first.socket, handshake("ok"));
        server.onOpen(first.socket, handshake("ok"));
        assertEquals(0, reads.get());
        tasks.remove().run();
        server.onOpen(first.socket, handshake("ok"));
        server.onOpen(second.socket, handshake("ok"));
        tasks.remove().run();
        assertTrue(tasks.isEmpty());
        assertEquals("[notice-1]", first.frames.toString());
        assertEquals("[notice-2]", second.frames.toString());
        assertTrue(denied.frames.isEmpty());
    }

    @Test
    void disconnectAndRetiredEndpointsDiscardQueuedAndLateWork() {
        WsServer server = endpoint(true);
        Peer peer = new Peer();
        server.onOpen(peer.socket, handshake("ok"));
        server.onClose(peer.socket, 1000, "", true);
        tasks.remove().run(); // 即使模拟连接仍报 OPEN，关闭回调也必须使旧任务失效。
        peer.open = false;
        server.onOpen(peer.socket, handshake("ok"));
        assertTrue(tasks.isEmpty());

        Peer late = new Peer();
        server.onOpen(late.socket, handshake("ok"));
        notices.invalidate();
        tasks.remove().run();
        server.onOpen(new Peer().socket, handshake("ok"));
        assertTrue(tasks.isEmpty());
        assertEquals(0, reads.get());
        assertTrue(late.frames.isEmpty());
    }

    @Test
    void invalidationDuringCollectionDropsTheResultEvenWhenTheSocketStaysOpen() {
        Peer peer = new Peer();
        AtomicReference<ConnectionAnnouncements> generation = new AtomicReference<>();
        generation.set(new ConnectionAnnouncements(tasks::add, () -> {
            generation.get().invalidate();
            return "stale";
        }, LOGGER));
        generation.get().opened(peer.socket, () -> true);
        tasks.remove().run();
        generation.get().closed(peer.socket);
        assertTrue(peer.open);
        assertTrue(peer.frames.isEmpty());
    }

    @Test
    void rechecksAfterSerializationAndIsolatesFailures() {
        Peer peer = new Peer();
        ConnectionAnnouncements retiring = new ConnectionAnnouncements(tasks::add, () -> {
            peer.open = false;
            return "stale";
        }, LOGGER);
        retiring.opened(peer.socket, () -> true);
        tasks.remove().run();
        assertTrue(peer.frames.isEmpty());

        Peer next = new Peer();
        new ConnectionAnnouncements(tasks::add, () -> {
            throw new IllegalStateException();
        }, LOGGER).opened(next.socket, () -> true);
        tasks.remove().run();
        new ConnectionAnnouncements(task -> {
            throw new RejectedExecutionException();
        }, () -> "unexpected", LOGGER).opened(next.socket, () -> true);
        next.failSend = true;
        notices.opened(next.socket, () -> true);
        tasks.remove().run();
        next.failSend = false;
        notices.opened(next.socket, () -> true);
        assertTrue(tasks.isEmpty());
        assertTrue(next.frames.isEmpty());
        assertTrue(next.open);
        assertEquals(1, reads.get());
    }

    private WsServer endpoint(boolean enabled) {
        return new WsServer(new InetSocketAddress("127.0.0.1", 0), LOGGER, null,
                "test", "ok", enabled, null, notices);
    }

    private static HandshakeImpl1Client handshake(String token) {
        HandshakeImpl1Client request = new HandshakeImpl1Client();
        request.put("x-self-name", "test");
        request.put("Authorization", "Bearer " + token);
        return request;
    }

    private static final class Peer {
        final List<String> frames = new ArrayList<>();
        boolean open = true;
        boolean failSend;
        int closeCode;
        final WebSocket socket = (WebSocket) Proxy.newProxyInstance(WebSocket.class.getClassLoader(),
                new Class<?>[]{WebSocket.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        case "isOpen": return open;
                        case "getRemoteSocketAddress": return null;
                        case "close":
                            closeCode = (int) args[0];
                            open = false;
                            return null;
                        case "send":
                            if (failSend) {
                                throw new IllegalStateException();
                            }
                            frames.add((String) args[0]);
                            return null;
                        default: throw new AssertionError(method.getName());
                    }
                });
    }
}
