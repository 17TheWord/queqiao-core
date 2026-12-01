package io.github.theword.queqiao.core.api;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.Gson;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.response.Response;
import io.github.theword.queqiao.core.support.PlatformStubs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code get_player_list} 协议测试
 *
 * <p>除常规成功/边界路径外，重点锁定<b>精简模型这条分界</b>：
 * 列表元素只允许出现 {@code nickname} 与 {@code uuid}，不得携带
 * {@code address} / {@code is_op} 等完整快照字段。
 * 测试桩的 {@code getPlayerModel} 刻意填了 {@code address}，
 * 因此若实现改回复用 {@code PlayerModel}，本测试会失败。
 */
class GetPlayerListApiTest {

    static {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(GetPlayerListApiTest.class);
    private static final Gson GSON = new Gson();

    private static Response dispatch(PlatformStubs.RecordingPlatformContext platform, String rawJson) {
        HandleProtocolMessage dispatcher = PlatformStubs.newDispatcher(
                LOGGER, GSON, platform, PlatformStubs.rconExecutorReturning(""));
        Response response = GSON.fromJson(dispatcher.handleHttpJson(rawJson), Response.class);
        assertNotNull(response, "分发结果不应为 null");
        return response;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> playersOf(Response response) {
        Object data = response.getData();
        assertTrue(data instanceof List, "data 应为 JSON 数组，实际=" + data);
        return (List<Map<String, Object>>) data;
    }

    // ------------------------------------------------------------------
    // 成功路径
    // ------------------------------------------------------------------

    @Test
    @DisplayName("返回全部在线玩家 → 200 + 摘要数组")
    void returnsAllOnlinePlayers() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(platform, "{\"api\":\"get_player_list\"}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        List<Map<String, Object>> players = playersOf(response);
        assertEquals(3, players.size(), "测试桩默认有 3 名在线玩家");

        Set<Object> nicknames = new HashSet<>();
        for (Map<String, Object> player : players) {
            nicknames.add(player.get("nickname"));
        }
        assertEquals(
                new HashSet<Object>(Arrays.asList("Player1", "Player2", "Steve")),
                nicknames);
    }

    @Test
    @DisplayName("列表元素只有 nickname 与 uuid，不含 address / is_op 等完整快照字段")
    void summaryModelCarriesOnlyIdentityFields() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(platform, "{\"api\":\"get_player_list\"}");

        List<Map<String, Object>> players = playersOf(response);
        assertFalse(players.isEmpty(), "前置条件：应有在线玩家");

        for (Map<String, Object> player : players) {
            assertEquals(
                    new HashSet<Object>(Arrays.asList("nickname", "uuid")),
                    player.keySet(),
                    "列表元素只应含身份字段，实际=" + player.keySet());
            assertFalse(player.containsKey("address"), "列表不得下发玩家 IP");
            assertFalse(player.containsKey("is_op"), "列表不得下发 OP 状态");
        }
    }

    @Test
    @DisplayName("没有在线玩家 → 200 + 空数组（不是 null，也不是 404）")
    void emptyListWhenNoPlayersOnline() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.clearPlayers();

        Response response = dispatch(platform, "{\"api\":\"get_player_list\"}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        assertTrue(playersOf(response).isEmpty(), "无在线玩家时应返回空数组");
    }

    // ------------------------------------------------------------------
    // 负载：与 get_status 一致，data 被忽略
    // ------------------------------------------------------------------

    @Test
    @DisplayName("data 为对象 / null / 缺失都不影响结果")
    void payloadIsIgnored() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        List<String> requests = new ArrayList<>(Arrays.asList(
                "{\"api\":\"get_player_list\"}",
                "{\"api\":\"get_player_list\",\"data\":{}}",
                "{\"api\":\"get_player_list\",\"data\":null}"));

        for (String request : requests) {
            Response response = dispatch(platform, request);
            assertEquals(
                    ProtocolConstants.Status.SUCCESS,
                    response.getCode().intValue(),
                    "无负载接口应忽略 data，请求=" + request);
            assertEquals(3, playersOf(response).size(), "请求=" + request);
        }
    }

    @Test
    @DisplayName("echo 原样回传")
    void echoIsPreserved() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(platform, "{\"api\":\"get_player_list\",\"echo\":\"abc\"}");

        assertEquals("abc", response.getEcho());
    }
}
