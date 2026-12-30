package io.github.theword.queqiao.core.config.io;

import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigSnapshot;
import io.github.theword.queqiao.core.config.schema.ConfigTree;

/**
 * 供 Writer 使用的 Schema、运行时值与原始文档快照；原始文档用于保留未知字段。
 *
 * @since 0.6.12
 */
public final class ConfigWriteSnapshot {

    private final ConfigTree tree;
    private final ConfigSnapshot runtime;
    private final ConfigDocument document;

    private ConfigWriteSnapshot(ConfigTree tree, ConfigSnapshot runtime, ConfigDocument document) {
        this.tree = tree;
        this.runtime = runtime;
        this.document = document;
    }

    /**
     * 从当前对象构建快照
     *
     * @param registry Schema 注册中心
     * @param runtime  运行时值存储
     * @param document 原始文档（可为 null）
     * @return 写盘快照
     */
    public static ConfigWriteSnapshot of(ConfigRegistry registry, Config runtime, ConfigDocument document) {
        if (registry == null || runtime == null) {
            throw new IllegalArgumentException("registry 与 runtime 不能为 null");
        }
        return new ConfigWriteSnapshot(
                registry.snapshot(), runtime.snapshot(), document == null ? ConfigDocument.empty() : document);
    }

    public ConfigTree getTree() {
        return tree;
    }

    public ConfigSnapshot getRuntime() {
        return runtime;
    }

    public ConfigDocument getDocument() {
        return document;
    }
}
