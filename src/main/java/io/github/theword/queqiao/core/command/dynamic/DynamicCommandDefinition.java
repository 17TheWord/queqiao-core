package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.command.ArgumentSpec;

import java.util.List;

/**
 * 挂在 /queqiao 下的完整动态命令定义，包含命令树、展示/权限元数据和生命周期。最多 4 层（含根）、32 个节点；命令业务由对接端处理。
 *
 * @since 0.9.0
 */
public final class DynamicCommandDefinition {

    /** 根节点以下允许的最大嵌套层数 */
    public static final int MAX_DEPTH = 3;

    /** 单个定义允许的最大节点数量（含根节点） */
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
