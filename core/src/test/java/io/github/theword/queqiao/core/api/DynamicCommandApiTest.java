package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandService;
import io.github.theword.queqiao.core.command.dynamic.DynamicCommandStore;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.payload.BasePayload;
import io.github.theword.queqiao.core.protocol.ProtocolRequestContext;
import io.github.theword.queqiao.core.protocol.ProtocolRouter;
import io.github.theword.queqiao.core.response.Response;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.utils.GsonUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** {@code register_command} / {@code unregister_command} 协议测试 */
class DynamicCommandApiTest {

    private static final Logger LOGGER = Logger.jdk(DynamicCommandApiTest.class.getName());
    private static final Gson GSON = GsonUtils.getGson();

    @TempDir
    Path tempDir;

    private final List<DynamicCommandService> services = new ArrayList<>();

    @AfterEach
    void closeServices() {
        for (DynamicCommandService service : services) {
            service.stop();
        }
    }

    private DynamicCommandService service(PlatformStubs.RecordingPlatformContext platform) {
        DynamicCommandStore store = new DynamicCommandStore(tempDir.resolve("custom-commands.json"), GSON, LOGGER);
        DynamicCommandService service = new DynamicCommandService(LOGGER, platform, store);
        services.add(service);
        return service;
    }

    private static ProtocolRouter router(DynamicCommandService service) {
        return new ProtocolRouter(LOGGER, Arrays.<Api<?, ?>>asList(
                new RegisterCommandApi(LOGGER, service),
                new UnregisterCommandApi(LOGGER, service)));
    }

    private static Response route(ProtocolRouter router, String api, JsonObject data, String connectionId) {
        BasePayload payload = new BasePayload(api, data, "echo-1");
        return router.route(payload, new ProtocolRequestContext(connectionId));
    }

    private static JsonObject qqmsgData(String lifecycle) {
        JsonObject data = new JsonObject();
        data.addProperty("name", "qqmsg");
        data.addProperty("description", "向 QQ 群发送消息");
        data.addProperty("listed", true);
        data.addProperty("requires_permission", false);
        data.addProperty("lifecycle", lifecycle);
        JsonObject child = new JsonObject();
        child.addProperty("name", "send");
        JsonObject argument = new JsonObject();
        argument.addProperty("name", "message");
        argument.addProperty("type", "GREEDY_STRING");
        argument.addProperty("required", true);
        child.add("arguments", GSON.toJsonTree(Collections.singletonList(argument)));
        data.add("children", GSON.toJsonTree(Collections.singletonList(child)));
        return data;
    }

    @Test
    @DisplayName("注册成功 → 200，data 为命令名，并同步到平台")
    void registerSuccess() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = service(platform);
        ProtocolRouter router = router(service);

        Response response = route(router, "register_command", qqmsgData("session"), "conn-1");

        assertEquals(ProtocolConstants.Status.SUCCESS, response.getCode().intValue());
        assertEquals("qqmsg", response.getData());
        assertEquals(1, platform.getSyncedDynamicCommands().size());
    }

    @Test
    @DisplayName("非法定义 → 400")
    void invalidDefinitionReturnsBadRequest() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = service(platform);
        ProtocolRouter router = router(service);

        JsonObject data = new JsonObject();
        data.addProperty("name", "BAD NAME");
        Response response = route(router, "register_command", data, "conn-1");

        assertEquals(ProtocolConstants.Status.BAD_REQUEST, response.getCode().intValue());
        assertEquals(0, platform.getSyncedDynamicCommands().size());
    }

    @Test
    @DisplayName("保留名或跨连接冲突 → 409")
    void conflictReturnsConflict() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = service(platform);
        ProtocolRouter router = router(service);

        JsonObject reserved = new JsonObject();
        reserved.addProperty("name", "help");
        Response reservedResponse = route(router, "register_command", reserved, "conn-1");
        assertEquals(ProtocolConstants.Status.CONFLICT, reservedResponse.getCode().intValue());
        assertEquals("CONFLICT", reservedResponse.getErrorCode());

        Response first = route(router, "register_command", qqmsgData("connection"), "conn-1");
        assertEquals(ProtocolConstants.Status.SUCCESS, first.getCode().intValue());

        Response second = route(router, "register_command", qqmsgData("connection"), "conn-2");
        assertEquals(ProtocolConstants.Status.CONFLICT, second.getCode().intValue());
    }

    @Test
    @DisplayName("CONNECTION 生命周期缺少连接标识 → 400")
    void connectionLifecycleWithoutConnectionRejected() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = service(platform);
        ProtocolRouter router = router(service);

        Response response = route(router, "register_command", qqmsgData("connection"), null);
        assertEquals(ProtocolConstants.Status.BAD_REQUEST, response.getCode().intValue());
    }

    @Test
    @DisplayName("注销不存在 → 404；注销成功 → 200")
    void unregisterBehavior() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = service(platform);
        ProtocolRouter router = router(service);

        JsonObject missing = new JsonObject();
        missing.addProperty("name", "missing");
        Response missingResponse = route(router, "unregister_command", missing, "conn-1");
        assertEquals(ProtocolConstants.Status.NOT_FOUND, missingResponse.getCode().intValue());
        assertEquals("COMMAND_NOT_FOUND", missingResponse.getErrorCode());

        route(router, "register_command", qqmsgData("session"), "conn-1");
        JsonObject existing = new JsonObject();
        existing.addProperty("name", "qqmsg");
        Response ok = route(router, "unregister_command", existing, "conn-1");
        assertEquals(ProtocolConstants.Status.SUCCESS, ok.getCode().intValue());
        assertEquals("qqmsg", ok.getData());
    }

    @Test
    @DisplayName("其他连接注销 CONNECTION 命令 → 409，命令保留")
    void unregisterOtherConnectionConflict() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = service(platform);
        ProtocolRouter router = router(service);

        Response registered = route(router, "register_command", qqmsgData("connection"), "conn-1");
        assertEquals(ProtocolConstants.Status.SUCCESS, registered.getCode().intValue());

        JsonObject existing = new JsonObject();
        existing.addProperty("name", "qqmsg");
        Response conflict = route(router, "unregister_command", existing, "conn-2");
        assertEquals(ProtocolConstants.Status.CONFLICT, conflict.getCode().intValue());
        assertEquals(1, service.snapshot().size());

        Response ok = route(router, "unregister_command", existing, "conn-1");
        assertEquals(ProtocolConstants.Status.SUCCESS, ok.getCode().intValue());
        assertEquals(0, service.snapshot().size());
    }

    @Test
    void failedSyncRemainsRetryable() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.setDynamicSyncFailNext(true);
        DynamicCommandService service = service(platform);
        Response response = route(router(service), "register_command", qqmsgData("session"), "conn-1");
        assertEquals(503, response.getCode());
        assertEquals("SERVICE_UNAVAILABLE", response.getErrorCode());
        assertEquals(0, service.snapshot().size());
    }

    @Test
    @DisplayName("平台不支持 → 503，且注册表回滚")
    void unsupportedPlatformReturnsServiceUnavailable() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.setDynamicCommandsSupported(false);
        DynamicCommandService service = service(platform);
        ProtocolRouter router = router(service);

        Response response = route(router, "register_command", qqmsgData("session"), "conn-1");
        assertEquals(ProtocolConstants.Status.SERVICE_UNAVAILABLE, response.getCode().intValue());
        assertEquals("PLATFORM_UNSUPPORTED", response.getErrorCode());
        assertEquals(0, service.snapshot().size());
    }

}
