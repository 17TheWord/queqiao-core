package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlatformResult;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.List;

/**
 * 动态命令服务
 *
 * <p>编排动态命令的完整变更流程：校验与冲突判定（{@link DynamicCommandRegistry}）→
 * 平台命令表同步（{@link AbstractPlatformContext#syncDynamicCommands(List)}）→
 * 持久化（{@link DynamicCommandStore}）。任一步失败都回滚注册表，保证内存、平台与磁盘一致。
 *
 * <p><b>生命周期</b>：
 * <ul>
 *     <li>启动时加载持久化命令并同步到平台；</li>
 *     <li>连接断开时清理该连接持有的 {@link CommandLifecycle#CONNECTION} 命令并同步；</li>
 *     <li>{@link CommandLifecycle#SESSION} 命令随 Runtime 生命周期存在，服务器关闭后自然消失；</li>
 *     <li>{@link CommandLifecycle#PERSISTENT} 命令每次变更后立即写盘。</li>
 * </ul>
 *
 * <p><b>线程安全</b>：所有变更方法均为 {@code synchronized}，保证"读旧值 → 修改 → 同步 →
 * 回滚"串行执行；平台同步实现负责自行切换到平台主线程。
 *
 * @since 0.8.1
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
        PlatformResult<Void> result = syncPlatform();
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

        PlatformResult<Void> syncResult = syncPlatform();
        if (syncResult == null || !syncResult.isSuccess()) {
            registry.restore(name, previous);
            String message = syncResult == null ? "平台未返回同步结果" : syncResult.getMessage();
            throw DynamicCommandException.unavailable(
                    message == null || message.trim().isEmpty() ? "平台同步动态命令失败" : message);
        }

        if (persistentAffected && !persist()) {
            registry.restore(name, previous);
            rollbackPlatform(name);
            throw DynamicCommandException.unavailable("保存持久化动态命令失败");
        }

        logger.info("已注册动态命令 /queqiao {}（生命周期 {}）", name, definition.getLifecycle());
        return name;
    }

    /**
     * 注销动态命令
     *
     * <p>仅 {@link CommandLifecycle#CONNECTION} 命令校验归属：其他连接注销时返回冲突；
     * {@link CommandLifecycle#SESSION} 与 {@link CommandLifecycle#PERSISTENT} 任意连接均可注销。
     *
     * @param name         命令名
     * @param connectionId 请求方连接标识；注销 CONNECTION 命令时必须与持有者一致
     * @return 命令名
     * @throws DynamicCommandException 命令不存在、由其他连接持有或平台同步 / 持久化失败
     */
    public synchronized String unregister(String name, String connectionId) {
        DynamicCommandRegistry.RegisteredCommand previous = registry.remove(name, connectionId);
        if (previous == null) {
            throw DynamicCommandException.notFound("动态命令不存在：" + name);
        }
        boolean persistentAffected =
                previous.getDefinition().getLifecycle() == CommandLifecycle.PERSISTENT;

        PlatformResult<Void> syncResult = syncPlatform();
        if (syncResult == null || !syncResult.isSuccess()) {
            registry.restore(name, previous);
            String message = syncResult == null ? "平台未返回同步结果" : syncResult.getMessage();
            throw DynamicCommandException.unavailable(
                    message == null || message.trim().isEmpty() ? "平台同步动态命令失败" : message);
        }

        if (persistentAffected && !persist()) {
            registry.restore(name, previous);
            rollbackPlatform(name);
            throw DynamicCommandException.unavailable("保存持久化动态命令失败");
        }

        logger.info("已注销动态命令 /queqiao {}", name);
        return name;
    }

    /**
     * 连接断开时清理该连接持有的 CONNECTION 命令
     *
     * <p>同步失败只记录告警：连接已断开，注册表保持已清理状态，避免残留幽灵命令。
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
        PlatformResult<Void> result = syncPlatform();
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

    /**
     * 同步当前注册表快照到平台
     *
     * <p>平台实现抛出的运行时异常视为同步失败（返回 null），避免异常穿透导致注册表与平台状态不一致。
     *
     * @return 平台同步结果；发生异常时返回 null
     */
    private PlatformResult<Void> syncPlatform() {
        try {
            return platform.syncDynamicCommands(registry.snapshotDefinitions());
        } catch (RuntimeException e) {
            logger.warn("同步动态命令到平台时发生异常：{}", e.getMessage());
            return null;
        }
    }

    /**
     * 尽力把平台恢复回回滚后的注册表状态；失败只记录，不掩盖原始错误。
     *
     * @param name 发生变更的命令名
     */
    private void rollbackPlatform(String name) {
        PlatformResult<Void> rollback = syncPlatform();
        if (rollback == null || !rollback.isSuccess()) {
            logger.warn("回滚动态命令 {} 的平台同步失败", name);
        }
    }

    private boolean persist() {
        try {
            store.save(registry.persistentDefinitions());
            return true;
        } catch (IOException | RuntimeException e) {
            logger.error("保存持久化动态命令失败（{}）：{}", store.getFile(), e.getMessage());
            return false;
        }
    }
}
