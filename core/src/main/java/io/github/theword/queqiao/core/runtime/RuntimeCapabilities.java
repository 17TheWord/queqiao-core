package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.constant.ProtocolConstants.Api;
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider;
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider.Support;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 单次只读观察。只保存名称、枚举和开关，不持有平台、配置、API 或连接。
 * 反映操作级能力；WebSocket 总开关单列，不代表握手、权限或具体调用结果。
 */
final class RuntimeCapabilities {

    enum State {
        SUPPORTED, UNSUPPORTED, UNKNOWN, DISABLED, TEMPORARILY_UNAVAILABLE
    }

    static final class Entry {
        final String primaryName;
        final Support support;
        final State state;

        private Entry(String primaryName, Support support, State state) {
            this.primaryName = primaryName;
            this.support = support;
            this.state = state;
        }
    }

    final boolean websocketEnabled;
    final Map<String, Entry> routes;

    RuntimeCapabilities(Map<String, String> names, Set<String> builtIns,
                        PlatformCapabilityProvider provider, ConfigSnapshot config, RuntimeRcon.Availability rcon,
                        boolean websocketSelected) {
        websocketEnabled = websocketSelected && config.valueOf(ConfigKeys.ENABLE);
        Map<String, Support> declarations = declarations(provider);
        Map<String, Entry> byPrimary = new LinkedHashMap<>();
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (Map.Entry<String, String> route : names.entrySet()) {
            String primary = route.getValue();
            Entry entry = byPrimary.computeIfAbsent(primary,
                    name -> describe(name, builtIns.contains(name), declarations, config, rcon));
            entries.put(route.getKey(), entry);
        }
        routes = Collections.unmodifiableMap(entries);
    }

    private static Map<String, Support> declarations(PlatformCapabilityProvider provider) {
        if (provider != null) {
            try {
                Map<String, Support> declared = provider.platformApiSupport();
                if (declared != null) {
                    return new LinkedHashMap<>(declared);
                }
            } catch (RuntimeException ignored) {
                // 可选元数据读取失败时降级为未知，不影响 Core 自有能力或分发。
            }
        }
        return Collections.emptyMap();
    }

    private static Entry describe(String name, boolean builtIn, Map<String, Support> declarations,
                                  ConfigSnapshot config, RuntimeRcon.Availability rcon) {
        // 自定义实现即使复用了内置主名，也不继承原实现的开关和平台声明。
        if (!builtIn) {
            return new Entry(name, Support.UNKNOWN, State.UNKNOWN);
        }
        if (Api.GET_STATUS.equals(name)) {
            return new Entry(name, Support.SUPPORTED, State.SUPPORTED);
        }
        if (Api.SEND_RCON_COMMAND.equals(name)) {
            if (!config.valueOf(ConfigKeys.Rcon.ENABLE)) {
                return new Entry(name, Support.SUPPORTED, State.DISABLED);
            }
            return new Entry(name, Support.SUPPORTED, rcon == RuntimeRcon.Availability.CONNECTED
                    ? State.SUPPORTED : State.TEMPORARILY_UNAVAILABLE);
        }

        Support support = declarations.get(name);
        if (support == null) {
            support = Support.UNKNOWN;
        }
        if (Api.SEND_COMMAND.equals(name) && !config.valueOf(ConfigKeys.Command.ENABLE)) {
            return new Entry(name, support, State.DISABLED);
        }
        switch (support) {
            case SUPPORTED:
                return new Entry(name, support, State.SUPPORTED);
            case UNSUPPORTED:
                return new Entry(name, support, State.UNSUPPORTED);
            default:
                return new Entry(name, support, State.UNKNOWN);
        }
    }
}
