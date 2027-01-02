package io.github.theword.queqiao.core.protocol.handler.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 验证实例级状态缓存及未启动调度器时的同步回退。 */
class ServerStatusCollectorCacheTest {

    static {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(ServerStatusCollectorCacheTest.class);

    /** 与实现中的 SNAPSHOT_CACHE_TTL_MILLIS 保持一致，留出余量 */
    private static final long TTL_MILLIS = 2000L;

    /** 未启动的采集器：走同步采集回退，且不绑定任何后台线程 */
    private final ServerStatusCollector collector = new ServerStatusCollector(null, null, LOGGER);

    @Test
    @DisplayName("TTL 内重复调用命中缓存，返回同一快照")
    void repeatedCallsWithinTtlReturnSameSnapshot() {
        ServerStatusResponse first = collector.collectStatusSnapshot();
        ServerStatusResponse second = collector.collectStatusSnapshot();

        assertNotNull(first);
        assertNotNull(second);
        assertTrue(first.getTimestamp() > 0L, "快照应包含 timestamp");
        assertEquals(
                first.getTimestamp(), second.getTimestamp(),
                "TTL 内应命中缓存，timestamp 应相同");
    }

    @Test
    @DisplayName("快照包含全部预期分区")
    void snapshotContainsExpectedSections() {
        ServerStatusResponse snapshot = collector.collectStatusSnapshot();

        assertTrue(snapshot.getTimestamp() > 0L, "缺少 timestamp");
        assertNotNull(snapshot.getServerListPing(), "缺少 server_list_ping");
        assertNotNull(snapshot.getCpuInformation(), "缺少 cpu_information");
        assertNotNull(snapshot.getMemoryInformation(), "缺少 memory_information");
    }

    @Test
    @DisplayName("超过 TTL 后重新采集，timestamp 变化")
    void expiredCacheTriggersRefresh() throws InterruptedException {
        ServerStatusResponse first = collector.collectStatusSnapshot();

        Thread.sleep(TTL_MILLIS + 300L);

        ServerStatusResponse second = collector.collectStatusSnapshot();

        assertNotEquals(
                first.getTimestamp(), second.getTimestamp(),
                "TTL 过期后应重新采集，timestamp 应变化");
    }

    @Test
    @DisplayName("刷新探测目标后缓存失效")
    void changingPingTargetInvalidatesCache() {
        ServerStatusResponse before = collector.collectStatusSnapshot();
        assertTrue(before.getTimestamp() > 0L);
        assertFalse(before.getServerListPing().isAvailable(), "初始目标应为不可用探测目标");

        // 重新读取 server.properties 应清空缓存并更新探测目标。
        collector.initPingTarget();

        ServerStatusResponse after = collector.collectStatusSnapshot();
        assertTrue(after.getTimestamp() > 0L, "刷新目标后应能重新采集");
        assertNotSame(before, after, "刷新目标后应重新生成快照，而不是返回旧缓存");
        assertTrue(
                after.getServerListPing().isAvailable(),
                "刷新目标后快照应反映新的探测目标（available 由 false 变为 true）");
    }
}
