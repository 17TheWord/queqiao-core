package io.github.theword.queqiao.core.api;

import com.google.gson.Gson;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.handle.HandleProtocolMessage;
import io.github.theword.queqiao.core.platform.PlatformResultCode;
import io.github.theword.queqiao.core.response.Response;
import io.github.theword.queqiao.core.support.PlatformStubs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code send_command} 协议测试
 *
 * <p>锁定：默认关闭 → 503；开启但 access_token 为空 → 503；开启且配置 token 后规范化命令并委托平台；
 * 空命令 400；平台 UNSUPPORTED → 503 / FAILED → 500；成功不返回执行输出；配置实时生效与替换生效。
 */
class SendCommandApiTest {

    static {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(SendCommandApiTest.class);
    private static final Gson GSON = new Gson();

    private static Config defaultConfig() {
        return PlatformStubs.defaultConfig();
    }

    private static Config enabledConfig() {
        Config config = defaultConfig();
        config.set(ConfigKeys.Command.ENABLE, true);
        config.set(ConfigKeys.ACCESS_TOKEN, "test-token");
        return config;
    }

    private static HandleProtocolMessage newDispatcher(
            PlatformStubs.RecordingPlatformContext platform, Config config) {
        return PlatformStubs.newDispatcher(
                LOGGER, GSON, platform, PlatformStubs.rconExecutorReturning(""), config);
    }

    private static Response dispatch(HandleProtocolMessage dispatcher, String rawJson) {
        Response response = GSON.fromJson(dispatcher.handleHttpJson(rawJson), Response.class);
        assertNotNull(response, "分发结果不应为 null");
        return response;
    }

    private static Response dispatch(
            PlatformStubs.RecordingPlatformContext platform, Config config, String rawJson) {
        return dispatch(newDispatcher(platform, config), rawJson);
    }

    @Test
    @DisplayName("command.enable 默认 false → 503；缺 data 仍是协议解析 400")
    void disabledByDefaultReturnsServiceUnavailable() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        Config config = defaultConfig();

        Response withCommand = dispatch(platform, config, "{\"api\":\"send_command\",\"data\":{\"command\":\"say hi\"}}");
        Response emptyData = dispatch(platform, config, "{\"api\":\"send_command\",\"data\":{}}");
        Response missingData = dispatch(platform, config, "{\"api\":\"send_command\"}");

        assertEquals(ProtocolConstants.Status.SERVICE_UNAVAILABLE, withCommand.getCode().intValue());
        assertEquals(ProtocolConstants.Status.SERVICE_UNAVAILABLE, emptyData.getCode().intValue());
        assertEquals(ProtocolConstants.Status.BAD_REQUEST, missingData.getCode().intValue());
        assertTrue(platform.getExecutedCommands().isEmpty(), "未启用时不得触碰平台");
    }

    @Test
    @DisplayName("默认配置（回环 127.0.0.1、无 token）开启 command.enable 后可直接使用")
    void enabledOnLoopbackWithoutTokenIsAllowed() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        Config config = defaultConfig();
        config.set(ConfigKeys.Command.ENABLE, true);

        assertEquals("127.0.0.1", config.get(ConfigKeys.WebSocket.HOST));
        assertEquals("", config.get(ConfigKeys.ACCESS_TOKEN));
        Response response = dispatch(
                platform,
                config,
                "{\"api\":\"send_command\",\"data\":{\"command\":\"say hi\"}}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        assertEquals(Collections.singletonList("say hi"), platform.getExecutedCommands());
    }

    @Test
    @DisplayName("非回环监听 + 空 access_token → 503 且不调用平台")
    void exposedWithoutAccessTokenIsRejected() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        Config config = defaultConfig();
        config.set(ConfigKeys.Command.ENABLE, true);
        config.set(ConfigKeys.WebSocket.HOST, "0.0.0.0");

        Response response = dispatch(
                platform,
                config,
                "{\"api\":\"send_command\",\"data\":{\"command\":\"say hi\"}}");

