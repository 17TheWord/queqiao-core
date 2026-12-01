package io.github.theword.queqiao.core.api;

import java.util.Map;
import java.util.UUID;

import com.google.gson.Gson;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.platform.TestPlayer;
import io.github.theword.queqiao.core.response.Response;
import io.github.theword.queqiao.core.support.PlatformStubs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code get_player} 协议测试
 *
 * <p>锁定三件事：
 * <ul>
 *     <li>查找规则与 {@code send_private_msg} 一致：UUID 优先，昵称 trim 后判空</li>
 *     <li>参数缺失 → <b>400</b>，玩家不在线 → <b>404</b>（不是基类默认的 500）</li>
 *     <li>成功响应就是完整的 {@code PlayerModel} 形状，与事件推送保持同一套字段</li>
 * </ul>
 */
class GetPlayerApiTest {

    static {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(GetPlayerApiTest.class);
    private static final Gson GSON = new Gson();

    private static Response dispatch(PlatformStubs.RecordingPlatformContext platform, String rawJson) {
        HandleProtocolMessage dispatcher = PlatformStubs.newDispatcher(
                LOGGER, GSON, platform, PlatformStubs.rconExecutorReturning(""));
        Response response = GSON.fromJson(dispatcher.handleHttpJson(rawJson), Response.class);
        assertNotNull(response, "分发结果不应为 null");
        return response;
    }

    /**
     * 测试桩默认在线玩家中的 {@code Steve}
     */
    private static TestPlayer steve(PlatformStubs.RecordingPlatformContext platform) {
        for (TestPlayer player : platform.getPlayers()) {
            if ("Steve".equals(player.getName())) {
                return player;
            }
        }
        throw new AssertionError("测试桩应包含在线玩家 Steve");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(Response response) {
        Object data = response.getData();
        assertTrue(data instanceof Map, "data 应为 JSON 对象，实际=" + data);
        return (Map<String, Object>) data;
    }

    // ------------------------------------------------------------------
    // 成功路径
    // ------------------------------------------------------------------

    @Test
    @DisplayName("按昵称查询在线玩家 → 200 + 玩家快照")
    void findByNickname() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(platform, "{\"api\":\"get_player\",\"data\":{\"nickname\":\"Steve\"}}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        assertEquals("Steve", dataOf(response).get("nickname"));
        assertEquals(steve(platform).getUuid().toString(), dataOf(response).get("uuid"));
        assertTrue(
                dataOf(response).containsKey("address"),
                "单查返回完整快照（含 address），与 get_player_list 的精简模型形成对照");
    }

    @Test
    @DisplayName("按 UUID 查询在线玩家 → 200 + 玩家快照")
    void findByUuid() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        UUID uuid = steve(platform).getUuid();

        Response response = dispatch(
                platform, "{\"api\":\"get_player\",\"data\":{\"uuid\":\"" + uuid + "\"}}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        assertEquals("Steve", dataOf(response).get("nickname"));
    }

    @Test
    @DisplayName("昵称与 UUID 同时提供 → UUID 优先（昵称不参与匹配）")
    void uuidTakesPrecedence() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        UUID uuid = steve(platform).getUuid();

        Response response = dispatch(
                platform,
                "{\"api\":\"get_player\",\"data\":{\"nickname\":\"Nobody\",\"uuid\":\"" + uuid + "\"}}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        assertEquals("Steve", dataOf(response).get("nickname"), "给了 UUID 时昵称不应参与匹配");
    }

    @Test
    @DisplayName("昵称前后空白会被 trim")
    void nicknameIsTrimmed() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(platform, "{\"api\":\"get_player\",\"data\":{\"nickname\":\"  Steve  \"}}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        assertEquals("Steve", dataOf(response).get("nickname"));
    }

    // ------------------------------------------------------------------
    // 参数校验
    // ------------------------------------------------------------------

    @Test
    @DisplayName("昵称与 UUID 都未提供 → 400")
    void missingBothIsBadRequest() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(platform, "{\"api\":\"get_player\",\"data\":{}}");

        assertEquals(ProtocolConstants.Status.BAD_REQUEST, response.getCode().intValue());
        assertEquals(ProtocolConstants.Message.PLAYER_QUERY_EMPTY, response.getMessage());
    }

    @Test
    @DisplayName("纯空白昵称视为未提供 → 400")
    void blankNicknameIsBadRequest() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(platform, "{\"api\":\"get_player\",\"data\":{\"nickname\":\"   \"}}");

        assertEquals(ProtocolConstants.Status.BAD_REQUEST, response.getCode().intValue());
        assertEquals(ProtocolConstants.Message.PLAYER_QUERY_EMPTY, response.getMessage());
    }

    @Test
    @DisplayName("负载缺失（data 为 null）→ 400")
    void nullDataIsBadRequest() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(platform, "{\"api\":\"get_player\"}");

        assertEquals(ProtocolConstants.Status.BAD_REQUEST, response.getCode().intValue());
    }

    // ------------------------------------------------------------------
    // 玩家不存在：404 而不是 500
    // ------------------------------------------------------------------

    @Test
    @DisplayName("玩家不在线 → 404（不是基类默认的 500）")
    void playerNotFoundIs404() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(platform, "{\"api\":\"get_player\",\"data\":{\"nickname\":\"Nobody\"}}");

        assertEquals(
                ProtocolConstants.Status.NOT_FOUND,
                response.getCode().intValue(),
                "目标玩家不存在是请求合法但目标缺失，必须是 404");
        assertEquals("Target player not found.", response.getMessage());
        assertNull(response.getData(), "未找到时不应返回任何玩家快照");
    }

    @Test
    @DisplayName("UUID 未命中任何在线玩家 → 404")
    void unknownUuidIs404() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(
                platform,
                "{\"api\":\"get_player\",\"data\":{\"uuid\":\"" + UUID.randomUUID() + "\"}}");

        assertEquals(ProtocolConstants.Status.NOT_FOUND, response.getCode().intValue());
    }
}
