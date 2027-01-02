package io.github.theword.queqiao.core.rcon;

import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.lifecycle.RuntimeService;
import io.github.theword.queqiao.core.protocol.RconCommandExecutor;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 单个宿主共享的受管执行器。宿主负责登记生命周期，并将同一实例注入协议 API。
 * 不重放命令。认证失败保持未连接状态，下一次重载时才尝试新目标。
 */
public final class RconService implements RuntimeService, RconCommandExecutor {
    /** CONNECTED 表示客户端持有连接，不保证下一次调用成功。 */
    public enum Availability { DISABLED, DISCONNECTED, CONNECTED }

    private static final class State {
        static final State DISABLED = new State(null);
        final RconClient client;

        State(RconClient client) {
            this.client = client;
        }
    }

    private final Supplier<Optional<RconClient>> factory;
    private final List<RconClient> unreleased = new ArrayList<>();
    private volatile State state = State.DISABLED;
    private boolean stopped;

    /**
     * @param factory 每次启动或重载时读取当前目标。禁用时返回 Optional.empty()，
     *                启用时必须提供新的、尚未连接的客户端，所有权交给此服务。
     */
    public RconService(Supplier<Optional<RconClient>> factory) {
        this.factory = Objects.requireNonNull(factory, "factory");
    }

    @Override
    public void start() {
        reload();
    }

    @Override
    public void reload() {
        // 先摘除旧目标。使用独立对象标识每一次切换，避免迟到的认证结果覆盖新目标。
        State pending = new State(null);
        synchronized (this) {
            if (stopped) throw new IllegalStateException("RconService 已停止");
            replace(pending);
        }

        Optional<RconClient> target = Objects.requireNonNull(factory.get(), "factory returned null");
        if (!target.isPresent()) {
            synchronized (this) {
                if (state == pending) state = State.DISABLED;
            }
            return;
        }
        RconClient replacement = target.get();
        if (state != pending) {
            release(replacement);
            return;
        }
        try {
            replacement.connect();
        } catch (RuntimeException | Error failure) {
            try {
                release(replacement);
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        synchronized (this) {
            if (state == pending) {
                state = new State(replacement);
                return;
            }
        }
        release(replacement);
    }

    public Availability availability() {
        State current = state;
        if (current == State.DISABLED) return Availability.DISABLED;
        return current.client != null && current.client.isConnected()
                ? Availability.CONNECTED : Availability.DISCONNECTED;
    }

    @Override
    public String execute(String command) throws RconException {
        State current = state;
        if (current == State.DISABLED) throw RconException.disabled();
        if (current.client == null) throw RconException.disconnected();
        return current.client.sendCommand(command);
    }

    @Override
    public synchronized void stop() {
        stopped = true;
        replace(State.DISABLED);
    }

    /** 由生命周期调用者持锁。旧连接未确认释放时保留引用，拒绝继续建连。 */
    private void replace(State next) {
        RconClient previous = state.client;
        state = next;
        if (previous != null) unreleased.add(previous);
        retryCleanup();
    }

    private synchronized void release(RconClient late) {
        unreleased.add(late);
        retryCleanup();
    }

    private void retryCleanup() {
        unreleased.removeIf(client -> {
            client.stop();
            return !client.isConnected();
        });
        if (!unreleased.isEmpty()) {
            throw new IllegalStateException("RconClient 连接未确认释放，待重试数量 " + unreleased.size());
        }
    }
}
