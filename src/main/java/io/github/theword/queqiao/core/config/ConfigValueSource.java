package io.github.theword.queqiao.core.config;

/**
 * 配置值来源：默认值或用户显式提供。用户值即使等于默认值，来源仍为 USER。
 *
 * @since 0.6.12
 */
public enum ConfigValueSource {

    /** 值来自 {@code ConfigKey} 声明的默认值（用户文件中不存在该字段） */
    DEFAULT,

    /** 值来自用户配置（或运行时显式 {@code set}） */
    USER
}
