package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.defaults.Defaults;
import io.github.theword.queqiao.core.logging.Logger;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.theword.queqiao.core.utils.GsonUtils;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.event.model.ServerPerformance;
import io.github.theword.queqiao.core.event.model.WorldModel;
import io.github.theword.queqiao.core.extension.QueQiaoExtension;
import io.github.theword.queqiao.core.payload.EmptyPayload;
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider;
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider.Support;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.runtime.RuntimeCapabilities.State;
import io.github.theword.queqiao.core.support.PlatformStubs;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeCapabilitiesTest {

    @Test
    void noticeProjectsOneEntryPerPrimaryFromTheCapturedSnapshot() {
        DeclaringPlatform platform = new DeclaringPlatform();
        platform.declarations.put("broadcast", Support.SUPPORTED);
        platform.declarations.put("get_world_list", Support.UNSUPPORTED);
        QueQiaoRuntime runtime = Defaults.create(platform);
        runtime.getConfig().set(ConfigKeys.Rcon.ENABLE, true);
        RuntimeCapabilities snapshot = runtime.capabilities();
        runtime.getConfig().set(ConfigKeys.Rcon.ENABLE, false);
        ServerCapabilitiesEvent event = new ServerCapabilitiesEvent(snapshot);
        runtime.fillEventContext(event, "demo");
        JsonObject json = GsonUtils.getGson().toJsonTree(event).getAsJsonObject();
        assertEquals("ServerCapabilitiesEvent", json.get("event_name").getAsString());
        assertEquals("notice", json.get("post_type").getAsString());
        assertEquals("server_capabilities", json.get("sub_type").getAsString());
        assertTrue(json.get("timestamp").getAsInt() > 0);
        assertEquals("demo", json.get("server_name").getAsString());
        assertEquals("1.20.1", json.get("server_version").getAsString());
        assertEquals("spigot", json.get("server_type").getAsString());
        assertFalse(json.has("schema_version"));
        assertEquals(System.getProperty("queqiao.test.projectVersion"), json.get("core_version").getAsString());
        assertTrue(json.get("queqiao_version").isJsonNull());
        assertEquals(10, json.entrySet().size());

        Map<String, JsonObject> apis = new HashMap<>();
        Set<String> routes = new HashSet<>();
        for (JsonElement element : json.getAsJsonArray("apis")) {
            JsonObject api = element.getAsJsonObject();
            assertEquals(4, api.entrySet().size());
            String name = api.get("name").getAsString();
            assertTrue(routes.add(name));
            apis.put(name, api);
            for (JsonElement alias : api.getAsJsonArray("aliases")) {
                assertTrue(routes.add(alias.getAsString()));
                assertEquals(name, snapshot.routes.get(alias.getAsString()).primaryName);
            }
        }
        assertEquals(snapshot.routes.keySet(), routes);
        assertFalse(apis.containsKey("send_msg"));
        assertEquals("supported", apis.get("broadcast").get("support").getAsString());
        assertEquals("unsupported", apis.get("get_world_list").get("state").getAsString());
        assertEquals("unknown", apis.get("send_command").get("support").getAsString());
        assertEquals("disabled", apis.get("send_command").get("state").getAsString());
        assertEquals("temporarily_unavailable", apis.get("send_rcon_command").get("state").getAsString());
    }

    @Test
    void legacyPlatformAndConfigurationHaveIndependentSemantics() {
        QueQiaoRuntime runtime = Defaults.create(PlatformStubs.noopPlatformContext());
        RuntimeCapabilities before = runtime.capabilities();
        assertEquals(State.UNKNOWN, before.routes.get("send_title").state);
        assertEquals(State.UNKNOWN, before.routes.get("register_command").state);
        assertEquals(State.SUPPORTED, before.routes.get("get_status").state);
        assertEquals(Support.UNKNOWN, before.routes.get("send_command").support);
        assertEquals(State.DISABLED, before.routes.get("send_command").state);
        assertEquals(State.DISABLED, before.routes.get("send_rcon_command").state);

        Config replacement = new Config(runtime.getConfigRegistry());
        replacement.set(ConfigKeys.Command.ENABLE, true);
        replacement.set(ConfigKeys.Rcon.ENABLE, true);
        replacement.set(ConfigKeys.ENABLE, false);
        runtime.setConfig(replacement);
        RuntimeCapabilities after = runtime.capabilities();
        assertFalse(after.websocketEnabled);
        assertTrue(before.websocketEnabled);
        assertEquals(State.UNKNOWN, after.routes.get("send_command").state);
        // 只改配置不会建立连接。能力查询也不能主动建连。
        assertEquals(State.TEMPORARILY_UNAVAILABLE, after.routes.get("send_rcon_command").state);
        assertEquals(State.DISABLED, before.routes.get("send_command").state);
        assertEquals(RuntimeState.NEW, runtime.getState());
    }

    @Test
    void platformMetadataIsReadOnceAndNeverProbedOrRetained() {
        DeclaringPlatform platform = new DeclaringPlatform();
        platform.declarations.put("broadcast", Support.SUPPORTED);
        platform.declarations.put("send_msg", Support.UNSUPPORTED);
        platform.declarations.put("send_command", Support.SUPPORTED);
        platform.declarations.put("get_world_list", Support.UNSUPPORTED);
        platform.declarations.put("get_status", Support.UNSUPPORTED);
        platform.declarations.put("not_registered", Support.SUPPORTED);
        QueQiaoRuntime runtime = Defaults.create(platform);
        assertEquals(0, platform.reads);
        RuntimeCapabilities snapshot = runtime.capabilities();
        assertEquals(1, platform.reads);
        assertSame(snapshot.routes.get("broadcast"), snapshot.routes.get("send_msg"));
        assertEquals("broadcast", snapshot.routes.get("send_msg").primaryName);
        assertEquals(State.SUPPORTED, snapshot.routes.get("broadcast").state);
        assertEquals(State.UNSUPPORTED, snapshot.routes.get("get_world_list").state);
        assertEquals(State.SUPPORTED, snapshot.routes.get("get_status").state);
        assertFalse(snapshot.routes.containsKey("not_registered"));
        assertEquals(Support.SUPPORTED, snapshot.routes.get("send_command").support);
        assertEquals(State.DISABLED, snapshot.routes.get("send_command").state);
        assertThrows(UnsupportedOperationException.class, snapshot.routes::clear);
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.routes.entrySet().iterator().next().setValue(null));

        platform.declarations.put("broadcast", Support.UNSUPPORTED);
        runtime.getConfig().set(ConfigKeys.Command.ENABLE, true);
        RuntimeCapabilities latest = runtime.capabilities();
        assertEquals(2, platform.reads);
        assertEquals(State.SUPPORTED, latest.routes.get("send_command").state);
        assertEquals(State.UNSUPPORTED, latest.routes.get("broadcast").state);
        assertEquals(State.SUPPORTED, snapshot.routes.get("broadcast").state);
        assertTrue(platform.getBroadcasts().isEmpty());
        assertTrue(platform.getExecutedCommands().isEmpty());
    }

    @Test
    void onlyRegisteredNamesSurviveAndReplacementsDoNotInheritBuiltInRules() {
        DeclaringPlatform platform = new DeclaringPlatform();
        platform.declarations.put("send_command", Support.SUPPORTED);
        AtomicReference<List<Api<?, ?>>> assembled = new AtomicReference<>();
        ProbeApi custom = new ProbeApi("send_command", "custom_alias");
        QueQiaoExtension extension = context -> context.registerApi(custom);
        QueQiaoRuntime runtime = Defaults.create(null, platform, apis -> {
            apis.clear();
            assembled.set(apis);
        }, Collections.singletonList(extension));
        // 修改调用方保留的集合，不能改变已校验的路由表。
        assembled.get().clear();
        custom.aliases.clear();
        RuntimeCapabilities snapshot = runtime.capabilities();
        assertEquals(2, snapshot.routes.size());
        assertEquals(State.UNKNOWN, snapshot.routes.get("send_command").state);
        assertSame(snapshot.routes.get("send_command"), snapshot.routes.get("custom_alias"));
        assertFalse(snapshot.routes.containsKey("get_status"));
        assertFalse(snapshot.routes.containsKey("send_msg"));
        JsonObject notice = GsonUtils.getGson().toJsonTree(new ServerCapabilitiesEvent(snapshot)).getAsJsonObject();
        assertEquals(1, notice.getAsJsonArray("apis").size());
        JsonObject api = notice.getAsJsonArray("apis").get(0).getAsJsonObject();
        assertEquals("send_command", api.get("name").getAsString());
        assertEquals("custom_alias", api.getAsJsonArray("aliases").get(0).getAsString());
        assertEquals("unknown", api.get("state").getAsString());
        runtime.capabilities();
        assertEquals(1, custom.nameReads);
        assertEquals(1, custom.aliasReads);
    }

    @Test
    void optionalProviderFailureDoesNotChangeCoreOrOtherRuntimes() {
        DeclaringPlatform platform = new DeclaringPlatform();
        platform.declarations.put("get_world", Support.SUPPORTED);
        QueQiaoRuntime runtime = Defaults.create(platform);
        QueQiaoRuntime legacy = Defaults.create(PlatformStubs.noopPlatformContext());
        assertEquals(State.SUPPORTED, runtime.capabilities().routes.get("get_world").state);
        assertEquals(State.UNKNOWN, legacy.capabilities().routes.get("get_world").state);
        platform.fail = true;
        RuntimeCapabilities snapshot = runtime.capabilities();
        assertEquals(State.UNKNOWN, snapshot.routes.get("get_world").state);
        assertEquals(State.SUPPORTED, snapshot.routes.get("get_status").state);
        platform.fail = false;
        assertEquals(State.SUPPORTED, runtime.capabilities().routes.get("get_world").state);
    }

    private static final class DeclaringPlatform extends PlatformStubs.RecordingPlatformContext
            implements PlatformCapabilityProvider {
        final Map<String, Support> declarations = new HashMap<>();
        int reads;
        boolean fail;

        @Override
        public Map<String, Support> platformApiSupport() {
            reads++;
            if (fail) {
                throw new IllegalStateException("metadata unavailable");
            }
            return declarations;
        }

        @Override
        public PlatformResult<List<WorldModel>> getWorlds() {
            throw new AssertionError("must not query worlds");
        }

        @Override
        public PlatformResult<ServerPerformance> getServerPerformance() {
            throw new AssertionError("must not collect metrics");
        }

        @Override
        public PlatformResult<Void> executeConsoleCommand(String command) {
            throw new AssertionError("must not execute commands");
        }
    }

    private static final class ProbeApi extends Api<EmptyPayload, Void> {
        final String primary;
        final Set<String> aliases = new HashSet<>();
        int nameReads;
        int aliasReads;

        ProbeApi(String primary, String alias) {
            super(EmptyPayload.class, Logger.jdk(ProbeApi.class.getName()));
            this.primary = primary;
            aliases.add(alias);
        }

        @Override
        public String name() {
            nameReads++;
            return primary;
        }

        @Override
        public Set<String> aliases() {
            aliasReads++;
            return aliases;
        }

        @Override
        protected Void doExecute(EmptyPayload payload) {
            throw new AssertionError("must not invoke extensions");
        }
    }
}
