package io.github.theword.queqiao.core.command;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 命令参数声明
 *
 * <p>不可变值对象：描述命令节点期望的一个参数（名称、类型、是否必填、可选静态补全候选）。
 * 平台适配层用它生成参数节点（如 Brigadier 的 {@code ArgumentBuilder}）与补全建议；
 * Core 只用它生成帮助中的用法文本，不负责按平台规则解析输入。
 *
 * <p><b>只做声明，不做语义校验</b>：参数数量、引号与转义均由平台命令 API 解析；
 * 具体的参数取值校验仍由命令节点在 {@code onExecute} 中完成。
 */
public final class ArgumentSpec {

    private final String name;
    private final ArgumentType type;
    private final boolean required;
    private final List<String> suggestions;

    private ArgumentSpec(String name, ArgumentType type, boolean required, List<String> suggestions) {
        Objects.requireNonNull(name, "参数名不能为 null");
        Objects.requireNonNull(type, "参数类型不能为 null");
        String trimmed = name.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("参数名不能为空白");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isWhitespace(trimmed.charAt(i))) {
                throw new IllegalArgumentException("参数名不能包含空白字符：" + name);
            }
        }
        this.name = trimmed;
        this.type = type;
        this.required = required;
        this.suggestions = copySuggestions(suggestions);
    }

    /**
     * 声明必填参数（无补全候选）
     *
     * @param name 参数名
     * @param type 参数类型
     * @return 参数声明
     */
    public static ArgumentSpec required(String name, ArgumentType type) {
        return new ArgumentSpec(name, type, true, Collections.<String>emptyList());
    }

    /**
     * 声明必填参数（带静态补全候选）
     *
     * @param name        参数名
     * @param type        参数类型
     * @param suggestions 补全候选
     * @return 参数声明
     */
    public static ArgumentSpec required(String name, ArgumentType type, List<String> suggestions) {
        return new ArgumentSpec(name, type, true, suggestions);
    }

    /**
     * 声明可选参数（无补全候选）
     *
     * @param name 参数名
     * @param type 参数类型
     * @return 参数声明
     */
    public static ArgumentSpec optional(String name, ArgumentType type) {
        return new ArgumentSpec(name, type, false, Collections.<String>emptyList());
    }

    /**
     * 声明可选参数（带静态补全候选）
     *
     * @param name        参数名
     * @param type        参数类型
     * @param suggestions 补全候选
     * @return 参数声明
     */
    public static ArgumentSpec optional(String name, ArgumentType type, List<String> suggestions) {
        return new ArgumentSpec(name, type, false, suggestions);
    }

    private static List<String> copySuggestions(List<String> suggestions) {
        if (suggestions == null || suggestions.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> copy = new ArrayList<>(suggestions.size());
        for (String suggestion : suggestions) {
            if (suggestion == null) {
                throw new IllegalArgumentException("补全候选不能包含 null");
            }
            copy.add(suggestion);
        }
        return Collections.unmodifiableList(copy);
    }

    /**
     * 获取参数名
     *
     * @return 参数名
     */
    public String getName() {
        return name;
    }

    /**
     * 获取参数类型
     *
     * @return 参数类型
     */
    public ArgumentType getType() {
        return type;
    }

    /**
     * 是否为必填参数
     *
     * @return 必填返回 true，可选返回 false
     */
    public boolean isRequired() {
        return required;
    }

    /**
     * 获取补全候选
     *
     * @return 只读的补全候选列表；没有候选时为空列表
     */
    public List<String> getSuggestions() {
        return suggestions;
    }

    /**
     * 生成帮助中的用法片段
     *
     * <p>必填参数用尖括号，可选参数用方括号；贪婪字符串在名称后加 {@code ...}。
     * 例如 {@code <token>}、{@code [reason]}、{@code <message...>}。
     *
     * @return 用法片段
     */
    public String formatForUsage() {
        String display = type == ArgumentType.GREEDY_STRING ? name + "..." : name;
        return required ? "<" + display + ">" : "[" + display + "]";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ArgumentSpec)) {
            return false;
        }
        ArgumentSpec that = (ArgumentSpec) o;
        return required == that.required
                && name.equals(that.name)
                && type == that.type
                && suggestions.equals(that.suggestions);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, type, required, suggestions);
    }

    @Override
    public String toString() {
        return "ArgumentSpec{"
                + "name='" + name + '\''
                + ", type=" + type
                + ", required=" + required
                + ", suggestions=" + suggestions
                + '}';
    }
}
