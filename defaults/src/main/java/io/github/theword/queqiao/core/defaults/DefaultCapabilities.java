package io.github.theword.queqiao.core.defaults;

import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.constant.ProtocolConstants.Api;
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider;
import io.github.theword.queqiao.core.platform.PlatformCapabilityProvider.Support;
import io.github.theword.queqiao.core.rcon.RconService;
import io.github.theword.queqiao.core.runtime.RuntimeCapabilities.Entry;
import io.github.theword.queqiao.core.runtime.RuntimeCapabilities.State;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 仅为最终保留的内置实例提供声明。每次通知只读一次平台元数据和 RCON 状态。 */
final class DefaultCapabilities {
    private DefaultCapabilities() {}

    static Collection<Entry> snapshot(Set<String> retained, PlatformCapabilityProvider provider,
                                      ConfigSnapshot config, RconService rcon) {
        Map<String, Support> declarations = declarations(provider);
        RconService.Availability availability = rcon == null ? RconService.Availability.DISABLED : rcon.availability();
        Collection<Entry> entries = new ArrayList<>();
        for (String name : retained) entries.add(describe(name, declarations, config, availability));
        return entries;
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

    private static Entry describe(String name, Map<String, Support> declarations,
                                  ConfigSnapshot config, RconService.Availability rcon) {
        if (Api.GET_STATUS.equals(name)) {
            return new Entry(name, Support.SUPPORTED, State.SUPPORTED);
        }
        if (Api.SEND_RCON_COMMAND.equals(name)) {
            if (!config.valueOf(ConfigKeys.Rcon.ENABLE)) {
                return new Entry(name, Support.SUPPORTED, State.DISABLED);
            }
            return new Entry(name, Support.SUPPORTED, rcon == RconService.Availability.CONNECTED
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
