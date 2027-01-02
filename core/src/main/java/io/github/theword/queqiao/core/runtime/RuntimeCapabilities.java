package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider.Support;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 单次只读观察。只保存名称、枚举和开关，不持有平台、配置、API 或连接。
 * 反映操作级能力；WebSocket 总开关单列，不代表握手、权限或具体调用结果。
 */
public final class RuntimeCapabilities {

    public enum State {
        SUPPORTED, UNSUPPORTED, UNKNOWN, DISABLED, TEMPORARILY_UNAVAILABLE
    }

    public static final class Entry {
        final String primaryName;
        final Support support;
        final State state;

        public Entry(String primaryName, Support support, State state) {
            this.primaryName = Objects.requireNonNull(primaryName, "primaryName");
            this.support = Objects.requireNonNull(support, "support");
            this.state = Objects.requireNonNull(state, "state");
        }
    }

    final boolean websocketEnabled;
    final Map<String, Entry> routes;

    RuntimeCapabilities(Map<String, String> names, Collection<Entry> declarations, boolean enabled) {
        websocketEnabled = enabled;
        Map<String, Entry> byPrimary = new LinkedHashMap<>();
        for (Entry declaration : declarations) byPrimary.put(declaration.primaryName, declaration);
        Map<String, Entry> entries = new LinkedHashMap<>();
        names.forEach((route, primary) -> entries.put(route, byPrimary.computeIfAbsent(primary,
                name -> new Entry(name, Support.UNKNOWN, State.UNKNOWN))));
        routes = Collections.unmodifiableMap(entries);
    }
}
