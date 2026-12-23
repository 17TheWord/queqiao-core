package io.github.theword.queqiao.core.command;

/**
 * 命令参数类型
 *
 * <p>只描述参数在 Core 层的语义，不绑定任何平台类型；平台适配层负责映射到自己的命令 API
 * （例如 Brigadier 的 {@code StringArgumentType}）。
 *
 * <ul>
 *     <li>{@link #WORD}：单个不含空白的词；</li>
 *     <li>{@link #STRING}：单个可含空格的字符串；</li>
 *     <li>{@link #GREEDY_STRING}：吞掉剩余全部输入的字符串。</li>
 * </ul>
 */
public enum ArgumentType {

    /**
     * 单个词：不含空白字符
     */
    WORD,

    /**
     * 单个字符串：可被引号包裹，允许包含空格
     */
    STRING,

    /**
     * 贪婪字符串：吞掉当前节点之后的所有输入
     */
    GREEDY_STRING
}
