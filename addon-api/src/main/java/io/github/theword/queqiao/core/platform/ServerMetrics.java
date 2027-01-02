package io.github.theword.queqiao.core.platform;

import io.github.theword.queqiao.core.event.model.ServerPerformance;

/** 状态采集可选的游戏性能快照。 */
public interface ServerMetrics {
    PlatformResult<ServerPerformance> getServerPerformance();
}
