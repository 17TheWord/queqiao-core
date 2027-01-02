package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.DynamicCommandSync;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.PlatformResultCode;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 编排权威注册表、平台同步与持久化。注册或注销失败恢复旧定义，断线清理不可回滚。
 * 同步失败退避重试最新快照。执行有效性无锁检查，关闭先失效所有旧同步和定义。
 *
 * @since 0.8.1
 */
public final class DynamicCommandService {

    private static final long INITIAL_RETRY_MILLIS = 500L;
    private static final long MAX_RETRY_MILLIS = 5000L;

    private final Logger logger;
    private final DynamicCommandSync platform;
    private final DynamicCommandStore store;
    private final DynamicCommandRegistry registry = new DynamicCommandRegistry();

    // Service 监视器串行化变更、平台同步及重试。关闭不能获取此锁。
    private final Object publicationLock = new Object();
    private final ScheduledThreadPoolExecutor retryExecutor;

    private boolean started;
    private volatile boolean stopped;
    private volatile boolean platformAttempted;
    private volatile PlatformResult<Void> stopResult;
    private volatile List<DynamicCommandDefinition> activeDefinitions = Collections.emptyList();

    private long desiredRevision;
    private long appliedRevision;
    private volatile long syncAttempt;
    private ScheduledFuture<?> retryTask;
    private long retryEpoch;
    private long retryDelayMillis = INITIAL_RETRY_MILLIS;

    public DynamicCommandService(
            Logger logger,
            AbstractPlatformContext<?, ?, ?> platform,
            DynamicCommandStore store) {
        this(logger, (DynamicCommandSync) platform, store);
    }

