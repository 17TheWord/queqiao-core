package io.github.theword.queqiao.core.command;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.constant.CommandConstant;
import io.github.theword.queqiao.core.utils.Tool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 命令树节点。子类声明名称、描述、展示与权限元数据，并实现 onExecute；参数由构造器注入。注册完成后冻结结构，执行期间不得修改。实例可跨调用复用，不保存调用状态。
 *
 * @param <NCS> Native Command Source，平台原生命令来源类型
 * @since 0.5.0
 */
public abstract class CommandNode<NCS> {

    /**
     * 父命令节点；根节点为 null
     *
     * <p>私有：外部只能通过 {@link #getParent()} 读取，不得直接改写。
     */
    private CommandNode<NCS> parent;

    /**
     * 子命令列表
     *
     * <p>私有：外部只能通过 {@link #getChildren()} 读取只读视图，
     * 结构修改必须经过 {@link #addChild}，以保证注册不变量无法被绕过。
     */
    private final List<CommandNode<NCS>> children = new ArrayList<>();

    /** 日志实现 */
    protected final Logger logger;

    /**
     * 结构是否已冻结
     *
     * <p>{@code volatile}：freeze 可能在一个线程发生，而 execute 在另一个线程读取。
     */
    private volatile boolean frozen = false;

    /** 参数声明列表（不可变，已校验顺序） */
    private final List<ArgumentSpec> arguments;

    /**
     * 构造无参数声明的命令节点
     *
     * @param logger 日志实现，不得为 null
     */
    protected CommandNode(Logger logger) {
        this(logger, Collections.<ArgumentSpec>emptyList());
    }

    /**
     * 构造带参数声明的节点。必填参数须在可选参数前，GREEDY_STRING 须为末项。
     *
     * @param logger    日志实现，不得为 null
     * @param arguments 参数声明，按声明顺序；不得为 null 或包含 null 元素
     */
    protected CommandNode(Logger logger, ArgumentSpec... arguments) {
        this(logger, arguments == null ? null : Arrays.asList(arguments));
    }

