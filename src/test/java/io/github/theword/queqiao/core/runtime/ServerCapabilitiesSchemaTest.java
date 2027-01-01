package io.github.theword.queqiao.core.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import io.github.theword.queqiao.core.platform.QueQiaoVersionProvider;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.utils.GsonUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerCapabilitiesSchemaTest {
    private static JsonSchema schema;

    @BeforeAll
    static void loadSchema() throws IOException {
        String path = "/META-INF/io.github.17theword.queqiao/core/server-capabilities-v1.schema.json";
        try (InputStream input = ServerCapabilitiesSchemaTest.class.getResourceAsStream(path)) {
            assertNotNull(input);
            schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(input);
        }
    }

    private static ObjectNode notice() throws IOException {
        return notice(null);
    }

    private static ObjectNode notice(QueQiaoVersionProvider provider) throws IOException {
        QueQiaoRuntime runtime = QueQiaoRuntime.create(PlatformStubs.noopPlatformContext());
        ServerCapabilitiesEvent event = new ServerCapabilitiesEvent(runtime.capabilities(), provider);
        event.fillServerContext("demo", null, "test");
        // 先用生产 Gson 生成线上文本，Jackson 仅作为 Schema 校验器的输入。
        return (ObjectNode) new ObjectMapper().readTree(GsonUtils.getGson().toJson(event));
    }

    private static ObjectNode firstApi(ObjectNode event) {
        return (ObjectNode) event.get("apis").get(0);
    }

    private static void valid(ObjectNode event) {
        Set<ValidationMessage> errors = schema.validate(event);
        assertTrue(errors.isEmpty(), errors::toString);
    }

    private static void invalid(ObjectNode event) {
        assertFalse(schema.validate(event).isEmpty(), event::toString);
    }

    @Test
    void optionalHostVersionNeverSubstitutesForCoreOrServer() throws IOException {
        ObjectNode supplied = notice(() -> " plugin-4.5.6 ");
        valid(supplied);
        assertEquals("plugin-4.5.6", supplied.get("queqiao_version").textValue());
        assertTrue(supplied.get("server_version").isNull());
        QueQiaoVersionProvider broken = () -> { throw new IllegalStateException("unavailable"); };
        for (ObjectNode unknown : Arrays.asList(notice(), notice(() -> null), notice(() -> "  "), notice(broken))) {
            valid(unknown);
            assertTrue(unknown.get("queqiao_version").isNull());
            assertEquals(supplied.get("core_version"), unknown.get("core_version"));
            assertEquals(1, unknown.get("schema_version").intValue());
        }
    }

    @Test
    void validatesWireJsonAndKeepsEveryOriginalFieldRequired() throws IOException {
        ObjectNode actual = notice();
        valid(actual);
        for (String field : Arrays.asList("event_name", "post_type", "sub_type", "timestamp",
                "server_name", "server_type", "server_version", "schema_version", "apis")) {
            ObjectNode copy = actual.deepCopy();
            copy.remove(field);
            invalid(copy);
        }
        for (String field : Arrays.asList("name", "aliases", "support", "state")) {
            ObjectNode copy = actual.deepCopy();
            firstApi(copy).remove(field);
            invalid(copy);
        }
        invalid(actual.deepCopy().put("event_name", "OtherEvent"));
        invalid(actual.deepCopy().put("post_type", "message"));
        invalid(actual.deepCopy().put("sub_type", "other"));
        invalid(actual.deepCopy().put("schema_version", 2));
        invalid(actual.deepCopy().put("schema_version", "1"));
        invalid(actual.deepCopy().put("timestamp", "now"));
        invalid(actual.deepCopy().putNull("apis"));
        actual.putArray("apis");
        valid(actual);
    }

    @Test
    void permitsLegacyAndExtendedV1ButChecksKnownVersionTypes() throws IOException {
        ObjectNode event = notice();
        event.remove("core_version");
        event.remove("queqiao_version");
        valid(event);
        event.put("future_flag", true);
        firstApi(event).putObject("future_metadata").put("key", 1);
        valid(event);
        for (String field : Arrays.asList("core_version", "queqiao_version")) {
            valid(event.put(field, "1.2.3-candidate-abc"));
            valid(event.putNull(field));
            invalid(event.deepCopy().put(field, 123));
            invalid(event.deepCopy().put(field, "  "));
        }
    }

    @Test
    void checksTheTwoVocabulariesAndAliasShape() throws IOException {
        ObjectNode event = notice();
        ObjectNode api = firstApi(event);
        for (String value : Arrays.asList("supported", "unsupported", "unknown")) {
            api.put("support", value);
            api.put("state", value);
            valid(event);
        }
        for (String value : Arrays.asList("disabled", "temporarily_unavailable")) {
            api.put("state", value);
            valid(event);
            api.put("support", value);
            invalid(event);
            api.put("support", "unknown");
        }
        api.put("state", "other");
        invalid(event);
        api.put("state", "unknown");
        api.putArray("aliases").add("same").add("same");
        invalid(event);
        api.putArray("aliases").add(42);
        invalid(event);
        api.putArray("aliases");
        valid(event);
    }
}
