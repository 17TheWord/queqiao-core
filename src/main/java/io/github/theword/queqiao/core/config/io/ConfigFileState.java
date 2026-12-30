package io.github.theword.queqiao.core.config.io;

/**
 * 区分缺失、空、有效及非法配置。非法文件不得当成空配置覆盖。
 *
 * @since 0.6.11
 */
public enum ConfigFileState {

    /**
     * 文件不存在
     *
     * <p>处理：从当前版本的模板生成，然后正常加载。
     */
    MISSING,

    /** 文件解析结果为空（空白、仅注释或显式 YAML null）；使用默认值。 */
    EMPTY,

    /**
     * 正常 YAML，根节点为 Map
     *
     * <p>处理：进入 Schema 校验与查漏补缺。
     */
    VALID,

    /** 读取/解析错误或非 Map 的非空根节点；拒绝加载，保留原文件。 */
    INVALID
}
