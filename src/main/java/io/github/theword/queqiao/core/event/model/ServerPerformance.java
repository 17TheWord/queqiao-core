package io.github.theword.queqiao.core.event.model;

/**
 * 服务器性能快照
 *
 * <p>由平台侧按需实现 {@code AbstractPlatformContext#getServerPerformance()} 返回，
 * 供 {@code get_status} 的 {@code tps} / {@code mspt} 字段使用。
 *
 * <p>TPS / MSPT 是服务器级指标：Folia 多 region 线程或代理端没有单一全局值，
 * 此类平台可以不实现该能力或返回 {@code null} 字段。
 */
public final class ServerPerformance {

    private final TpsInformation tps;
    private final Double mspt;

    public ServerPerformance(TpsInformation tps, Double mspt) {
        this.tps = tps;
        this.mspt = mspt;
    }

    public TpsInformation getTps() {
        return tps;
    }

    public Double getMspt() {
        return mspt;
    }
}
