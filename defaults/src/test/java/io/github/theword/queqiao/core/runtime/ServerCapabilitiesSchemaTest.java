package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.defaults.Defaults;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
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
        String path = "/META-INF/io.github.17theword.queqiao/core/server-capabilities.schema.json";
        try (InputStream input = ServerCapabilitiesSchemaTest.class.getResourceAsStream(path)) {
            assertNotNull(input);
            schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(input);
        }
    }

    private static ObjectNode notice() throws IOException {
        return notice(null);
    }

    private static ObjectNode notice(QueQiaoVersionProvider provider) throws IOException {
        class VersionedPlatform extends PlatformStubs.RecordingPlatformContext implements QueQiaoVersionProvider {
            @Override public String getQueQiaoVersion() { return provider.getQueQiaoVersion(); }
            @Override public String getServerVersion() { return null; }
        }
        QueQiaoRuntime runtime = Defaults.create(provider == null
                ? PlatformStubs.noopPlatformContext() : new VersionedPlatform());
        ServerCapabilitiesEvent event = new ServerCapabilitiesEvent(runtime.capabilities());
        runtime.fillEventContext(event, "demo");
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

    private static void invalid(String sample, ObjectNode event) {
        assertFalse(schema.validate(event).isEmpty(),
                () -> "Schema 未拒绝非法样本 [" + sample + "] " + event);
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
        }
    }

    @Test
    void validatesWireJsonAndRequiresOnlyTheEnvelopeAndApis() throws IOException {
        ObjectNode actual = notice();
        assertFalse(actual.has("schema_version"));
        valid(actual);
        for (String field : Arrays.asList("event_name", "post_type", "sub_type", "timestamp",
                "server_name", "server_type", "server_version", "apis")) {
            ObjectNode copy = actual.deepCopy();
            copy.remove(field);
            invalid("缺少 " + field, copy);
        }
        for (String field : Arrays.asList("name", "aliases", "support", "state")) {
            ObjectNode copy = actual.deepCopy();
            firstApi(copy).remove(field);
            invalid("缺少 apis[0]." + field, copy);
        }
        invalid("event_name=OtherEvent", actual.deepCopy().put("event_name", "OtherEvent"));
        invalid("post_type=message", actual.deepCopy().put("post_type", "message"));
        invalid("sub_type=other", actual.deepCopy().put("sub_type", "other"));
        invalid("timestamp=now", actual.deepCopy().put("timestamp", "now"));
        invalid("apis=null", actual.deepCopy().putNull("apis"));
        actual.putArray("apis");
        valid(actual);
    }

    @Test
    void permitsExtraFieldsButChecksOptionalSoftwareVersionTypes() throws IOException {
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
            invalid(field + "=123", event.deepCopy().put(field, 123));
            invalid(field + " 仅含空格", event.deepCopy().put(field, "  "));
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
            invalid("apis[0].support=" + value, event);
            api.put("support", "unknown");
        }
        api.put("state", "other");
        invalid("apis[0].state=other", event);
        api.put("state", "unknown");
        api.putArray("aliases").add("same").add("same");
        invalid("apis[0].aliases 重复", event);
        api.putArray("aliases").add(42);
        invalid("apis[0].aliases[0]=42", event);
        api.putArray("aliases");
        valid(event);
    }

    @Test
    void validatesLaterItemsInBothArrays() throws IOException {
        ObjectNode event = notice();
        ObjectNode first = firstApi(event);
        ObjectNode second = first.deepCopy();
        second.put("name", "extra_api");
        ArrayNode aliases = second.putArray("aliases").add("extra_alias");
        event.putArray("apis").add(first).add(second);
        valid(event);
        aliases.add(42);
        invalid("apis[1].aliases[1]=42", event);
        aliases.remove(1);
        second.remove("name");
        invalid("缺少 apis[1].name", event);
    }
}
