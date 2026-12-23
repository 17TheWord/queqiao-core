package io.github.theword.queqiao.core.protocol.handler.status;

import com.google.gson.annotations.SerializedName;

/**
 * CPU 信息模型（{@code get_status} 响应中的 {@code cpu_information}）
 *
 * <p>字段与协议 JSON 一一对应；无法采集的指标保留 {@code -1}，与既有协议语义一致。
 */
public final class CpuInformation {

    @SerializedName("cpu_cores")
    private final int cpuCores;

    @SerializedName("load_average")
    private final double loadAverage;

    @SerializedName("system_load")
    private final double systemLoad;

    @SerializedName("process_load")
    private final double processLoad;

    public CpuInformation(int cpuCores, double loadAverage, double systemLoad, double processLoad) {
        this.cpuCores = cpuCores;
        this.loadAverage = loadAverage;
        this.systemLoad = systemLoad;
        this.processLoad = processLoad;
    }

    public int getCpuCores() {
        return cpuCores;
    }

    public double getLoadAverage() {
        return loadAverage;
    }

    public double getSystemLoad() {
        return systemLoad;
    }

    public double getProcessLoad() {
        return processLoad;
    }
}
