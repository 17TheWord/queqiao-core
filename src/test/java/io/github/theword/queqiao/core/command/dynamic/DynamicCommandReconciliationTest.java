package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.PlatformResultCode;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.utils.GsonUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class DynamicCommandReconciliationTest {
    private static final Logger LOGGER = LoggerFactory.getLogger(DynamicCommandReconciliationTest.class);

    @TempDir Path tempDir;
    private DynamicCommandService service;
    private final FaultPlatform platform = new FaultPlatform();

    private DynamicCommandService service(Path file) {
        service = new DynamicCommandService(LOGGER, platform,
                new DynamicCommandStore(file, GsonUtils.getGson(), LOGGER));
        return service;
    }

    private DynamicCommandService service() {
        return service(tempDir.resolve("custom-commands.json"));
    }

    @AfterEach
    void stop() {
        if (service != null) {
            platform.failAlways = false;
            platform.release.countDown();
            service.stop();
        }
    }

    private static DynamicCommandDefinition def(String name, CommandLifecycle lifecycle) {
        return DynamicCommandDefinition.of(name, "", true, false, lifecycle, null, null);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < end) {
            Thread.sleep(10);
        }
        assertTrue(condition.getAsBoolean(), "平台未在期限内恢复");
    }

    private static final class FaultPlatform extends PlatformStubs.RecordingPlatformContext {
        volatile List<DynamicCommandDefinition> applied = Collections.emptyList();
        volatile boolean failAlways;
        volatile boolean failAfterApply;
        volatile boolean failNext;
        volatile boolean unsupported;
        volatile boolean blockNext;
        volatile BooleanSupplier lateGuard;
        volatile Predicate<DynamicCommandDefinition> activeCheck;
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public PlatformResult<Void> syncDynamicCommands(List<DynamicCommandDefinition> definitions,
                BooleanSupplier canCommit, Predicate<DynamicCommandDefinition> isActive) {
            calls.incrementAndGet();
            activeCheck = isActive;
            lateGuard = canCommit;
            if (blockNext) {
                blockNext = false;
                entered.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return PlatformResult.failure(PlatformResultCode.FAILED, "interrupted");
                }
            }
            if (!canCommit.getAsBoolean()) {
                return PlatformResult.failure(PlatformResultCode.FAILED, "expired");
            }
            if (unsupported) {
                return PlatformResult.failure(PlatformResultCode.UNSUPPORTED, "unsupported");
            }
            if (failAlways || failNext) {
                failNext = false;
                return PlatformResult.failure(PlatformResultCode.FAILED, "forced failure before apply");
            }
            applied = Collections.unmodifiableList(new ArrayList<>(definitions));
            if (failAfterApply) {
                failAfterApply = false;
                return PlatformResult.failure(PlatformResultCode.FAILED, "forced failure after apply");
            }
            return PlatformResult.success(null);
        }
    }

    @Test
    void failedRegisterAfterPlatformApplyRestoresBothSides() throws Exception {
        DynamicCommandService svc = service();
        DynamicCommandDefinition definition = def("ghost", CommandLifecycle.SESSION);
        platform.failAfterApply = true;
        assertThrows(DynamicCommandException.class, () -> svc.register(definition, "a"));
        assertTrue(svc.activeSnapshot().isEmpty());
        assertFalse(svc.isActive(definition));
        assertEquals(1, platform.calls.get(), "请求失败时不再同步等待下一次平台提交");
        assertFalse(platform.lateGuard.getAsBoolean(), "完成的提交尝试不可继续写入");
        await(() -> platform.applied.isEmpty() && svc.isPlatformInSync());
    }

    @Test
    void failedUnregisterAfterApplyRestoresPreviousDefinition() throws Exception {
        DynamicCommandService svc = service();
        DynamicCommandDefinition definition = def("known", CommandLifecycle.CONNECTION);
        svc.register(definition, "a");
        platform.failAfterApply = true;
        assertThrows(DynamicCommandException.class, () -> svc.unregister("known", "a"));
        assertEquals(Collections.singletonList(definition), svc.activeSnapshot());
        assertTrue(svc.isActive(definition));
        await(() -> platform.applied.equals(Collections.singletonList(definition)) && svc.isPlatformInSync());
    }

    @Test
    void diskFailureRollsBackCommittedPlatform() throws Exception {
        Path notDirectory = tempDir.resolve("file");
        Files.write(notDirectory, new byte[]{1});
        DynamicCommandService svc = service(notDirectory.resolve("commands.json"));
        DynamicCommandDefinition definition = def("persistent", CommandLifecycle.PERSISTENT);
        assertThrows(DynamicCommandException.class, () -> svc.register(definition, "a"));
        assertTrue(svc.activeSnapshot().isEmpty());
        await(() -> platform.applied.isEmpty() && svc.isPlatformInSync());
    }

    @Test
    void disconnectedCommandFailsClosedAndRecoversWithoutOtherRequest() throws Exception {
        DynamicCommandService svc = service();
        DynamicCommandDefinition definition = def("ghost", CommandLifecycle.CONNECTION);
        svc.register(definition, "a");
        platform.failNext = true;
        svc.onConnectionClosed("a");
        assertTrue(svc.activeSnapshot().isEmpty());
        assertFalse(platform.activeCheck.test(definition), "平台残留节点不得执行");
        assertEquals(Collections.singletonList(definition), platform.applied);
        assertFalse(svc.isPlatformInSync());
        await(() -> platform.applied.isEmpty() && svc.isPlatformInSync());
    }

    @Test
    void successfulNewRegistrationCancelsOldRetryAndDoesNotOverwrite() throws Exception {
        DynamicCommandService svc = service();
        svc.register(def("old", CommandLifecycle.CONNECTION), "a");
        platform.failNext = true;
        svc.onConnectionClosed("a");
        DynamicCommandDefinition fresh = def("fresh", CommandLifecycle.CONNECTION);
        svc.register(fresh, "b");
        int calls = platform.calls.get();
        Thread.sleep(800);
        assertEquals(Collections.singletonList(fresh), platform.applied);
        assertEquals(calls, platform.calls.get(), "已同步时不再执行旧重试");
        assertTrue(svc.isActive(fresh));
    }

    @Test
    void cancelledRetryWaitingForServiceMonitorCannotStealNewRetry() throws Exception {
        DynamicCommandService svc = service();
        svc.register(def("old", CommandLifecycle.CONNECTION), "a");
        int calls;
        synchronized (svc) {
            platform.failNext = true;
            svc.onConnectionClosed("a");
            // 旧任务到期，但 Service 监视器仍被本线程持有。
            Thread.sleep(750);
            svc.register(def("fresh", CommandLifecycle.CONNECTION), "b");
            platform.failNext = true;
            svc.onConnectionClosed("b");
            calls = platform.calls.get();
        }
        // 已取消的旧任务不得立即运行，也不得把新任务从 retryTask 中摘除。
        Thread.sleep(150);
        assertEquals(calls, platform.calls.get());
        assertFalse(svc.isPlatformInSync());
        await(() -> platform.applied.isEmpty() && svc.isPlatformInSync());
    }

    @Test
    void failedInitialLoadRecoversPersistentCommands() throws Exception {
        Path file = tempDir.resolve("custom-commands.json");
        DynamicCommandDefinition definition = def("saved", CommandLifecycle.PERSISTENT);
        new DynamicCommandStore(file, GsonUtils.getGson(), LOGGER).save(Collections.singletonList(definition));
        DynamicCommandService svc = service(file);
        platform.failNext = true;
        svc.start();
        assertEquals("saved", svc.activeSnapshot().get(0).getName());
        await(() -> !platform.applied.isEmpty() && svc.isPlatformInSync());
        assertEquals("saved", platform.applied.get(0).getName());
        assertTrue(svc.stop().isSuccess());
        assertTrue(platform.applied.isEmpty());
        assertEquals(1, new DynamicCommandStore(file, GsonUtils.getGson(), LOGGER).load().size());
    }

    @Test
    void unsupportedDoesNotRetry() throws Exception {
        DynamicCommandService svc = service();
        platform.unsupported = true;
        assertThrows(DynamicCommandException.class, () -> svc.register(def("nope", CommandLifecycle.SESSION), "a"));
        int calls = platform.calls.get();
        Thread.sleep(800);
        assertEquals(calls, platform.calls.get());
        assertTrue(svc.activeSnapshot().isEmpty());
    }

    @Test
    void shutdownDoesNotWaitForServiceMonitorAndInvalidatesInFlightCommit() throws Exception {
        DynamicCommandService svc = service();
        DynamicCommandDefinition definition = def("old", CommandLifecycle.SESSION);
        platform.blockNext = true;
        AtomicReference<Throwable> registerFailure = new AtomicReference<>();
        Thread register = new Thread(() -> {
            try {
                svc.register(definition, "a");
            } catch (Throwable failure) {
                registerFailure.set(failure);
            }
        });
        register.start();
        assertTrue(platform.entered.await(2, TimeUnit.SECONDS));
        BooleanSupplier formerGuard = platform.lateGuard;
        long start = System.nanoTime();
        assertTrue(svc.stop().isSuccess());
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1000,
                "关闭不能等待占有 Service 锁的主线程同步");
        assertFalse(formerGuard.getAsBoolean());
        assertFalse(svc.isActive(definition));
        try {
            assertTimeoutPreemptively(Duration.ofSeconds(1),
                    () -> svc.onConnectionClosed("a"),
                    "停服后补发断线回调不能等待在途注册持有的 Service 锁");
        } finally {
            platform.release.countDown();
        }
        register.join(2000);
        assertFalse(register.isAlive());
        assertInstanceOf(DynamicCommandException.class, registerFailure.get());
        assertTrue(platform.applied.isEmpty());
        assertThrows(DynamicCommandException.class, () -> svc.register(definition, "a"));
    }

    @Test
    void failedStopResultIsRetainedAndPendingRetryCancelled() throws Exception {
        DynamicCommandService svc = service();
        DynamicCommandDefinition definition = def("ghost", CommandLifecycle.CONNECTION);
        svc.register(definition, "a");
        platform.failAlways = true;
        svc.onConnectionClosed("a");
        assertFalse(svc.stop().isSuccess());
        assertFalse(svc.stop().isSuccess());
        int calls = platform.calls.get();
        Thread.sleep(800);
        assertEquals(calls, platform.calls.get());
        assertFalse(svc.isActive(definition));
    }
}
