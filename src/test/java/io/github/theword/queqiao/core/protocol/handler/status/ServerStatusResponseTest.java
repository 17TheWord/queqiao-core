package io.github.theword.queqiao.core.protocol.handler.status;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.theword.queqiao.core.api.GetStatusApi;
import io.github.theword.queqiao.core.event.model.ServerPerformance;
import io.github.theword.queqiao.core.event.model.TpsInformation;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.PlatformResultCode;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.utils.GsonUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ServerStatusResponse} 协议形状测试
 *
 * <p>锁定：Java 侧由 Map 改为类型化实体后，{@code get_status} 的 JSON 字段名、嵌套结构、
 * 动态 ping 字段扁平合并以及 {@code serializeNulls} 行为均保持不变。
 */
class ServerStatusResponseTest {

    static {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(ServerStatusResponseTest.class);

    private static Set<String> keysOf(JsonObject object) {
        Set<String> keys = new HashSet<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            keys.add(entry.getKey());
        }
        return keys;
    }

    private static JsonObject parse(JsonElement element) {
        return new JsonParser().parse(element.toString()).getAsJsonObject();
    }

    private static ServerStatusResponse sampleResponse() {
        Map<String, Object> players = new LinkedHashMap<>();
        players.put("max", 20);
        players.put("online", 3);
        players.put("sample", new ArrayList<>());

        Map<String, Object> rawPing = new LinkedHashMap<>();
        rawPing.put("version", "1.20.4");
        rawPing.put("players", players);
        rawPing.put("description", "QueQiao Test");
        rawPing.put("favicon", "data:image/png;base64,AAAA");

        ServerListPingResult ping = ServerListPingResult.of(
                true,
                "127.0.0.1",
                25565,
                "ok",
                null,
                MinecraftPingResponse.fromRawData(rawPing));

        return new ServerStatusResponse(
                123456789L,
                "paper",
                "1.20.4",
                ping,
                new CpuInformation(8, 1.25D, 12.5D, 3.75D),
                new MemoryInformation(
                        new MemoryInformation.PhysicalMemory(16L, 4L, 12L, 75.0D),
                        new MemoryInformation.JvmMemory(1024L, 256L, 2048L, 768L, 37.5D)),
                new TpsInformation(19.95D, 20.0D, 19.8D),
                12.5D);
    }

    @Test
    @DisplayName("JSON 形状与旧 Map 实现一致：顶层字段、CPU、内存、动态 ping 字段")
    void serializesProtocolShape() {
        JsonObject json = parse(GsonUtils.getGson().toJsonTree(sampleResponse()));

        assertEquals(
                new HashSet<>(Arrays.asList(
                        "timestamp",
                        "server_type",
                        "server_version",
                        "server_list_ping",
                        "cpu_information",
                        "memory_information",
                        "tps",
                        "mspt")),
                keysOf(json));
        assertEquals(123456789L, json.get("timestamp").getAsLong());
        assertEquals("paper", json.get("server_type").getAsString());
        assertEquals("1.20.4", json.get("server_version").getAsString());

        JsonObject ping = json.getAsJsonObject("server_list_ping");
        assertEquals(
                new HashSet<>(Arrays.asList(
                        "available",
                        "host",
                        "port",
                        "reason",
                        "error",
                        "version",
                        "players",
                        "description",
                        "favicon")),
                keysOf(ping));
        assertTrue(ping.get("available").getAsBoolean());
        assertEquals("127.0.0.1", ping.get("host").getAsString());
        assertEquals(25565, ping.get("port").getAsInt());
        assertEquals("ok", ping.get("reason").getAsString());
        assertTrue(ping.get("error").isJsonNull());
        assertEquals("1.20.4", ping.get("version").getAsString());
        assertEquals(3, ping.getAsJsonObject("players").get("online").getAsInt());
        assertEquals("QueQiao Test", ping.get("description").getAsString());
        assertEquals("data:image/png;base64,AAAA", ping.get("favicon").getAsString());

        JsonObject cpu = json.getAsJsonObject("cpu_information");
        assertEquals(
                new HashSet<>(Arrays.asList("cpu_cores", "load_average", "system_load", "process_load")),
                keysOf(cpu));
        assertEquals(8, cpu.get("cpu_cores").getAsInt());
        assertEquals(1.25D, cpu.get("load_average").getAsDouble(), 0.0001D);
        assertEquals(12.5D, cpu.get("system_load").getAsDouble(), 0.0001D);
        assertEquals(3.75D, cpu.get("process_load").getAsDouble(), 0.0001D);

        JsonObject memory = json.getAsJsonObject("memory_information");
        assertEquals(new HashSet<>(Arrays.asList("physical_memory", "jvm_memory")), keysOf(memory));
        JsonObject physical = memory.getAsJsonObject("physical_memory");
        assertEquals(new HashSet<>(Arrays.asList("total", "free", "used", "percentage")), keysOf(physical));
        assertFalse(physical.has("max"), "物理内存不应出现 max 字段");
        assertEquals(16L, physical.get("total").getAsLong());
        assertEquals(75.0D, physical.get("percentage").getAsDouble(), 0.0001D);
        JsonObject jvm = memory.getAsJsonObject("jvm_memory");
        assertEquals(
                new HashSet<>(Arrays.asList("total", "free", "max", "used", "percentage")),
                keysOf(jvm));
        assertEquals(2048L, jvm.get("max").getAsLong());
        assertEquals(37.5D, jvm.get("percentage").getAsDouble(), 0.0001D);

        JsonObject tps = json.getAsJsonObject("tps");
        assertEquals(new HashSet<>(Arrays.asList("1m", "5m", "15m")), keysOf(tps));
        assertEquals(19.95D, tps.get("1m").getAsDouble(), 0.0001D);
        assertEquals(20.0D, tps.get("5m").getAsDouble(), 0.0001D);
        assertEquals(19.8D, tps.get("15m").getAsDouble(), 0.0001D);
        assertEquals(12.5D, json.get("mspt").getAsDouble(), 0.0001D);
    }

