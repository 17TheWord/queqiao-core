package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlatformResult;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.List;

/**
 * 编排注册表变更、平台命令表同步和持久化。启动加载持久化定义，断线清理连接级命令；变更失败时尝试回滚。变更方法串行执行，平台负责线程调度。
 *
 * @since 0.9.0
 */
public final class DynamicCommandService {

    private final Logger logger;
    private final AbstractPlatformContext<?, ?, ?> platform;
    private final DynamicCommandStore store;
    private final DynamicCommandRegistry registry = new DynamicCommandRegistry();

    private boolean started;

    public DynamicCommandService(
            Logger logger,
            AbstractPlatformContext<?, ?, ?> platform,
            DynamicCommandStore store) {
        this.logger = logger;
        this.platform = platform;
        this.store = store;
    }

    /**
     * 启动服务：加载持久化命令并同步到平台
     *
     * <p>幂等。单条持久化定义非法或与保留名冲突时跳过并告警，不影响其它命令。
     */
    public synchronized void start() {
        if (started) {
            return;
        }
        started = true;

        for (DynamicCommandDefinition definition : store.load()) {
            try {
                registry.put(definition, null);
            } catch (RuntimeException e) {
                logger.warn("加载持久化动态命令 {} 失败，已跳过：{}", definition.getName(), e.getMessage());
            }
        }

        if (registry.snapshotDefinitions().isEmpty()) {
            return;
        }
        PlatformResult<Void> result = platform.syncDynamicCommands(registry.snapshotDefinitions());
        if (result == null || !result.isSuccess()) {
            String message = result == null ? "平台未返回同步结果" : result.getMessage();
            logger.warn("同步持久化动态命令到平台失败：{}", message);
        }
    }

    /**
     * 注册或更新动态命令
     *
     * @param definition        命令定义，不得为 null
     * @param connectionId      注册方连接标识；CONNECTION 生命周期必须非空
     * @return 命令名
     * @throws DynamicCommandException 校验失败、冲突或平台同步 / 持久化失败
     */
    public synchronized String register(DynamicCommandDefinition definition, String connectionId) {
        String name = definition == null ? null : definition.getName();
        DynamicCommandRegistry.RegisteredCommand previous = registry.get(name);
        boolean persistentAffected = definition != null
                && definition.getLifecycle() == CommandLifecycle.PERSISTENT;
        if (previous != null && previous.getDefinition().getLifecycle() == CommandLifecycle.PERSISTENT) {
            persistentAffected = true;
        }

        registry.put(definition, connectionId);

        PlatformResult<Void> syncResult = platform.syncDynamicCommands(registry.snapshotDefinitions());
        if (syncResult == null || !syncResult.isSuccess()) {
            registry.restore(name, previous);
            String message = syncResult == null ? "平台未返回同步结果" : syncResult.getMessage();
            throw DynamicCommandException.unavailable(
                    message == null || message.trim().isEmpty() ? "平台同步动态命令失败" : message);
        }

        if (persistentAffected && !persist()) {
            registry.restore(name, previous);
            // 尽力把平台恢复回旧状态；失败只记录，不再掩盖原始错误
            PlatformResult<Void> rollback = platform.syncDynamicCommands(registry.snapshotDefinitions());
            if (rollback == null || !rollback.isSuccess()) {
                logger.warn("回滚动态命令 {} 的平台同步失败", name);
            }
            throw DynamicCommandException.unavailable("保存持久化动态命令失败");
        }

        logger.info("已注册动态命令 /queqiao {}（生命周期 {}）", name, definition.getLifecycle());
        return name;
    }

    /**
     * 注销动态命令
     *
     * @param name         命令名
     * @param connectionId 请求方连接标识（保留参数，用于日志与未来所有权策略）
     * @return 命令名
     * @throws DynamicCommandException 命令不存在或平台同步 / 持久化失败
     */
    public synchronized String unregister(String name, String connectionId) {
        DynamicCommandRegistry.RegisteredCommand previous = registry.remove(name);
        if (previous == null) {
            throw DynamicCommandException.notFound("动态命令不存在：" + name);
        }
        boolean persistentAffected =
                previous.getDefinition().getLifecycle() == CommandLifecycle.PERSISTENT;

        PlatformResult<Void> syncResult = platform.syncDynamicCommands(registry.snapshotDefinitions());
        if (syncResult == null || !syncResult.isSuccess()) {
            registry.restore(name, previous);
            String message = syncResult == null ? "平台未返回同步结果" : syncResult.getMessage();
            throw DynamicCommandException.unavailable(
                    message == null || message.trim().isEmpty() ? "平台同步动态命令失败" : message);
        }

        if (persistentAffected && !persist()) {
            registry.restore(name, previous);
            PlatformResult<Void> rollback = platform.syncDynamicCommands(registry.snapshotDefinitions());
            if (rollback == null || !rollback.isSuccess()) {
                logger.warn("回滚动态命令 {} 的平台同步失败", name);
            }
            throw DynamicCommandException.unavailable("保存持久化动态命令失败");
        }

        logger.info("已注销动态命令 /queqiao {}", name);
        return name;
    }

    /**
     * 清理断开连接持有的 CONNECTION 命令。同步失败记录告警，注册表保持清理后的状态；平台命令表可能未同步。
     *
     * @param connectionId 断开的连接标识，可为 null
     */
    public synchronized void onConnectionClosed(String connectionId) {
        if (connectionId == null) {
            return;
        }
        List<DynamicCommandDefinition> removed = registry.removeByOwner(connectionId);
        if (removed.isEmpty()) {
            return;
        }
        PlatformResult<Void> result = platform.syncDynamicCommands(registry.snapshotDefinitions());
        if (result == null || !result.isSuccess()) {
            String message = result == null ? "平台未返回同步结果" : result.getMessage();
            logger.warn("连接断开后同步动态命令到平台失败：{}", message);
        }
        for (DynamicCommandDefinition definition : removed) {
            logger.info("连接断开，已注销动态命令 /queqiao {}", definition.getName());
        }
    }

    /**
     * @return 当前全部动态命令定义的快照
     */
    public synchronized List<DynamicCommandDefinition> snapshot() {
        return registry.snapshotDefinitions();
    }

    /**
     * @return 当前持久化命令定义快照
     */
    public synchronized List<DynamicCommandDefinition> persistentSnapshot() {
        return registry.persistentDefinitions();
    }

    private boolean persist() {
        try {
            store.save(registry.persistentDefinitions());
            return true;
        } catch (IOException e) {
            logger.error("保存持久化动态命令失败（{}）：{}", store.getFile(), e.getMessage());
            return false;
        }
    }
}
