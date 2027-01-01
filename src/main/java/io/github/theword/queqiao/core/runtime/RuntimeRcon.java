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

    /**
     * 保护 {@link #rconState} 快照的发布与读取
     *
     * <p>只承载"读快照 / 换快照"这类瞬时操作：建立连接、关闭连接等网络与 Socket 操作
     * 一律在锁外执行，避免关闭旧客户端时被在途命令拖住。
     */
    private final Object rconLifecycleLock = new Object();

    private volatile RconState rconState = RconState.DISABLED;

    /** 不可变 RCON 状态快照。启用标志与客户端引用一起发布，避免读取混合状态。 */
    private static final class RconState {

        /** 未启用（也是关闭后的终态） */
        private static final RconState DISABLED = new RconState(false, null);

        private final boolean enabled;
        private final RconClient client;

        private RconState(boolean enabled, RconClient client) {
            this.enabled = enabled;
            this.client = client;
        }

        private boolean enabled() {
            return enabled;
        }

        /**
         * @return 当前生效的客户端；{@code null} 表示"已启用但暂无可用连接"
         */
        private RconClient client() {
            return client;
        }
    }

    /** RCON 切换代次，受 rconLifecycleLock 保护；锁外建连完成后仅在代次未变时发布。 */
    private int rconGeneration;

    RuntimeRcon(Supplier<Logger> logger) {
        this.logger = logger;
    }

    /**
     * 锁内发布新启用标志及空客户端、递增代次；锁外停止旧客户端并建立新连接；仅代次仍有效时发布。切换期间新的状态读取返回 DISABLED 或 DISCONNECTED，失败不回退旧客户端。
     *
     * @param snapshot 本次切换使用的配置快照
     * @return true 表示配置启用了 RCON（已尝试发布新客户端）；false 表示已禁用
     */
    boolean apply(ConfigSnapshot snapshot) {
        boolean enabled = snapshot.valueOf(ConfigKeys.Rcon.ENABLE);

        RconClient previous;
        int generation;
        synchronized (rconLifecycleLock) {
            previous = rconState.client();
            // 发布新的启用标志与空客户端引用。
            rconState = enabled ? new RconState(true, null) : RconState.DISABLED;
            generation = ++rconGeneration;
        }

        if (previous != null) {
            // 锁外停止：不等待在途命令，也不会把 Socket 操作放进临界区
            previous.stop();
        }

        if (!enabled) {
            return false;
        }

        RconClient replacement = createRconClient(snapshot);
        // 锁外建连：IO / 认证失败只记录日志，客户端保持未连接；非受检异常向上抛出
        replacement.connect();

        boolean published;
        synchronized (rconLifecycleLock) {
            published = generation == rconGeneration;
            if (published) {
                // 一次性发布完整状态：启用标志与客户端同时生效
                rconState = new RconState(true, replacement);
            }
        }
        if (!published) {
            // 期间已进入关闭流程或发起了新的切换：丢弃这个迟到的客户端
            replacement.stop();
        }
        return true;
    }

    private RconClient createRconClient(ConfigSnapshot source) {
        return new RconClient(
                logger.get(),
                source.valueOf(ConfigKeys.Rcon.HOST),
                source.valueOf(ConfigKeys.Rcon.PORT),
                source.valueOf(ConfigKeys.Rcon.PASSWORD));
    }

    /** 仅观察已应用的 RCON 状态。持有连接引用不保证远端能响应下次请求。 */
    enum Availability {
        DISABLED, DISCONNECTED, CONNECTED
    }

    Availability availability() {
        RconState state = rconState;
        if (!state.enabled()) {
            return Availability.DISABLED;
        }
        RconClient client = state.client();
        return client != null && client.isConnected() ? Availability.CONNECTED : Availability.DISCONNECTED;
    }

    String execute(String command) throws RconException {
        // 只读一次快照：启用标志与客户端必须来自同一个状态，避免读到"新配置 + 旧客户端"
        RconState state = rconState;
        if (!state.enabled()) {
            throw RconException.disabled();
        }
        RconClient client = state.client();
        if (client == null) {
            throw RconException.disconnected();
        }
        return client.sendCommand(command);
    }

    /**
     * 摘除当前客户端并使在途切换失效，在锁外中止连接。
     *
     * @return 本次摘除的客户端是否未持有连接引用（无客户端时返回 true）
     */
    boolean stop() {
        RconClient client;
        synchronized (rconLifecycleLock) {
            client = rconState.client();
            rconState = RconState.DISABLED;
            // 迟到的建连结果不得重新发布。
            rconGeneration++;
        }
        if (client == null) {
            return true;
        }
        client.stop();
        // stop 未抛异常不代表释放成功；isConnected 表示仍持有引用。
        return !client.isConnected();
    }
}
