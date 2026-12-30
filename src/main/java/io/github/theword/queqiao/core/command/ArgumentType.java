package io.github.theword.queqiao.core.command;

/** 命令参数类型，由平台映射到原生命令 API。具体字符集和引号规则由平台实现决定。 */
public enum ArgumentType {

    /** 单个非引号词；可用字符由平台解析器决定。 */
    WORD,

    /** 单个字符串：可被引号包裹，允许包含空格 */
    STRING,

    /** 贪婪字符串：吞掉当前节点之后的所有输入 */
    GREEDY_STRING
}
