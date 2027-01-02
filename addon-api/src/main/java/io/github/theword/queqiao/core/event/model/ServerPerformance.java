package io.github.theword.queqiao.core.event.model;

/** 服务器级性能快照，用于 get_status 的 TPS/MSPT。无法提供全局指标的平台可不实现或返回 null 字段。 */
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
