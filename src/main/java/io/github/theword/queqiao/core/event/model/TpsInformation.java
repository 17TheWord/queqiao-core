package io.github.theword.queqiao.core.event.model;

import com.google.gson.annotations.SerializedName;

/** 1、5、15 分钟 TPS 窗口；不支持的窗口为 null。 */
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