    public DynamicCommandService(Logger logger, DynamicCommandSync platform, DynamicCommandStore store) {
        this.logger = logger;
        this.platform = platform;
        this.store = store;
        this.retryExecutor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "QueQiao-DynamicCommand-Reconcile");
            thread.setDaemon(true);
            return thread;
        });
        retryExecutor.setRemoveOnCancelPolicy(true);
        retryExecutor.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    /** 启动服务，恢复持久化定义并同步平台。幂等；失败后可自愈。 */
    public synchronized void start() {
        if (started || stopped) {
            return;
        }
        started = true;
        for (DynamicCommandDefinition definition : store.load()) {
            try {
                registry.put(definition, null);
            } catch (RuntimeException e) {
                logger.warn("加载持久化动态命令 {} 失败，已跳过：{}", definition.getName(), e.getClass().getSimpleName());
            }
        }
        synchronized (publicationLock) {
            if (stopped) {
                return;
            }
            activeDefinitions = registry.snapshotDefinitions();
        }
        // 即使为空，也以本 Runtime 的权威快照清理平台可能保留的旧命令。
        desiredRevision++;
        PlatformResult<Void> result = syncPlatform();
        if (!result.isSuccess()) {
            if (result.getCode() != PlatformResultCode.UNSUPPORTED || !activeDefinitions.isEmpty()) {
                logger.warn("启动时同步动态命令到平台失败：{}", result.getCode());
            }
            scheduleRetry(result);
        }
    }

    /**
     * 注册或更新定义。只有平台同步、必要的持久化均成功后，才发布有效定义及返回成功。
     */
    public synchronized String register(DynamicCommandDefinition definition, String connectionId) {
        ensureOpen();
        String name = definition == null ? null : definition.getName();
        DynamicCommandRegistry.RegisteredCommand previous = registry.get(name);
        boolean persistentAffected = definition != null && definition.getLifecycle() == CommandLifecycle.PERSISTENT;
        if (previous != null && previous.getDefinition().getLifecycle() == CommandLifecycle.PERSISTENT) {
            persistentAffected = true;
        }

        registry.put(definition, connectionId);
        desiredRevision++;
        commitChange(name, previous, persistentAffected);
        logger.info("已注册动态命令 /queqiao {}（生命周期 {}）", name, definition.getLifecycle());
        return name;
    }

    /**
     * 注销定义。CONNECTION 命令的归属校验仍由 Registry 负责。
     */
    public synchronized String unregister(String name, String connectionId) {
        ensureOpen();
        DynamicCommandRegistry.RegisteredCommand previous = registry.remove(name, connectionId);
        if (previous == null) {
            throw DynamicCommandException.notFound("动态命令不存在：" + name);
        }

        desiredRevision++;
        commitChange(name, previous, previous.getDefinition().getLifecycle() == CommandLifecycle.PERSISTENT);
        logger.info("已注销动态命令 /queqiao {}", name);
        return name;
    }

    private void commitChange(String name, DynamicCommandRegistry.RegisteredCommand previous, boolean persistentAffected) {
        PlatformResult<Void> result = syncPlatform();
        if (!result.isSuccess()) {
            restoreAndReconcile(name, previous, result);
            throw DynamicCommandException.unavailable(result.getMessage());
        }

        // 不在 publicationLock 内等待平台线程；关闭只可能等待本地文件提交。
        String failure = null;
        synchronized (publicationLock) {
            if (stopped) {
                failure = "动态命令服务已停止";
            } else if (persistentAffected && !persist()) {
                failure = "保存持久化动态命令失败";
            } else {
                activeDefinitions = registry.snapshotDefinitions();
            }
        }
        if (failure != null) {
            restoreAndReconcile(name, previous, PlatformResult.failure(PlatformResultCode.FAILED, failure));
            throw DynamicCommandException.unavailable(failure);
        }
    }

    private void restoreAndReconcile(String name, DynamicCommandRegistry.RegisteredCommand previous, PlatformResult<Void> failure) {
        registry.restore(name, previous);
        desiredRevision++;
        if (stopped) {
            return;
        }
        // UNSUPPORTED 表示没有该平台能力；不能无限重试。
        if (failure.getCode() == PlatformResultCode.UNSUPPORTED) {
            cancelRetry();
            return;
        }
        // 原操作可能已耗尽平台同步的等待预算；不要在请求线程再等待第二次提交。
        // 已发布定义仍是旧快照，失效节点不能执行；由后台重试恢复实际命令表。
        logger.warn("动态命令 {} 已回滚注册表，等待恢复平台快照：{}", name, failure.getClass().getSimpleName());
        scheduleRetry(failure);
    }

    /** 断线清理不可回滚：先使定义失效，再同步；失败则自动重试。 */
    public void onConnectionClosed(String connectionId) {
        // 停服可能在平台提交线程上补发关闭回调，不能等待仍持有 Service 锁的请求。
        if (connectionId == null || stopped) {
            return;
        }
        synchronized (this) {
            if (stopped) {
                return;
            }
            List<DynamicCommandDefinition> removed = registry.removeByOwner(connectionId);
            if (removed.isEmpty()) {
                return;
            }
            desiredRevision++;
            synchronized (publicationLock) {
                if (stopped) {
                    return;
                }
                activeDefinitions = registry.snapshotDefinitions();
            }
            PlatformResult<Void> result = syncPlatform();
            if (!result.isSuccess()) {
                logger.warn("连接断开，已从注册表清理 {} 条命令；平台同步失败：{}", removed.size(), result.getCode());
                scheduleRetry(result);
            } else {
                for (DynamicCommandDefinition definition : removed) {
                    logger.info("连接断开，已注销动态命令 /queqiao {}", definition.getName());
                }
            }
        }
    }

    /** 已提交、仍有效的只读快照；平台主线程可无锁读取。 */
    public List<DynamicCommandDefinition> activeSnapshot() {
        return stopped ? Collections.emptyList() : activeDefinitions;
    }

    /** 校验平台绑定的定义仍为当前定义，不允许残留旧节点执行。 */
    public boolean isActive(DynamicCommandDefinition definition) {
        return definition != null && activeSnapshot().contains(definition);
    }

    public synchronized List<DynamicCommandDefinition> snapshot() {
        return activeSnapshot();
    }

    public synchronized List<DynamicCommandDefinition> persistentSnapshot() {
        return registry.persistentDefinitions();
    }

    /** 当前权威快照是否已经获得平台提交确认（不含客户端补全刷新）。 */
    public synchronized boolean isPlatformInSync() {
        return !stopped && desiredRevision == appliedRevision;
    }

    private void ensureOpen() {
        if (stopped) {
            throw DynamicCommandException.unavailable("动态命令服务已停止");
        }
    }

    private PlatformResult<Void> syncPlatform() {
        if (stopped) {
            return PlatformResult.failure(PlatformResultCode.FAILED, "动态命令服务已停止");
        }
        final long attempt = ++syncAttempt;
        final long revision = desiredRevision;
        platformAttempted = true;
        try {
            PlatformResult<Void> result = platform.syncDynamicCommands(
                    registry.snapshotDefinitions(), () -> !stopped && syncAttempt == attempt, this::isActive);
            if (stopped) {
                return PlatformResult.failure(PlatformResultCode.FAILED, "动态命令服务已停止");
            }
            if (result == null) {
                return PlatformResult.failure(PlatformResultCode.FAILED, "平台未返回同步结果");
            }
            if (result.isSuccess()) {
                appliedRevision = revision;
                cancelRetry();
            } else if (result.getMessage() == null || result.getMessage().trim().isEmpty()) {
                return PlatformResult.failure(result.getCode(), "平台同步动态命令失败");
            }
            return result;
        } catch (RuntimeException e) {
            String detail = e.getMessage();
            return PlatformResult.failure(PlatformResultCode.FAILED,
                    detail == null || detail.trim().isEmpty() ? "平台同步动态命令失败" : detail);
        } finally {
            // 即使返回失败，已经排队但尚未提交的旧快照也不得再生效。
            syncAttempt++;
        }
    }

    private void scheduleRetry(PlatformResult<Void> failure) {
        if (stopped || failure.getCode() == PlatformResultCode.UNSUPPORTED || desiredRevision == appliedRevision) {
            return;
        }
        if (retryTask != null && !retryTask.isDone()) {
            return;
        }
        long delay = retryDelayMillis;
        retryDelayMillis = Math.min(MAX_RETRY_MILLIS, delay * 2);
        final long ticket = ++retryEpoch;
        try {
            retryTask = retryExecutor.schedule(() -> retry(ticket), delay, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            if (!stopped) {
                logger.error("无法安排动态命令同步重试", e);
            }
        }
    }

    private synchronized void retry(long ticket) {
        // 旧任务可能已开始运行、正在等待 Service 锁；cancel(false) 不能阻止其进入这里。
        if (ticket != retryEpoch) {
            return;
        }
        retryTask = null;
        if (stopped || desiredRevision == appliedRevision) {
            return;
        }
        PlatformResult<Void> result = syncPlatform();
        if (result.isSuccess()) {
            logger.info("动态命令平台快照已恢复一致");
        } else {
            // 限制持续故障的日志噪音，首次失败已通过调用路径告警。
            logger.debug("动态命令平台同步重试失败：{}", result.getCode());
            scheduleRetry(result);
        }
    }

    private void cancelRetry() {
        retryEpoch++;
        if (retryTask != null) {
            retryTask.cancel(false);
            retryTask = null;
        }
        retryDelayMillis = INITIAL_RETRY_MILLIS;
    }

    /**
     * 停止接入、使所有定义失效并清理平台。不得等待 Service 监视器或重试线程退出，
     * 因为关闭可能运行在平台主线程，而这些线程正在等待主线程提交。
     * 与 Runtime 同生命周期，只调用一次；新 Runtime 使用新 Service。
     */
    public PlatformResult<Void> stop() {
        synchronized (publicationLock) {
            if (stopped) {
                return stopResult == null
                        ? PlatformResult.failure(PlatformResultCode.FAILED, "动态命令平台清理尚未完成")
                        : stopResult;
            }
            stopped = true;
            activeDefinitions = Collections.emptyList();
        }
        retryExecutor.shutdownNow();
        if (!platformAttempted) {
            stopResult = PlatformResult.success(null);
            return stopResult;
        }
        try {
            PlatformResult<Void> result = platform.syncDynamicCommands(Collections.emptyList(), () -> stopped, this::isActive);
            if (result == null) {
                stopResult = PlatformResult.failure(PlatformResultCode.FAILED, "平台未返回动态命令清理结果");
            } else {
                stopResult = result.getCode() == PlatformResultCode.UNSUPPORTED ? PlatformResult.success(null) : result;
            }
        } catch (RuntimeException e) {
            stopResult = PlatformResult.failure(PlatformResultCode.FAILED, "动态命令平台清理失败：" + e.getMessage());
        }
        return stopResult;
    }

    private boolean persist() {
        try {
            store.save(registry.persistentDefinitions());
            return true;
        } catch (IOException | RuntimeException e) {
            logger.error("保存持久化动态命令失败（{}）：{}", store.getFile(), e.getClass().getSimpleName());
            return false;
        }
    }
}