    @Test
    @DisplayName("无 ping 响应时固定字段仍完整，并遵循 serializeNulls 语义")
    void pingFixedFieldsRespectSerializeNulls() {
        ServerListPingResult ping = ServerListPingResult.of(
                false, "127.0.0.1", 25565, "not_configured", null, null);
        ServerStatusResponse response = new ServerStatusResponse(
                1L, null, null, ping, null, null, null, null);

        JsonObject withNulls = parse(GsonUtils.getGson().toJsonTree(response));
        assertEquals(
                new HashSet<>(Arrays.asList(
                        "timestamp",
                        "server_type",
                        "server_version",
                        "server_list_ping",
                        "cpu_information",
                        "memory_information",
                        "tps",
                        "mspt")),
                keysOf(withNulls));
        assertTrue(withNulls.get("server_type").isJsonNull());
        assertTrue(withNulls.get("server_version").isJsonNull());
        assertTrue(withNulls.get("cpu_information").isJsonNull());
        assertTrue(withNulls.get("memory_information").isJsonNull());
        assertTrue(withNulls.get("tps").isJsonNull());
        assertTrue(withNulls.get("mspt").isJsonNull());

        JsonObject pingWithNulls = withNulls.getAsJsonObject("server_list_ping");
        assertEquals(
                new HashSet<>(Arrays.asList("available", "host", "port", "reason", "error")),
                keysOf(pingWithNulls));
        assertFalse(pingWithNulls.get("available").getAsBoolean());
        assertEquals("not_configured", pingWithNulls.get("reason").getAsString());
        assertTrue(pingWithNulls.get("error").isJsonNull());

        JsonObject withoutNulls = parse(new Gson().toJsonTree(response));
        assertFalse(withoutNulls.has("server_type"), "serializeNulls=false 时应省略 null 字段");
        assertFalse(withoutNulls.has("tps"), "serializeNulls=false 时应省略 null 的 tps");
        assertFalse(withoutNulls.has("mspt"), "serializeNulls=false 时应省略 null 的 mspt");
        JsonObject pingWithoutNulls = withoutNulls.getAsJsonObject("server_list_ping");
        assertFalse(pingWithoutNulls.has("error"), "serializeNulls=false 时应省略 null 的 error");
        assertEquals("not_configured", pingWithoutNulls.get("reason").getAsString());
    }

    @Test
    @DisplayName("GetStatusApi 返回类型化模型而不是 Map")
    void getStatusApiReturnsTypedResponse() throws Exception {
        GetStatusApi api = new GetStatusApi(LOGGER, new ServerStatusCollector(null, null, LOGGER));

        ServerStatusResponse response = api.execute(null);

        assertNotNull(response);
        assertTrue(response.getTimestamp() > 0L);
        assertNotNull(response.getServerListPing());
        assertNotNull(response.getCpuInformation());
        assertNotNull(response.getMemoryInformation());
        assertNull(response.getTps(), "未提供性能数据时 tps 应为 null");
        assertNull(response.getMspt(), "未提供性能数据时 mspt 应为 null");
    }

    @Test
    @DisplayName("ServerStatusCollector 通过性能提供者填充 tps / mspt")
    void collectorFillsPerformanceFromSupplier() {
        ServerStatusCollector collector = new ServerStatusCollector(
                () -> "paper",
                () -> "1.20.4",
                () -> new ServerPerformance(new TpsInformation(19.9D, 20.0D, 19.7D), 10.5D),
                LOGGER);

        ServerStatusResponse response = collector.collectStatusSnapshot();

        assertEquals("paper", response.getServerType());
        assertEquals("1.20.4", response.getServerVersion());
        assertNotNull(response.getTps());
        assertEquals(19.9D, response.getTps().getOneMinute(), 0.0001D);
        assertEquals(20.0D, response.getTps().getFiveMinutes(), 0.0001D);
        assertEquals(19.7D, response.getTps().getFifteenMinutes(), 0.0001D);
        assertEquals(10.5D, response.getMspt(), 0.0001D);
    }

    @Test
    @DisplayName("ServerStatusCollector 性能提供者返回 null 时 tps / mspt 为 null")
    void collectorLeavesPerformanceNullWhenSupplierReturnsNull() {
        ServerStatusCollector collector = new ServerStatusCollector(
                () -> "velocity",
                () -> "3.4.0",
                () -> null,
                LOGGER);

        ServerStatusResponse response = collector.collectStatusSnapshot();

        assertEquals("velocity", response.getServerType());
        assertNull(response.getTps());
        assertNull(response.getMspt());
    }

    @Test
    @DisplayName("平台未覆盖 getServerPerformance 时默认返回 UNSUPPORTED")
    void defaultPlatformPerformanceIsUnsupported() {
        PlatformResult<ServerPerformance> result =
                PlatformStubs.noopPlatformContext().getServerPerformance();

        assertFalse(result.isSuccess());
        assertEquals(PlatformResultCode.UNSUPPORTED, result.getCode());
    }
}
