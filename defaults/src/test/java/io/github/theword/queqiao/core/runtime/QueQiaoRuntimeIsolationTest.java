package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.defaults.Defaults;
import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.protocol.handler.status.ServerStatusCollector;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.response.PrivateMessageResponse;
import com.google.gson.JsonElement;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 使用内存配置验证同一 JVM 中两个 Runtime 的可变状态隔离。 */
@Isolated
class QueQiaoRuntimeIsolationTest {

    private static final Logger LOGGER = Logger.jdk(QueQiaoRuntimeIsolationTest.class.getName());

    /** 空平台上下文：不实现任何行为，仅用于验证 Runtime 自身的状态隔离 */
    private static final AbstractPlatformContext<?, ?, ?> NOOP_PLATFORM_CONTEXT =
            PlatformStubs.noopPlatformContext();

    private final Defaults left = new Defaults().defaultsAll();
    private final Defaults right = new Defaults().defaultsAll().translation().websocket();

    @Test
    @DisplayName("两个 Runtime 的 utils / 状态采集器 / 配置互相独立")
    void twoRuntimesShareNoMutableState() {
        Logger injected = new Logger() {
            public boolean isEnabled(Level level) { return true; }
            public void log(Level level, String message, Throwable cause) { }
        };
        QueQiaoRuntime a = left.assemble(NOOP_PLATFORM_CONTEXT, injected).extension(context -> assertSame(injected, context.getLogger())).build();
        QueQiaoRuntime b = right.assemble(NOOP_PLATFORM_CONTEXT).build();
        try {
            assertNotSame(a, b);
            assertNotSame(a.utils, b.utils, "utils 不得共享");
            assertNotSame(
                    left.getServerStatusCollector(),
                    right.getServerStatusCollector(),
                    "状态采集器不得共享");

            // 配置独立性：改 A 的忽略命令与 debug 开关，B 不受影响
            a.getConfig().set(ConfigKeys.IGNORED_COMMANDS, Arrays.asList("tp"));
            assertSame(injected, a.getLogger());

            assertEquals("", a.utils.isIgnoredCommand("tp Steve"), "A 应忽略 tp");
            assertEquals("tp Steve", b.utils.isIgnoredCommand("tp Steve"), "B 不应受 A 的配置影响");

            assertTrue(a.utils.isDebugEnabled(), "A 的 debug 应已开启");
            assertFalse(b.utils.isDebugEnabled(), "B 的 debug 不应被 A 影响");
        } finally {
            // 两个 Runtime 都未 start（状态 NEW），因此 shutdown() 是 no-op；本用例没有启动任何资源
            a.shutdown();
            b.shutdown();
        }
    }

    @Test
    @DisplayName("状态采集器的线程池属于各自实例，不共享 JVM 静态状态")
    void statusCollectorSchedulersAreNotShared() throws Exception {
        QueQiaoRuntime a = left.translation().websocket().assemble(NOOP_PLATFORM_CONTEXT).build();
        QueQiaoRuntime b = right.assemble(NOOP_PLATFORM_CONTEXT).build();
        try {
            ServerStatusCollector collectorA = left.getServerStatusCollector();
            ServerStatusCollector collectorB = right.getServerStatusCollector();

            // 启动前：两个采集器都没有自己的调度器
            assertNull(readRefreshExecutor(collectorA), "A 未启动时不应持有调度器");
            assertNull(readRefreshExecutor(collectorB), "B 未启动时不应持有调度器");

            // 只启动 A 的采集调度器
            collectorA.startRefreshScheduler(5);
            ScheduledThreadPoolExecutor executorA = readRefreshExecutor(collectorA);
            assertNotNull(executorA, "启动后 A 应持有自己的调度器");
            assertFalse(executorA.isShutdown(), "A 的调度器应可用");

            // 关键断言：A 的启动没有让 B 获得调度器——说明不存在 JVM 级静态共享
            assertNull(readRefreshExecutor(collectorB), "B 不应因 A 的启动而获得调度器");

            collectorA.stopRefreshScheduler();
            assertTrue(executorA.isShutdown(), "停止后 A 的调度器应被关闭（否则线程泄漏）");
            assertNull(readRefreshExecutor(collectorA), "停止后应清空 A 的调度器引用");

            // B 仍然独立可用（走同步回退分支），与 A 的启停无关
            assertTrue(
                    collectorB.collectStatusSnapshot().getTimestamp() > 0L,
                    "B 的采集器应独立可用");
        } finally {
            // NEW 状态关闭是 no-op；手动启动的调度器须显式停止。
            a.shutdown();
            b.shutdown();
        }
    }

    /**
     * 通过反射读取采集器的私有调度器
     *
     * <p>断言对象是"该实例自己持有的 executor"，而不是线程名——后者在 JVM 内全局可见，
     * 会被其它用例正在退出的线程污染，导致断言不稳定。
     */
    static ScheduledThreadPoolExecutor readRefreshExecutor(ServerStatusCollector collector) throws Exception {
        Field field = ServerStatusCollector.class.getDeclaredField("refreshExecutor");
        field.setAccessible(true);
        return (ScheduledThreadPoolExecutor) field.get(collector);
    }
}
