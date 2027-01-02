package io.github.theword.queqiao.core.handle;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.payload.EmptyPayload;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.PlatformResultCode;
import io.github.theword.queqiao.core.response.ProtocolError;
import io.github.theword.queqiao.core.response.Response;
import io.github.theword.queqiao.core.response.ResponseEnum;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.utils.GsonUtils;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class V2ResponseTest {
    private final Gson gson = GsonUtils.getGson();
    private final List<String> logs = new ArrayList<>();
    private boolean debug;
    private final Logger logger = new Logger() {
        public boolean isEnabled(Level level) { return level != Level.DEBUG || debug; }
        public void log(Level level, String message, Throwable cause) {
            assertNull(cause);
            logs.add(level + " " + message);
        }
    };

    private void check(String json, int code, String id) {
        Response response = gson.fromJson(json, Response.class);
        assertEquals(code, response.getCode());
        assertEquals("response", response.getPostType());
        assertEquals(code == 200 ? ResponseEnum.SUCCESS : ResponseEnum.FAILED, response.getStatus());
        assertEquals(id, response.getErrorCode());
        assertNotNull(response.getMessage());
        if (code != 200) assertNull(response.getData());
        assertFalse(json.contains("SECRET"));
    }

    @Test
    void statusFollowsCodeAndCustomErrorsRequireNamespace() {
        for (ProtocolError error : ProtocolError.values()) {
            check(gson.toJson(Response.failure(error)), error.getCode(), error.name());
        }
        assertThrows(IllegalArgumentException.class, () -> Response.failed(200, "wrong"));
        assertThrows(IllegalArgumentException.class, () -> new Response(400, ResponseEnum.SUCCESS, "", null, null));
        Response response = Response.failure(ProtocolError.PLAYER_NOT_FOUND);
        assertThrows(IllegalArgumentException.class, () -> response.setStatus(ResponseEnum.SUCCESS));
        response.setCode(200);
        assertEquals(ResponseEnum.SUCCESS, response.getStatus());
        assertNull(response.getErrorCode());
        assertThrows(IllegalArgumentException.class,
                () -> ProtocolException.custom(ProtocolError.CONFLICT, "CONFLICT", "no namespace", null));
        Response conflict = Response.failure(ProtocolException.custom(ProtocolError.CONFLICT,
                "building:CELL_BUSY", "区域繁忙", Collections.singletonMap("retry", true)));
        assertEquals(409, conflict.getCode());
        assertEquals("building:CELL_BUSY", conflict.getErrorCode());
        assertEquals(Collections.singletonMap("retry", true), conflict.getData());
        check(gson.toJson(Response.failure(ProtocolException.internalError("SECRET", "SECRET"))), 500, "INTERNAL_ERROR");
    }

    @Test
    void platformMappingDoesNotForwardPlatformDiagnostics() {
        platform(PlatformResultCode.PLAYER_NOT_FOUND, 404, "PLAYER_NOT_FOUND");
        platform(PlatformResultCode.INVALID_ARGUMENT, 400, "INVALID_ARGUMENT");
        platform(PlatformResultCode.PERMISSION_DENIED, 403, "PERMISSION_DENIED");
        platform(PlatformResultCode.CONFLICT, 409, "CONFLICT");
        platform(PlatformResultCode.FAILED, 500, "INTERNAL_ERROR");
        platform(PlatformResultCode.DISABLED, 503, "API_DISABLED");
        platform(PlatformResultCode.UNSUPPORTED, 503, "PLATFORM_UNSUPPORTED");
        platform(PlatformResultCode.UNAVAILABLE, 503, "SERVICE_UNAVAILABLE");
        assertEquals(2, logs.size());
        assertTrue(logs.get(0).startsWith("ERROR "));
        assertTrue(logs.get(1).startsWith("WARN "));
        assertFalse(logs.toString().contains("SECRET"));
    }

    private void platform(PlatformResultCode result, int code, String id) {
        Api<EmptyPayload, Void> probe = new Api<EmptyPayload, Void>(EmptyPayload.class, logger) {
            public String name() { return "test.probe"; }
            protected Void doExecute(EmptyPayload payload) throws ProtocolException {
                return requireSuccess(PlatformResult.failure(result, "SECRET"));
            }
        };
        HandleProtocolMessage handler = PlatformStubs.newDispatcher(logger, gson,
                Collections.<Api<?, ?>>singletonList(probe));
        check(handler.handleHttpJson("{\"api\":\"test.probe\"}"), code, id);
    }

    @Test
    void legacyAliasAndEchoArePreservedButOnlyCanonicalNameIsLogged() {
        HandleProtocolMessage handler = PlatformStubs.newDispatcher(logger, gson,
                PlatformStubs.recordingPlatformContext(), PlatformStubs.rconExecutorReturning(""));
        String request = "{\"api\":\"send_msg\",\"data\":{\"message\":{\"text\":\"SECRET\"}},\"echo\":\"SECRET\"}";
        JsonObject success = gson.fromJson(handler.handleHttpJson(request), JsonObject.class);
        assertEquals("send_msg", success.get("api").getAsString());
        assertEquals("SECRET", success.get("echo").getAsString());
        assertEquals(200, success.get("code").getAsInt());
        assertEquals("SUCCESS", success.get("status").getAsString());
        assertEquals("success", success.get("message").getAsString());
        assertTrue(success.get("data").isJsonNull());
        assertTrue(logs.isEmpty());
        debug = true;
        handler.handleHttpJson(request);
        assertEquals(1, logs.size());
        assertTrue(logs.get(0).startsWith("DEBUG API 请求 api=broadcast code=200"));
        assertTrue(logs.get(0).contains("耗时="));
        assertFalse(logs.get(0).contains("SECRET"));
    }

    @Test
    void invalidDataAndDisabledOperationsNeverReflectCommands() {
        HandleProtocolMessage handler = PlatformStubs.newDispatcher(logger, gson);
        check(handler.handleHttpJson("{\"api\":\"send_command\",\"data\":[\"SECRET\"]}"), 400, "INVALID_ARGUMENT");
        check(handler.handleHttpJson("{\"api\":\"get_player\",\"data\":{\"uuid\":\"SECRET\"}}"), 400, "INVALID_ARGUMENT");
        check(handler.handleHttpJson("{\"api\":\"send_command\",\"data\":{\"command\":\"SECRET\"}}"), 503, "API_DISABLED");
        check(handler.handleHttpJson("{\"api\":\"no_such_api\"}"), 404, "API_NOT_FOUND");
        check(handler.handleHttpJson("{\"broken\":SECRET"), 400, "INVALID_ARGUMENT");
        assertTrue(logs.isEmpty());
        for (RconException.Kind kind : RconException.Kind.values()) {
            handler = PlatformStubs.newDispatcher(logger, gson, PlatformStubs.noopPlatformContext(),
                    PlatformStubs.rconExecutorFailing(kind));
            String result = handler.handleHttpJson("{\"api\":\"send_rcon_command\",\"data\":{\"command\":\"SECRET\"}}");
            switch (kind) {
                case INVALID_COMMAND: check(result, 400, "INVALID_ARGUMENT"); break;
                case DISABLED: check(result, 503, "API_DISABLED"); break;
                case DISCONNECTED: check(result, 503, "SERVICE_UNAVAILABLE"); break;
                case COMMAND_FAILED: check(result, 500, "INTERNAL_ERROR"); break;
                default: fail(kind.name());
            }
        }
        assertFalse(logs.toString().contains("SECRET"));
    }
}
