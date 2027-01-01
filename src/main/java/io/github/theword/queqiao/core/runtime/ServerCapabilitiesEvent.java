package io.github.theword.queqiao.core.runtime;

import com.google.gson.annotations.SerializedName;
import io.github.theword.queqiao.core.event.base.BaseNoticeEvent;
import io.github.theword.queqiao.core.platform.QueQiaoVersionProvider;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 连接级通知。只投影协议允许的字段，不直接序列化 Runtime 或平台对象。 */
final class ServerCapabilitiesEvent extends BaseNoticeEvent {

    // 由协议合同维护。仅不兼容变更递增，软件发布或新增可选字段保持原值。
    @SerializedName("schema_version")
    private final int schemaVersion = 1;
    @SerializedName("core_version")
    private final String coreVersion = CoreVersion.VALUE;
    @SerializedName("queqiao_version")
    private final String queQiaoVersion;
    private final List<ApiInfo> apis;

    ServerCapabilitiesEvent(RuntimeCapabilities snapshot) {
        this(snapshot, null);
    }

    ServerCapabilitiesEvent(RuntimeCapabilities snapshot, QueQiaoVersionProvider provider) {
        super("ServerCapabilitiesEvent", "server_capabilities");
        queQiaoVersion = readQueQiaoVersion(provider);
        Map<String, ApiInfo> byName = new LinkedHashMap<>();
        snapshot.routes.forEach((route, entry) -> {
            ApiInfo info = byName.computeIfAbsent(entry.primaryName, name -> new ApiInfo(entry));
            if (!route.equals(entry.primaryName)) {
                info.aliases.add(route);
            }
        });
        apis = new ArrayList<>(byName.values());
    }

    private static String readQueQiaoVersion(QueQiaoVersionProvider provider) {
        if (provider == null) {
            return null;
        }
        try {
            String version = provider.getQueQiaoVersion();
            return version == null || version.trim().isEmpty() ? null : version.trim();
        } catch (RuntimeException unavailable) {
            // 可选元数据不可用时仍发送其余声明。
            return null;
        }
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
