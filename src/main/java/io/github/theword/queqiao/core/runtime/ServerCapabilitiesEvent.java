package io.github.theword.queqiao.core.runtime;

import com.google.gson.annotations.SerializedName;
import io.github.theword.queqiao.core.event.base.BaseNoticeEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 连接级通知。只投影协议允许的字段，不直接序列化 Runtime 或平台对象。 */
final class ServerCapabilitiesEvent extends BaseNoticeEvent {

    @SerializedName("schema_version")
    private final int schemaVersion = 1;
    private final List<ApiInfo> apis;

    ServerCapabilitiesEvent(RuntimeCapabilities snapshot) {
        super("ServerCapabilitiesEvent", "server_capabilities");
        Map<String, ApiInfo> byName = new LinkedHashMap<>();
        snapshot.routes.forEach((route, entry) -> {
            ApiInfo info = byName.computeIfAbsent(entry.primaryName, name -> new ApiInfo(entry));
            if (!route.equals(entry.primaryName)) {
                info.aliases.add(route);
            }
        });
        apis = new ArrayList<>(byName.values());
    }

    private static final class ApiInfo {
        private final String name;
        private final List<String> aliases = new ArrayList<>();
        private final String support;
        private final String state;

        private ApiInfo(RuntimeCapabilities.Entry entry) {
            name = entry.primaryName;
            support = entry.support.name().toLowerCase(Locale.ROOT);
            state = entry.state.name().toLowerCase(Locale.ROOT);
        }
    }
}
