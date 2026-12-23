package io.github.theword.queqiao.core.protocol.handler.status;

import com.google.gson.annotations.SerializedName;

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

    public ServerStatusResponse(
            String serverType,
            String serverVersion,
            ServerListPingResult serverListPing,
            CpuInformation cpuInformation,
            MemoryInformation memoryInformation) {
        this(System.currentTimeMillis(), serverType, serverVersion, serverListPing, cpuInformation, memoryInformation);
    }

    ServerStatusResponse(
            long timestamp,
            String serverType,
            String serverVersion,
            ServerListPingResult serverListPing,
            CpuInformation cpuInformation,
            MemoryInformation memoryInformation) {
        this.timestamp = timestamp;
        this.serverType = serverType;
        this.serverVersion = serverVersion;
        this.serverListPing = serverListPing;
        this.cpuInformation = cpuInformation;
        this.memoryInformation = memoryInformation;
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
}
