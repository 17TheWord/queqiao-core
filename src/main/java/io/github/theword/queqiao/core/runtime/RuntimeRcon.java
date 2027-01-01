package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.rcon.RconClient;
import org.slf4j.Logger;

import java.util.function.Supplier;

/** 单个 Runtime 所有的 RCON 客户端、配置切换及连接状态。 */
final class RuntimeRcon {

    /** 切换时获取当前 Logger，保留 Runtime.setLogger 对后续客户端的影响。 */
    private final Supplier<Logger> logger;

    /** 写入时只在实例锁内交换快照。读侧一次读取启用标志与客户端，不等网络 IO。 */
    private volatile RconState rconState = RconState.DISABLED;

    private static final class RconState {
        private static final RconState DISABLED = new RconState(false, null);

        private final boolean enabled;
        private final RconClient client;

        private RconState(boolean enabled, RconClient client) {
            this.enabled = enabled;
            this.client = client;
        }
    }

    RuntimeRcon(Supplier<Logger> logger) {
        this.logger = logger;
    }

    /** 先摘除旧客户端。返回配置是否启用 RCON，连接失败不回退到旧客户端。 */
    boolean apply(ConfigSnapshot snapshot) {
        boolean enabled = snapshot.valueOf(ConfigKeys.Rcon.ENABLE);
        // 每次启用都用独立快照，凭身份识别建连期间重入或并发的 apply / stop。
        RconState pending = enabled ? new RconState(true, null) : RconState.DISABLED;
        RconClient previous;
        synchronized (this) {
            previous = rconState.client;
            rconState = pending;
        }
        if (previous != null) {
            previous.stop();
        }
        if (!enabled) {
            return false;
        }

        RconClient replacement = new RconClient(
                logger.get(),
                snapshot.valueOf(ConfigKeys.Rcon.HOST),
                snapshot.valueOf(ConfigKeys.Rcon.PORT),
                snapshot.valueOf(ConfigKeys.Rcon.PASSWORD));
        replacement.connect();

        synchronized (this) {
            if (rconState == pending) {
                rconState = new RconState(true, replacement);
                return true;
            }
        }
        replacement.stop();
        return true;
    }

    /** 仅观察已应用的 RCON 状态。持有连接引用不保证远端能响应下次请求。 */
    enum Availability {
        DISABLED, DISCONNECTED, CONNECTED
    }

    Availability availability() {
        RconState state = rconState;
        if (!state.enabled) {
            return Availability.DISABLED;
        }
        return state.client != null && state.client.isConnected()
                ? Availability.CONNECTED : Availability.DISCONNECTED;
    }

    String execute(String command) throws RconException {
        RconState state = rconState;
        if (!state.enabled) {
            throw RconException.disabled();
        }
        if (state.client == null) {
            throw RconException.disconnected();
        }
        return state.client.sendCommand(command);
    }

    /** 摘除客户端并使在途切换失效。abort 失败时客户端仍可能持有连接引用。 */
    boolean stop() {
        RconClient client;
        synchronized (this) {
            client = rconState.client;
            rconState = RconState.DISABLED;
        }
        if (client == null) {
            return true;
        }
        client.stop();
        return !client.isConnected();
    }
}
