package io.github.theword.queqiao.core.protocol.handler.status;

import com.google.gson.annotations.SerializedName;
import io.github.theword.queqiao.core.event.model.TpsInformation;

/**
 * {@code get_status} 响应数据模型
 *
 * <p>替换旧的 {@code Map<String, Object>} 形状，字段名与协议 JSON 保持一致。
 * 实例不可变，可作为缓存快照在多个请求之间安全共享。
 */
public final class ServerStatusResponse {

    private final long timestamp;

    @SerializedName("server_type")
    private final String serverType;

    @SerializedName("server_version")
    private final String serverVersion;

    @SerializedName("server_list_ping")
    private final ServerListPingResult serverListPing;

    @SerializedName("cpu_information")
    private final CpuInformation cpuInformation;

    @SerializedName("memory_information")
    private final MemoryInformation memoryInformation;

    @SerializedName("tps")
    private final TpsInformation tps;

    @SerializedName("mspt")
    private final Double mspt;

    public ServerStatusResponse(
            String serverType,
            String serverVersion,
            ServerListPingResult serverListPing,
            CpuInformation cpuInformation,
            MemoryInformation memoryInformation) {
        this(serverType, serverVersion, serverListPing, cpuInformation, memoryInformation, null, null);
    }

    public ServerStatusResponse(
            String serverType,
            String serverVersion,
            ServerListPingResult serverListPing,
            CpuInformation cpuInformation,
            MemoryInformation memoryInformation,
            TpsInformation tps,
            Double mspt) {
        this(System.currentTimeMillis(), serverType, serverVersion, serverListPing,
                cpuInformation, memoryInformation, tps, mspt);
    }

    ServerStatusResponse(
            long timestamp,
            String serverType,
            String serverVersion,
            ServerListPingResult serverListPing,
            CpuInformation cpuInformation,
            MemoryInformation memoryInformation,
            TpsInformation tps,
            Double mspt) {
        this.timestamp = timestamp;
        this.serverType = serverType;
        this.serverVersion = serverVersion;
        this.serverListPing = serverListPing;
        this.cpuInformation = cpuInformation;
        this.memoryInformation = memoryInformation;
        this.tps = tps;
        this.mspt = mspt;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public String getServerType() {
        return serverType;
    }

    public String getServerVersion() {
        return serverVersion;
    }

    public ServerListPingResult getServerListPing() {
        return serverListPing;
    }

    public CpuInformation getCpuInformation() {
        return cpuInformation;
    }

    public MemoryInformation getMemoryInformation() {
        return memoryInformation;
    }

    public TpsInformation getTps() {
        return tps;
    }

    public Double getMspt() {
        return mspt;
    }
}