        assertEquals(ProtocolConstants.Status.SERVICE_UNAVAILABLE, response.getCode().intValue());
        assertEquals(ProtocolConstants.Message.SEND_COMMAND_REQUIRES_TOKEN, response.getMessage());
        assertTrue(platform.getExecutedCommands().isEmpty(), "缺少 token 时不得触碰平台");
    }

    @Test
    @DisplayName("仅反向连接（websocket_server.enable=false）且无 token 时允许执行")
    void reverseOnlyWithoutTokenIsAllowed() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        Config config = defaultConfig();
        config.set(ConfigKeys.Command.ENABLE, true);
        config.set(ConfigKeys.WebSocket.ENABLE, false);
        config.set(ConfigKeys.WebSocket.HOST, "0.0.0.0");

        Response response = dispatch(
                platform,
                config,
                "{\"api\":\"send_command\",\"data\":{\"command\":\"say hi\"}}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        assertEquals(Collections.singletonList("say hi"), platform.getExecutedCommands());
    }

    @Test
    @DisplayName("开启且配置 token 后执行命令成功 → 200；命令去空白与前导 /，响应不返回输出")
    void enabledCommandIsNormalizedAndSubmitted() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(
                platform,
                enabledConfig(),
                "{\"api\":\"send_command\",\"data\":{\"command\":\"  /say hello  \"}}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        assertEquals(Collections.singletonList("say hello"), platform.getExecutedCommands());
        assertNull(response.getData(), "send_command 不返回命令输出");
    }

    @Test
    @DisplayName("不带前导 / 的命令保持原样提交")
    void commandWithoutSlashIsPassedThrough() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();

        Response response = dispatch(
                platform,
                enabledConfig(),
                "{\"api\":\"send_command\",\"data\":{\"command\":\"whitelist add Steve\"}}");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        assertEquals(Collections.singletonList("whitelist add Steve"), platform.getExecutedCommands());
    }

    @Test
    @DisplayName("空命令 / 纯空白 / 仅前导斜杠 → 400，且不调用平台")
    void emptyCommandIsRejected() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        Config config = enabledConfig();
        List<String> bodies = java.util.Arrays.asList(
                "{\"api\":\"send_command\",\"data\":{}}",
                "{\"api\":\"send_command\",\"data\":{\"command\":null}}",
                "{\"api\":\"send_command\",\"data\":{\"command\":\"   \"}}",
                "{\"api\":\"send_command\",\"data\":{\"command\":\" / \"}}");

        for (String body : bodies) {
            Response response = dispatch(platform, config, body);
            assertEquals(ProtocolConstants.Status.BAD_REQUEST, response.getCode().intValue(), body);
            assertEquals(ProtocolConstants.Message.COMMAND_EMPTY, response.getMessage(), body);
        }
        assertTrue(platform.getExecutedCommands().isEmpty());
    }

    @Test
    @DisplayName("平台不支持控制台命令 → 503")
    void unsupportedPlatformReturnsServiceUnavailable() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.setCommandSupported(false);

        Response response = dispatch(
                platform,
                enabledConfig(),
                "{\"api\":\"send_command\",\"data\":{\"command\":\"say hi\"}}");

        assertEquals(ProtocolConstants.Status.SERVICE_UNAVAILABLE, response.getCode().intValue());
        assertTrue(platform.getExecutedCommands().isEmpty());
    }

    @Test
    @DisplayName("平台执行失败 → 500；参数非法 → 400")
    void platformFailureMapping() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        Config config = enabledConfig();
        String body = "{\"api\":\"send_command\",\"data\":{\"command\":\"say hi\"}}";

        platform.failCommandWith(PlatformResultCode.FAILED);
        Response failed = dispatch(platform, config, body);
        assertEquals(ProtocolConstants.Status.INTERNAL_ERROR, failed.getCode().intValue());

        platform.failCommandWith(PlatformResultCode.INVALID_ARGUMENT);
        Response invalid = dispatch(platform, config, body);
        assertEquals(ProtocolConstants.Status.BAD_REQUEST, invalid.getCode().intValue());
    }

    @Test
    @DisplayName("同一 dispatcher 上切换配置实时生效（不是构造期快照）")
    void configIsReadPerRequest() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        Config config = defaultConfig();
        config.set(ConfigKeys.WebSocket.HOST, "0.0.0.0");
        HandleProtocolMessage dispatcher = newDispatcher(platform, config);
        String body = "{\"api\":\"send_command\",\"data\":{\"command\":\"say hi\"}}";

        assertEquals(
                ProtocolConstants.Status.SERVICE_UNAVAILABLE,
                dispatch(dispatcher, body).getCode().intValue());

        config.set(ConfigKeys.Command.ENABLE, true);
        config.set(ConfigKeys.ACCESS_TOKEN, "test-token");
        assertEquals(
                ProtocolConstants.Status.SUCCESS,
                dispatch(dispatcher, body).getCode().intValue());

        config.set(ConfigKeys.ACCESS_TOKEN, "");
        assertEquals(
                ProtocolConstants.Status.SERVICE_UNAVAILABLE,
                dispatch(dispatcher, body).getCode().intValue());

        config.set(ConfigKeys.ACCESS_TOKEN, "test-token");
        config.set(ConfigKeys.Command.ENABLE, false);
        assertEquals(
                ProtocolConstants.Status.SERVICE_UNAVAILABLE,
                dispatch(dispatcher, body).getCode().intValue());
        assertEquals(Collections.singletonList("say hi"), platform.getExecutedCommands());
    }

    @Test
    @DisplayName("运行时替换 Config 实例后，通过 Supplier 接入的 SendCommandApi 读取新配置")
    void configReplacementIsHonoredWithSupplier() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        AtomicReference<Config> current = new AtomicReference<>(defaultConfig());
        SendCommandApi api = new SendCommandApi(LOGGER, platform, current::get);
        HandleProtocolMessage dispatcher = PlatformStubs.newDispatcher(
                LOGGER, GSON, Collections.<Api<?, ?>>singletonList(api));
        String body = "{\"api\":\"send_command\",\"data\":{\"command\":\"say hi\"}}";

        assertEquals(
                ProtocolConstants.Status.SERVICE_UNAVAILABLE,
                dispatch(dispatcher, body).getCode().intValue());

        current.set(enabledConfig());
        assertEquals(
                ProtocolConstants.Status.SUCCESS,
                dispatch(dispatcher, body).getCode().intValue());
        assertEquals(Collections.singletonList("say hi"), platform.getExecutedCommands());
    }
}