    /**
     * 构造带参数声明的命令节点
     *
     * @param logger    日志实现，不得为 null
     * @param arguments 参数声明列表，按声明顺序；不得为 null 或包含 null 元素
     */
    protected CommandNode(Logger logger, List<ArgumentSpec> arguments) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.arguments = copyAndValidateArguments(arguments);
    }

    private static List<ArgumentSpec> copyAndValidateArguments(List<ArgumentSpec> arguments) {
        if (arguments == null) {
            throw new IllegalArgumentException("参数声明列表不能为 null");
        }
        if (arguments.isEmpty()) {
            return Collections.emptyList();
        }
        List<ArgumentSpec> copy = new ArrayList<>(arguments.size());
        boolean seenOptional = false;
        for (int i = 0; i < arguments.size(); i++) {
            ArgumentSpec argument = arguments.get(i);
            if (argument == null) {
                throw new IllegalArgumentException("参数声明不能包含 null");
            }
            if (argument.isRequired()) {
                if (seenOptional) {
                    throw new IllegalArgumentException(
                            "必填参数不能出现在可选参数之后：" + argument.getName());
                }
            } else {
                seenOptional = true;
            }
            if (argument.getType() == ArgumentType.GREEDY_STRING && i != arguments.size() - 1) {
                throw new IllegalArgumentException(
                        "贪婪参数必须是最后一个参数：" + argument.getName());
            }
            copy.add(argument);
        }
        return Collections.unmodifiableList(copy);
    }

    // 结构注册（registration phase）

    /**
     * 添加子命令：同层名称忽略大小写且唯一，不能重复挂载或形成环，冻结后不可添加。
     *
     * @param child 子命令，不得为 null
     * @throws IllegalArgumentException 名称非法、冲突、重复挂载或形成环
     * @throws IllegalStateException    结构已冻结
     * @throws NullPointerException child 为 null
     */
    public final void addChild(CommandNode<NCS> child) {
        Objects.requireNonNull(child, "child");

        if (frozen) {
            throw new IllegalStateException(
                    "命令树已冻结，不能再注册子命令：" + child.getName()
                            + "。结构注册必须发生在 dispatch 开始之前。");
        }

        String childName = child.getName();
        if (childName == null || childName.trim().isEmpty()) {
            throw new IllegalArgumentException("子命令名称不能为 null 或空白");
        }

        if (child.parent != null) {
            throw new IllegalArgumentException(
                    "命令节点 " + childName + " 已属于父节点 " + child.parent.getName()
                            + "，不能重复注册到 " + getName());
        }

        if (this.isSelfOrAncestor(child)) {
            throw new IllegalArgumentException(
                    "注册 " + childName + " 到 " + getName() + " 会形成命令树环");
        }

        for (CommandNode<NCS> existing : children) {
            if (existing.getName().equalsIgnoreCase(childName)) {
                throw new IllegalArgumentException(
                        "同一父节点下已存在同名子命令：" + childName);
            }
        }

        child.parent = this;
        this.children.add(child);
    }

    /** 递归冻结命令树，重复调用无副作用。注册完成后调用；路由首次执行或补全时也会冻结。 */
    public final void freeze() {
        if (frozen) {
            return;
        }
        frozen = true;
        for (CommandNode<NCS> child : children) {
            child.freeze();
        }
    }

    /**
     * @return 结构是否已冻结
     */
    public final boolean isFrozen() {
        return frozen;
    }

    /**
     * 判断 candidate 是否是本节点或本节点的祖先，用于阻止挂载成环。
     *
     * @param candidate 待检查节点
     * @return {@code candidate} 是本节点自身或本节点的祖先时为 true
     */
    private boolean isSelfOrAncestor(CommandNode<NCS> candidate) {
        CommandNode<NCS> current = this;
        while (current != null) {
            if (current == candidate) {
                return true;
            }
            current = current.parent;
        }
        return false;
    }

    // 结构读取

    /**
     * 获取所有子命令
     *
     * @return 只读的子命令列表
     */
    public final List<CommandNode<NCS>> getChildren() {
        return Collections.unmodifiableList(children);
    }

    /**
     * 获取父命令
     *
     * @return 父命令节点，根节点返回 null
     */
    public final CommandNode<NCS> getParent() {
        return parent;
    }

    /**
     * 判断是否为根命令
     *
     * @return 是否为根命令
     */
    public final boolean isRoot() {
        return parent == null;
    }

    /**
     * 获取完整命令路径
     *
     * <p>示例：/queqiao client list
     *
     * @return 完整命令路径
     */
    public final String getFullPath() {
        if (parent == null) {
            return "/" + getName();
        }

        List<String> path = new ArrayList<>();
        CommandNode<NCS> current = this;
        while (current != null) {
            path.add(0, current.getName());
            current = current.parent;
        }

        return "/" + String.join(" ", path);
    }

    /**
     * 获取完整权限节点
     *
     * <p>从根节点开始拼接，示例：queqiao.client.list
     *
     * @return 完整权限节点
     */
    public final String getFullPermissionNode() {
        List<String> path = new ArrayList<>();
        CommandNode<NCS> current = this;
        while (current != null) {
            path.add(0, current.getName());
            current = current.parent;
        }
        return String.join(".", path);
    }

    // 扩展点

    /**
     * 获取命令名称
     *
     * @return 命令名称
     */
    public abstract String getName();

    /**
     * 获取命令描述
     *
     * @return 命令描述
     */
    public abstract String getDescription();

    /**
     * 获取命令用法，默认为完整路径与声明的参数片段。
     *
     * @return 命令用法
     */
    public String getUsage() {
        String usage = getFullPath();
        List<ArgumentSpec> arguments = getArguments();
        if (arguments == null || arguments.isEmpty()) {
            return usage;
        }
        StringBuilder builder = new StringBuilder(usage);
        for (ArgumentSpec argument : arguments) {
            builder.append(' ').append(argument.formatForUsage());
        }
        return builder.toString();
    }

    /**
     * 获取命令权限节点
     *
     * <p>默认返回完整权限节点，子类可以覆盖以自定义权限
     *
     * @return 权限节点
     */
    public String getPermissionNode() {
        return getFullPermissionNode();
    }

    /**
     * 是否参与 Core 帮助和补全，默认 true；隐藏节点仍可执行，其子树一同隐藏。
     *
     * @return 是否列出
     */
    public boolean isListed() {
        return true;
    }

    /**
     * 是否跳过自动回执，默认 false。静默时仍可主动回复；异常仍记录日志并返回失败。
     *
     * @return 是否静默执行
     */
    public boolean isSilent() {
        return false;
    }

    /**
     * 是否执行 Core 权限检查，默认 true。false 时 Core 帮助与补全不按权限过滤，平台仍可有自身限制。
     *
     * @return 是否需要权限
     */
    public boolean requiresPermission() {
        return true;
    }

    /**
     * 获取构造期校验的只读参数声明，用于平台映射及帮助，不负责解析参数。
     *
     * @return 只读的参数声明列表
     */
    public final List<ArgumentSpec> getArguments() {
        return arguments;
    }

    // 执行（dispatch phase）

    /**
     * 执行模板：按元数据检查权限和输出回执，再调用 onExecute；命令异常记录日志并返回失败，不向调用者回显堆栈。
     *
     * @param context 本次命令调用的执行上下文，不得为 null
     * @param args    命令参数，不得为 null（无参数传空列表）
     * @return 执行信号（见 {@link CommandConstant}）
     * @throws NullPointerException context 或 args 为 null
     * @since 0.5.0
     */
    public final int execute(CommandExecutionContext<NCS> context, List<String> args) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(args, "args");

        boolean silent = false;
        try {
            silent = isSilent();
            if (requiresPermission() && !context.hasPermission(getPermissionNode())) {
                if (!silent) {
                    context.reply("您没有权限执行此命令。");
                }
                return CommandConstant.FAIL_SIGNAL;
            }
            if (!silent) {
                context.reply("============ 鹊桥 ===========");
            }
            onExecute(context, args);
            if (!silent) {
                context.reply("============================");
            }
            return CommandConstant.SUCCESS_SIGNAL;
        } catch (Exception e) {
            logger.error("命令执行出错：{}", e.getClass().getSimpleName());
            if (!silent) {
                context.reply("命令执行出错，请查看服务端日志。");
            }
            return CommandConstant.FAIL_SIGNAL;
        }
    }

    /**
     * 实现命令业务。不得将本次调用的 context 或 args 保存到实例字段。
     *
     * @param context 本次命令调用的执行上下文，永不为 null
     * @param args    命令参数，永不为 null
     */
    protected abstract void onExecute(CommandExecutionContext<NCS> context, List<String> args);

    /**
     * 递归发送命令树。根始终展示；非根节点（含起始节点）按 listed 和权限过滤。
     *
     * @param context 本次命令调用的执行上下文，不得为 null
     * @param command 当前命令节点，不得为 null
     * @throws NullPointerException context 或 command 为 null
     */
    public final void sendCommandTree(CommandExecutionContext<NCS> context, CommandNode<NCS> command) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(command, "command");

        // 根节点始终展示；非根起始节点也按 listed / 权限过滤，避免直接传入隐藏节点时泄漏。
        if (!command.isRoot() && !isVisibleTo(context, command)) {
            return;
        }
        context.reply(Tool.format("{} - {}", command.getUsage(), command.getDescription()));
        for (CommandNode<NCS> child : command.getChildren()) {
            sendFilteredSubtree(context, child);
        }
    }

    private void sendFilteredSubtree(CommandExecutionContext<NCS> context, CommandNode<NCS> node) {
        if (!isVisibleTo(context, node)) {
            return;
        }
        context.reply(Tool.format("{} - {}", node.getUsage(), node.getDescription()));
        for (CommandNode<NCS> child : node.getChildren()) {
            sendFilteredSubtree(context, child);
        }
    }

    private boolean isVisibleTo(CommandExecutionContext<NCS> context, CommandNode<NCS> node) {
        if (!node.isListed()) {
            return false;
        }
        return !node.requiresPermission() || context.hasPermission(node.getPermissionNode());
    }
}
