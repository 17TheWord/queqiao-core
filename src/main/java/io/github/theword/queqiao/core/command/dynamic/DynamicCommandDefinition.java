package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.command.ArgumentSpec;

import java.util.List;

/**
 * 动态命令定义
 *
 * <p>一个完整的根命令定义：命令树（根节点 + 子命令 / 参数）、展示与权限元数据以及生命周期。
 * 根节点挂在 QueQiao 主命令 {@code /queqiao} 下，不占用顶层命令名，因此不会与原版或其它
 * mod / 插件命令冲突。
 *
 * <p><b>限制</b>：
 * <ul>
 *     <li>根节点以下最多再嵌套 3 层（含根节点共 4 层）；</li>
 *     <li>单个定义最多 32 个节点；</li>
 *     <li>节点与参数约束见 {@link DynamicCommandNode}。</li>
 * </ul>
 *
 * <p><b>业务边界</b>：动态命令只负责让命令在服务端存在（补全、权限、描述），执行时不做任何
 * 业务处理，也不主动广播事件；玩家执行命令时由平台原有的 {@code player_command} 事件照常广播，
 * 对接端自行解析与处理。
 *
 * @since 0.9.0
 */
public final class DynamicCommandDefinition {

    /**
     * 根节点以下允许的最大嵌套层数
     */
    public static final int MAX_DEPTH = 3;

    /**
     * 单个定义允许的最大节点数量（含根节点）
     */
    public static final int MAX_NODES = 32;

    private final DynamicCommandNode root;
    private final boolean listed;
    private final boolean requiresPermission;
    private final CommandLifecycle lifecycle;

    private DynamicCommandDefinition(
            DynamicCommandNode root,
            boolean listed,
            boolean requiresPermission,
            CommandLifecycle lifecycle) {
        if (root == null) {
            throw new IllegalArgumentException("根节点不能为 null");
        }
        validateTree(root, 1, new int[]{0});
        this.root = root;
        this.listed = listed;
        this.requiresPermission = requiresPermission;
        this.lifecycle = lifecycle == null ? CommandLifecycle.CONNECTION : lifecycle;
    }

    /**
     * 创建动态命令定义
     *
     * @param name               根命令名（挂在 {@code /queqiao} 下）
     * @param description        根命令描述，可为 null
     * @param listed             是否出现在帮助与补全中
     * @param requiresPermission 是否需要平台默认权限
     * @param lifecycle          生命周期，null 时按 {@link CommandLifecycle#CONNECTION}
     * @param arguments          根节点参数声明，可为 null 或空列表
     * @param children           根节点子命令，可为 null 或空列表
     * @return 命令定义
     * @throws IllegalArgumentException 违反结构约束时
     */
    public static DynamicCommandDefinition of(
            String name,
            String description,
            boolean listed,
            boolean requiresPermission,
            CommandLifecycle lifecycle,
            List<ArgumentSpec> arguments,
            List<DynamicCommandNode> children) {
        return new DynamicCommandDefinition(
                DynamicCommandNode.of(name, description, arguments, children),
                listed,
                requiresPermission,
                lifecycle);
    }

    /**
     * 使用已有根节点创建定义
     *
     * @param root               根节点，不得为 null
     * @param listed             是否列出
     * @param requiresPermission 是否需要权限
     * @param lifecycle          生命周期
     * @return 命令定义
     */
    public static DynamicCommandDefinition of(
            DynamicCommandNode root,
            boolean listed,
            boolean requiresPermission,
            CommandLifecycle lifecycle) {
        return new DynamicCommandDefinition(root, listed, requiresPermission, lifecycle);
    }

    private static void validateTree(DynamicCommandNode node, int depth, int[] count) {
        if (depth > MAX_DEPTH + 1) {
            throw new IllegalArgumentException("命令嵌套层级过深（根节点以下最多 " + MAX_DEPTH + " 层）");
        }
        count[0]++;
        if (count[0] > MAX_NODES) {
            throw new IllegalArgumentException("单个命令定义最多包含 " + MAX_NODES + " 个节点");
        }
        for (DynamicCommandNode child : node.getChildren()) {
            validateTree(child, depth + 1, count);
        }
    }

    public DynamicCommandNode getRoot() {
        return root;
    }

    public String getName() {
        return root.getName();
    }

    public String getDescription() {
        return root.getDescription();
    }

    public List<ArgumentSpec> getArguments() {
        return root.getArguments();
    }

    public List<DynamicCommandNode> getChildren() {
        return root.getChildren();
    }

    public boolean isListed() {
        return listed;
    }

    public boolean isRequiresPermission() {
        return requiresPermission;
    }

    public CommandLifecycle getLifecycle() {
        return lifecycle;
    }

    /**
     * 返回带有指定生命周期的同一命令定义
     *
     * @param newLifecycle 新生命周期，不得为 null
     * @return 新的命令定义
     */
    public DynamicCommandDefinition withLifecycle(CommandLifecycle newLifecycle) {
        if (newLifecycle == null) {
            throw new IllegalArgumentException("生命周期不能为 null");
        }
        return new DynamicCommandDefinition(root, listed, requiresPermission, newLifecycle);
    }
}
