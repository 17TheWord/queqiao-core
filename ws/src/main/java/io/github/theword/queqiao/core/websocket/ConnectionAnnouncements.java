package io.github.theword.queqiao.core.websocket;

import io.github.theword.queqiao.core.logging.Logger;
import org.java_websocket.WebSocket;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * 同一批端点共享的声明投递器。回调只登记物理连接并提交任务。
 * 失效后不可重新启用，避免旧端点在重载恢复后获得新一代的发送资格。
 */
public final class ConnectionAnnouncements {

    private final Executor executor;
    private final Supplier<String> payload;
    private final Logger logger;
    // null 表示已退役。一次写入即可解除对整批连接的引用，无需在生命周期锁内遍历。
    private volatile ConcurrentHashMap<WebSocket, Object> tickets = new ConcurrentHashMap<>();

    public ConnectionAnnouncements(Executor executor, Supplier<String> payload, Logger logger) {
        this.executor = executor;
        this.payload = payload;
        this.logger = logger;
    }

    public void invalidate() {
        tickets = null;
    }

    void opened(WebSocket socket, BooleanSupplier current) {
        try {
            ConcurrentHashMap<WebSocket, Object> generation = tickets;
            if (generation == null || !current.getAsBoolean() || !socket.isOpen()) {
                return;
            }
            Object ticket = new Object();
            if (generation.putIfAbsent(socket, ticket) != null) {
                return;
            }
            // close 可能在登记前已执行。关闭后不保留该连接的引用。
            if (!eligible(socket, ticket, current)) {
                generation.remove(socket, ticket);
                return;
            }
            executor.execute(() -> deliver(socket, ticket, current));
        } catch (RuntimeException e) {
            // 包括队列满和关闭时拒绝提交。失败不重试，也不影响已通过的握手。
            logger.warn("跳过连接能力声明，提交失败 ({})", e.getClass().getSimpleName());
        }
    }

    void closed(WebSocket socket) {
        ConcurrentHashMap<WebSocket, Object> generation = tickets;
        if (generation != null && socket != null) {
            generation.remove(socket);
        }
    }

    private void deliver(WebSocket socket, Object ticket, BooleanSupplier current) {
        try {
            if (!eligible(socket, ticket, current)) {
                return;
            }
            String json = payload.get();
            if (json != null && eligible(socket, ticket, current)) {
                // 只使用握手时的物理连接，不经广播或可能已经重连的 Client 包装对象。
                socket.send(json);
            }
        } catch (RuntimeException e) {
            logger.warn("跳过连接能力声明，生成或发送失败 ({})", e.getClass().getSimpleName());
        }
    }

    private boolean eligible(WebSocket socket, Object ticket, BooleanSupplier current) {
        if (!current.getAsBoolean() || !socket.isOpen()) {
            return false;
        }
        ConcurrentHashMap<WebSocket, Object> generation = tickets;
        return generation != null && generation.get(socket) == ticket;
    }
}
