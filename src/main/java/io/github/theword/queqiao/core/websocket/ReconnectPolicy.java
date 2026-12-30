package io.github.theword.queqiao.core.websocket;

/**
 * 纯逻辑的指数退避策略。重连延迟限定为 1–60 秒，避免位移溢出或立即重连风暴。
 *
 * @since 0.6.11
 */
public final class ReconnectPolicy {

    /** 重连延迟上限（秒） */
    public static final long MAX_RECONNECT_DELAY_SECONDS = 60L;

    /**
     * 重连延迟下限（秒）
     *
     * <p>当配置的间隔非法（负数或 0）时，回退到该值。
     */
    public static final long MIN_RECONNECT_DELAY_SECONDS = 1L;

    /** 基础重连间隔（秒），已归一化到 [MIN, MAX] */
    private final long baseIntervalSeconds;

    /**
     * 最大自动重连次数，已归一化到 >= 0
     *
     * <p>等于 0 表示不进行自动重连（与旧行为一致）。
     */
    private final int maxAttempts;

    /**
     * 构造重连策略
     *
     * @param baseIntervalSeconds 配置中的基础重连间隔（秒），非法值会被归一化
     * @param maxAttempts         配置中的最大重连次数，负数会被归一化为 0
     */
    public ReconnectPolicy(int baseIntervalSeconds, int maxAttempts) {
        this.baseIntervalSeconds = normalizeBaseInterval(baseIntervalSeconds);
        this.maxAttempts = Math.max(maxAttempts, 0);
    }

    /**
     * 归一化基础重连间隔
     *
     * @param baseIntervalSeconds 原始间隔（秒）
     * @return 落在 [MIN_RECONNECT_DELAY_SECONDS, MAX_RECONNECT_DELAY_SECONDS] 内的间隔
     */
    public static long normalizeBaseInterval(int baseIntervalSeconds) {
        if (baseIntervalSeconds <= 0) {
            return MIN_RECONNECT_DELAY_SECONDS;
        }
        return Math.min(baseIntervalSeconds, MAX_RECONNECT_DELAY_SECONDS);
    }

    /**
     * 计算第 attempt 次重连延迟，按指数增长并封顶；每次翻倍前受上限约束，不随极大 attempt 线性增长。
     *
     * @param attempt 连续失败次数，从 0 开始；负数按 0 处理
     * @return 延迟秒数，恒落在 [MIN, MAX] 内
     */
    public long calculateReconnectDelay(int attempt) {
        long delay = baseIntervalSeconds;
        for (int i = 0; i < attempt && delay < MAX_RECONNECT_DELAY_SECONDS; i++) {
            delay = Math.min(delay * 2L, MAX_RECONNECT_DELAY_SECONDS);
        }
        if (delay < MIN_RECONNECT_DELAY_SECONDS) {
            return MIN_RECONNECT_DELAY_SECONDS;
        }
        return Math.min(delay, MAX_RECONNECT_DELAY_SECONDS);
    }

    /**
     * 判断是否还允许继续自动重连
     *
     * @param attempt 当前已连续失败的次数
     * @return true 表示允许再安排一次重连
     */
    public boolean canAttempt(int attempt) {
        return attempt < maxAttempts;
    }

    /**
     * 是否启用了自动重连
     *
     * @return {@code maxAttempts > 0} 时为 true
     */
    public boolean isAutoReconnectEnabled() {
        return maxAttempts > 0;
    }

    /**
     * 获取归一化后的基础重连间隔（秒）
     *
     * @return 基础间隔
     */
    public long getBaseIntervalSeconds() {
        return baseIntervalSeconds;
    }

    /**
     * 获取归一化后的最大自动重连次数
     *
     * @return 最大次数，0 表示不自动重连
     */
    public int getMaxAttempts() {
        return maxAttempts;
    }
}
