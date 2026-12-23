package io.github.theword.queqiao.core.api;

import com.google.gson.Gson;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.WorldModel;
import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.response.Response;
import io.github.theword.queqiao.core.support.PlatformStubs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code get_world_list} / {@code get_world} 协议测试
 */
class WorldApiTest {

    static {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(WorldApiTest.class);
    private static final Gson GSON = new Gson();

    private static WorldModel overworld() {
        return new WorldModel(
                "world", "minecraft:overworld", 1000L, 2000L, false, false, "NORMAL", 2);
    }

    private static WorldModel nether() {
        return new WorldModel(
                "world_nether", "minecraft:the_nether", 300L, 600L, true, false, "HARD", 1);
    }

    private static Response dispatch(PlatformStubs.RecordingPlatformContext platform, String rawJson) {
        HandleProtocolMessage dispatcher = PlatformStubs.newDispatcher(
                LOGGER, GSON, platform, PlatformStubs.rconExecutorReturning(""));
        Response response = GSON.fromJson(dispatcher.handleHttpJson(rawJson), Response.class);
        assertNotNull(response, "分发结果不应为 null");
        return response;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> worldsOf(Response response) {
        Object data = response.getData();
        assertTrue(data instanceof List, "data 应为 JSON 数组，实际=" + data);
        return (List<Map<String, Object>>) data;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> worldOf(Response response) {
        Object data = response.getData();
        assertTrue(data instanceof Map, "data 应为 JSON 对象，实际=" + data);
        return (Map<String, Object>) data;
    }

    @Test
    @DisplayName("get_world_list 返回全部世界及统计字段（含 day_time / player_count）")
    void worldListSuccess() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.setWorlds(Arrays.asList(overworld(), nether()));

        Response response = dispatch(platform, "{\"api\":\"get_world_list\"}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        List<Map<String, Object>> worlds = worldsOf(response);
        assertEquals(2, worlds.size());
        Map<String, Object> first = worlds.get(0);
        assertEquals("world", first.get("name"));
        assertEquals("minecraft:overworld", first.get("dimension"));
        assertEquals(1000, ((Number) first.get("time")).intValue());
        assertEquals(2000, ((Number) first.get("day_time")).intValue());
        assertEquals(false, first.get("raining"));
        assertEquals(false, first.get("thundering"));
        assertEquals("NORMAL", first.get("difficulty"));
        assertEquals(2, ((Number) first.get("player_count")).intValue());
    }

    @Test
    @DisplayName("get_world_list 无世界返回空数组，且忽略 data")
    void worldListEmptyAndPayloadIgnored() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        for (String request : Arrays.asList(
                "{\"api\":\"get_world_list\"}",
                "{\"api\":\"get_world_list\",\"data\":{}}",
                "{\"api\":\"get_world_list\",\"data\":null}")) {
            Response response = dispatch(platform, request);
            assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue(), request);
            assertTrue(worldsOf(response).isEmpty(), request);
        }
    }

    @Test
    @DisplayName("平台不支持世界查询 → get_world_list / get_world 均返回 503")
    void unsupportedWorldQuery() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.setWorldsSupported(false);

        Response list = dispatch(platform, "{\"api\":\"get_world_list\"}");
        Response single = dispatch(platform, "{\"api\":\"get_world\",\"data\":{\"name\":\"world\"}}");

        assertEquals(ProtocolConstants.Status.SERVICE_UNAVAILABLE, list.getCode().intValue());
        assertEquals(ProtocolConstants.Status.SERVICE_UNAVAILABLE, single.getCode().intValue());
    }

    @Test
    @DisplayName("get_world 按名称精确查询成功")
    void getWorldSuccess() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.setWorlds(Arrays.asList(overworld(), nether()));

        Response response = dispatch(
                platform, "{\"api\":\"get_world\",\"data\":{\"name\":\"world_nether\"}}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        Map<String, Object> world = worldOf(response);
        assertEquals("world_nether", world.get("name"));
        assertEquals("HARD", world.get("difficulty"));
        assertEquals(1, ((Number) world.get("player_count")).intValue());
    }

    @Test
    @DisplayName("世界名按原始字符串精确匹配，带首尾空白的合法名称可被检索")
    void getWorldPreservesMeaningfulSpaces() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        WorldModel spaced = new WorldModel(
                " spaced world ", "minecraft:overworld", 0L, 0L, false, false, "NORMAL", 1);
        platform.setWorlds(Arrays.asList(spaced));

        Response exact = dispatch(
                platform, "{\"api\":\"get_world\",\"data\":{\"name\":\" spaced world \"}}");
        Response trimmed = dispatch(
                platform, "{\"api\":\"get_world\",\"data\":{\"name\":\"spaced world\"}}");

        assertEquals(ProtocolConstants.Status.SUCCESS, exact.getCode().intValue());
        assertEquals(" spaced world ", worldOf(exact).get("name"));
        assertEquals(ProtocolConstants.Status.NOT_FOUND, trimmed.getCode().intValue());
    }

    @Test
    @DisplayName("get_world 名称缺失/空白 → 400；世界不存在 → 404")
    void getWorldValidationAndNotFound() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.setWorlds(Arrays.asList(overworld(), nether()));

        String unicodeBlank = "{\"api\":\"get_world\",\"data\":{\"name\":\""
                + Character.toString((char) 0x3000)
                + "\"}}";
        for (String request : Arrays.asList(
                "{\"api\":\"get_world\",\"data\":{}}",
                "{\"api\":\"get_world\",\"data\":{\"name\":\"  \"}}",
                "{\"api\":\"get_world\",\"data\":{\"name\":null}}",
                unicodeBlank)) {
            Response response = dispatch(platform, request);
            assertEquals(ProtocolConstants.Status.BAD_REQUEST, response.getCode().intValue(), request);
            assertEquals(ProtocolConstants.Message.WORLD_NAME_EMPTY, response.getMessage(), request);
        }

        Response missing = dispatch(
                platform, "{\"api\":\"get_world\",\"data\":{\"name\":\"no_such_world\"}}");
        assertEquals(ProtocolConstants.Status.NOT_FOUND, missing.getCode().intValue());
        assertEquals(ProtocolConstants.Message.WORLD_NOT_FOUND, missing.getMessage());
    }

    @Test
    @DisplayName("世界名精确匹配且仅返回目标世界")
    void getWorldDoesNotMatchOtherWorld() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.setWorlds(Arrays.asList(overworld(), nether()));

        Response response = dispatch(
                platform, "{\"api\":\"get_world\",\"data\":{\"name\":\"WORLD\"}}");

        assertEquals(ProtocolConstants.Status.NOT_FOUND, response.getCode().intValue());
    }

    @Test
    @DisplayName("平台 getWorlds 返回 success(null) 时返回受控 500 而不是 NPE")
    void nullWorldsDataIsControlledError() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.setWorldsNullData(true);

        Response list = dispatch(platform, "{\"api\":\"get_world_list\"}");
        Response single = dispatch(
                platform, "{\"api\":\"get_world\",\"data\":{\"name\":\"world\"}}");

        assertEquals(ProtocolConstants.Status.INTERNAL_ERROR, list.getCode().intValue());
        assertEquals(ProtocolConstants.Status.INTERNAL_ERROR, single.getCode().intValue());
        assertEquals(ProtocolConstants.Message.INTERNAL_ERROR, list.getMessage());
        assertEquals(ProtocolConstants.Message.INTERNAL_ERROR, single.getMessage());
    }
}
