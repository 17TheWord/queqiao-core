package io.github.theword.queqiao.core.command.dynamic;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 动态命令注册表
 *
 * <p>保存当前生效的动态命令定义，并负责名称校验、冲突判定与生命周期归属。
 * 本类只维护内存状态，不接触平台命令表与磁盘；同步与持久化由 {@link DynamicCommandService} 编排。
 *
 * <p><b>冲突与接管规则</b>：
 * <ul>
 *     <li>命令名不能与内置子命令（{@code help / reload / server / client / callback}）或
 *         {@code queqiao} 重名，否则返回冲突；</li>
 *     <li>同一连接重复注册同名命令视为更新；</li>
 *     <li>其他在线连接持有的 {@link CommandLifecycle#CONNECTION} 命令不可被抢占或注销；</li>
 *     <li>{@link CommandLifecycle#SESSION} 与 {@link CommandLifecycle#PERSISTENT} 不绑定连接，
 *         任意连接均可更新或注销（重连后接管）。</li>
 * </ul>
 *
 * <p><b>线程安全</b>：所有公开方法均为 {@code synchronized}；调用方仍需保证"读旧值 → 修改 →
 * 平台同步 → 失败回滚"这一整段操作由 {@link DynamicCommandService} 串行化。
 *
 * @since 0.8.1
 */
public final class DynamicCommandRegistry {

    /**
     * 保留名（QueQiao 内置子命令与根命令名）
     */
    public static final Set<String> RESERVED_NAMES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "queqiao", "help", "reload", "server", "client", "callback")));

    /**
     * 单个连接可注册的 {@link CommandLifecycle#CONNECTION} 命令数量上限
     */
    public static final int MAX_COMMANDS_PER_CONNECTION = 32;

    /**
     * 全局动态命令数量上限
     */
    public static final int MAX_TOTAL_COMMANDS = 256;

    /**
     * 注册项快照
     */
    public static final class RegisteredCommand {

        private final DynamicCommandDefinition definition;
        private final String ownerConnectionId;

        private RegisteredCommand(DynamicCommandDefinition definition, String ownerConnectionId) {
            this.definition = definition;
            this.ownerConnectionId = ownerConnectionId;
        }

        public DynamicCommandDefinition getDefinition() {
            return definition;
        }

        /**
         * @return 持有该命令的连接标识；仅 {@link CommandLifecycle#CONNECTION} 命令非 null
         */
        public String getOwnerConnectionId() {
            return ownerConnectionId;
        }
    }

    private final Map<String, RegisteredCommand> commands = new LinkedHashMap<>();

    /**
     * 注册或更新命令
     *
     * @param definition         命令定义，不得为 null
     * @param ownerConnectionId  当前连接标识；{@link CommandLifecycle#CONNECTION} 命令必须非空
     * @return 注册前的旧项；原先不存在时返回 null
     * @throws DynamicCommandException 名称保留、被其他连接占用、数量超限或缺少连接标识
     */
    public synchronized RegisteredCommand put(DynamicCommandDefinition definition, String ownerConnectionId) {
        if (definition == null) {
            throw DynamicCommandException.invalid("命令定义不能为 null");
        }
        String key = keyOf(definition.getName());
        if (RESERVED_NAMES.contains(key)) {
            throw DynamicCommandException.conflict("命令名被保留：" + definition.getName());
        }
        RegisteredCommand existing = commands.get(key);
        if (existing != null && existing.definition.getLifecycle() == CommandLifecycle.CONNECTION) {
            if (existing.ownerConnectionId == null
                    || ownerConnectionId == null
                    || !existing.ownerConnectionId.equals(ownerConnectionId)) {
                throw DynamicCommandException.conflict("命令名已被其他连接占用：" + definition.getName());
            }
        }

        String owner = null;
        if (definition.getLifecycle() == CommandLifecycle.CONNECTION) {
            if (ownerConnectionId == null || ownerConnectionId.trim().isEmpty()) {
                throw DynamicCommandException.invalid("CONNECTION 生命周期的命令必须由活动连接注册");
            }
            owner = ownerConnectionId;
            int owned = countConnectionCommands(owner, key);
            if (owned >= MAX_COMMANDS_PER_CONNECTION) {
                throw DynamicCommandException.invalid(
                        "单个连接最多注册 " + MAX_COMMANDS_PER_CONNECTION + " 条动态命令");
            }
        }

        if (existing == null && commands.size() >= MAX_TOTAL_COMMANDS) {
            throw DynamicCommandException.invalid("动态命令总数已达上限（" + MAX_TOTAL_COMMANDS + "）");
        }

        RegisteredCommand replacement = new RegisteredCommand(definition, owner);
        commands.put(key, replacement);
        return existing;
    }

    /**
     * 注销命令
     *
     * <p>仅 {@link CommandLifecycle#CONNECTION} 命令校验归属：其他连接不得注销当前连接持有的命令；
     * {@link CommandLifecycle#SESSION} 与 {@link CommandLifecycle#PERSISTENT} 不绑定连接，
     * 任意连接均可注销。
     *
     * @param name                  命令名
     * @param requesterConnectionId 请求注销的连接标识；CONNECTION 命令必须与持有者一致
     * @return 被移除的注册项；不存在时返回 null
     * @throws DynamicCommandException 命令由其他连接持有
     */
    public synchronized RegisteredCommand remove(String name, String requesterConnectionId) {
        if (name == null) {
            return null;
        }
        String key = keyOf(name);
        RegisteredCommand existing = commands.get(key);
        if (existing == null) {
            return null;
        }
        if (existing.definition.getLifecycle() == CommandLifecycle.CONNECTION
                && (requesterConnectionId == null
                || !requesterConnectionId.equals(existing.ownerConnectionId))) {
            throw DynamicCommandException.conflict("命令名已被其他连接占用：" + existing.definition.getName());
        }
        commands.remove(key);
        return existing;
    }

    /**
     * 查询命令
     *
     * @param name 命令名
     * @return 注册项；不存在时返回 null
     */
    public synchronized RegisteredCommand get(String name) {
        if (name == null) {
            return null;
        }
        return commands.get(keyOf(name));
    }

    /**
     * 恢复旧注册项（用于平台同步失败时回滚）
     *
     * <p>绕过冲突与数量校验：旧项来自本注册表自身的快照，恢复是内部一致性操作。
     *
     * @param name   命令名
     * @param oldItem 旧注册项；null 表示删除当前项
     */
    public synchronized void restore(String name, RegisteredCommand oldItem) {
        if (name == null) {
            return;
        }
        String key = keyOf(name);
        if (oldItem == null) {
            commands.remove(key);
        } else {
            commands.put(key, oldItem);
        }
    }

    /**
     * 移除某个连接持有的全部 {@link CommandLifecycle#CONNECTION} 命令
     *
     * @param ownerConnectionId 连接标识
     * @return 被移除的命令定义；没有变化时返回空列表
     */
    public synchronized List<DynamicCommandDefinition> removeByOwner(String ownerConnectionId) {
        List<DynamicCommandDefinition> removed = new ArrayList<>();
        if (ownerConnectionId == null) {
            return removed;
        }
        java.util.Iterator<Map.Entry<String, RegisteredCommand>> iterator = commands.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, RegisteredCommand> entry = iterator.next();
            RegisteredCommand item = entry.getValue();
            if (item.definition.getLifecycle() == CommandLifecycle.CONNECTION
                    && ownerConnectionId.equals(item.ownerConnectionId)) {
                removed.add(item.definition);
                iterator.remove();
            }
        }
        return removed;
    }

    /**
     * @return 当前全部命令定义的快照（按注册顺序）
     */
    public synchronized List<DynamicCommandDefinition> snapshotDefinitions() {
        List<DynamicCommandDefinition> result = new ArrayList<>(commands.size());
        for (RegisteredCommand item : commands.values()) {
            result.add(item.definition);
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * @return 当前所有 {@link CommandLifecycle#PERSISTENT} 命令定义的快照
     */
    public synchronized List<DynamicCommandDefinition> persistentDefinitions() {
        List<DynamicCommandDefinition> result = new ArrayList<>();
        for (RegisteredCommand item : commands.values()) {
            if (item.definition.getLifecycle() == CommandLifecycle.PERSISTENT) {
                result.add(item.definition);
            }
        }
        return Collections.unmodifiableList(result);
    }

    private int countConnectionCommands(String ownerConnectionId, String excludedKey) {
        int count = 0;
        for (Map.Entry<String, RegisteredCommand> entry : commands.entrySet()) {
            if (excludedKey != null && excludedKey.equals(entry.getKey())) {
                continue;
            }
            RegisteredCommand item = entry.getValue();
            if (item.definition.getLifecycle() == CommandLifecycle.CONNECTION
                    && ownerConnectionId.equals(item.ownerConnectionId)) {
                count++;
            }
        }
        return count;
    }

    private static String keyOf(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }
}
