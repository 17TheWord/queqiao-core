package io.github.theword.queqiao.core.event.model;

import com.google.gson.annotations.SerializedName;

/**
 * TPS 信息模型
 *
 * <p>对应 {@code get_status} 响应中的 {@code tps} 字段，包含常见的 1 / 5 / 15 分钟滑动窗口。
 * 某些平台只能提供部分窗口时，未提供的窗口保持 {@code null}。
 */
public final class TpsInformation {

    @SerializedName("1m")
    private final Double oneMinute;

    @SerializedName("5m")
    private final Double fiveMinutes;

    @SerializedName("15m")
    private final Double fifteenMinutes;

    public TpsInformation(Double oneMinute, Double fiveMinutes, Double fifteenMinutes) {
        this.oneMinute = oneMinute;
        this.fiveMinutes = fiveMinutes;
        this.fifteenMinutes = fifteenMinutes;
    }

    public Double getOneMinute() {
        return oneMinute;
    }

    public Double getFiveMinutes() {
        return fiveMinutes;
    }

    public Double getFifteenMinutes() {
        return fifteenMinutes;
    }
}
