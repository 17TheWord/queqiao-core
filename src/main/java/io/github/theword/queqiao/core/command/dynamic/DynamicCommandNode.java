package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.command.ArgumentSpec;
import io.github.theword.queqiao.core.command.ArgumentType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 动态命令树节点
 *
 * <p>不可变值对象：描述一个命令节点（名称、描述、参数或子命令）。节点要么通过
 * {@code children} 向下分支，要么声明 {@code arguments} 作为终端参数链，两者互斥；
 * 也可以两者皆无，表示无参可执行命令。
 *
 * <p><b>结构约束</b>：
 * <ul>
 *     <li>节点名 1~32 位，只允许小写字母、数字、下划线与连字符；</li>
 *     <li>同一父节点下子命令名不得重复（忽略大小写）；</li>
 *     <li>同一节点内参数名不得重复（忽略大小写）；</li>
 *     <li>每个节点最多 8 个参数，且 v1 只支持必填参数；</li>
 *     <li>每个参数最多 64 个补全候选。</li>
 * </ul>
 *
 * @since 0.9.0
 */
public final class DynamicCommandNode {

    /**
     * 命令节点名称格式：1~32 位小写字母、数字、下划线或连字符
     */
    public static final Pattern NAME_PATTERN = Pattern.compile("[a-z0-9_-]{1,32}");

    /**
     * 单个节点最大参数数量
     */
    public static final int MAX_ARGUMENTS = 8;

    /**
     * 单个参数最大补全候选数量
     */
    public static final int MAX_SUGGESTIONS = 64;

    /**
     * 描述最大长度
     */
    public static final int MAX_DESCRIPTION_LENGTH = 256;

    private final String name;
    private final String description;
    private final List<ArgumentSpec> arguments;
    private final List<DynamicCommandNode> children;

    private DynamicCommandNode(
            String name,
            String description,
            List<ArgumentSpec> arguments,
            List<DynamicCommandNode> children) {
        this.name = validateName(name);
        this.description = validateDescription(description);
        List<ArgumentSpec> copiedArguments = copyArguments(arguments);
        List<DynamicCommandNode> copiedChildren = copyChildren(children);
        if (!copiedArguments.isEmpty() && !copiedChildren.isEmpty()) {
            throw new IllegalArgumentException("命令节点不能同时声明参数与子命令：" + this.name);
        }
        validateArgumentNames(copiedArguments);
        this.arguments = copiedArguments;
        this.children = copiedChildren;
    }

    /**
     * 创建节点
     *
     * @param name        节点名，不得为 null
     * @param description 节点描述，可为 null
     * @param arguments   参数声明，可为 null 或空列表
     * @param children    子命令，可为 null 或空列表
     * @return 节点
     * @throws IllegalArgumentException 违反结构约束时
     */
    public static DynamicCommandNode of(
            String name,
            String description,
            List<ArgumentSpec> arguments,
            List<DynamicCommandNode> children) {
        return new DynamicCommandNode(name, description, arguments, children);
    }

    /**
     * 校验命令名
     *
     * @param name 原始命令名
     * @return 校验后的命令名
     */
    public static String validateName(String name) {
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("命令名不能为空");
        }
        String trimmed = name.trim();
        if (!NAME_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalArgumentException(
                    "命令名不合法（需为 1~32 位小写字母、数字、下划线或连字符）：" + name);
        }
        return trimmed;
    }

    private static String validateDescription(String description) {
        if (description == null) {
            return "";
        }
        String trimmed = description.trim();
        if (trimmed.length() > MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException(
                    "命令描述过长（最多 " + MAX_DESCRIPTION_LENGTH + " 个字符）");
        }
        return trimmed;
    }

    private static List<ArgumentSpec> copyArguments(List<ArgumentSpec> arguments) {
        if (arguments == null || arguments.isEmpty()) {
            return Collections.emptyList();
        }
        if (arguments.size() > MAX_ARGUMENTS) {
            throw new IllegalArgumentException("单个命令节点最多支持 " + MAX_ARGUMENTS + " 个参数");
        }
        List<ArgumentSpec> copy = new ArrayList<>(arguments.size());
        for (ArgumentSpec argument : arguments) {
            if (argument == null) {
                throw new IllegalArgumentException("参数声明不能包含 null");
            }
            if (!argument.isRequired()) {
                throw new IllegalArgumentException("动态命令暂不支持可选参数：" + argument.getName());
            }
            if (argument.getSuggestions().size() > MAX_SUGGESTIONS) {
                throw new IllegalArgumentException(
                        "参数补全候选过多（最多 " + MAX_SUGGESTIONS + " 个）：" + argument.getName());
            }
            if (argument.getType() == ArgumentType.GREEDY_STRING && argument != arguments.get(arguments.size() - 1)) {
                // ArgumentSpec 已校验贪婪参数位置；这里保持防御性检查，避免未来绕过构造器
                throw new IllegalArgumentException("贪婪参数必须是最后一个参数：" + argument.getName());
            }
            copy.add(argument);
        }
        return Collections.unmodifiableList(copy);
    }

    private static List<DynamicCommandNode> copyChildren(List<DynamicCommandNode> children) {
        if (children == null || children.isEmpty()) {
            return Collections.emptyList();
        }
        List<DynamicCommandNode> copy = new ArrayList<>(children.size());
        List<String> seen = new ArrayList<>();
        for (DynamicCommandNode child : children) {
            if (child == null) {
                throw new IllegalArgumentException("子命令不能包含 null");
            }
            String lowerName = child.getName().toLowerCase(Locale.ROOT);
            if (seen.contains(lowerName)) {
                throw new IllegalArgumentException("同一父节点下存在同名子命令：" + child.getName());
            }
            seen.add(lowerName);
            copy.add(child);
        }
        return Collections.unmodifiableList(copy);
    }

    private static void validateArgumentNames(List<ArgumentSpec> arguments) {
        List<String> seen = new ArrayList<>();
        for (ArgumentSpec argument : arguments) {
            String lowerName = argument.getName().toLowerCase(Locale.ROOT);
            if (seen.contains(lowerName)) {
                throw new IllegalArgumentException("同一节点下存在同名参数：" + argument.getName());
            }
            seen.add(lowerName);
        }
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public List<ArgumentSpec> getArguments() {
        return arguments;
    }

    public List<DynamicCommandNode> getChildren() {
        return children;
    }
}
