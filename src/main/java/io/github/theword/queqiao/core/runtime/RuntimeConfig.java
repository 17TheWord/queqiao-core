package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.io.ConfigDocument;
import io.github.theword.queqiao.core.config.io.ConfigFileReader;
import io.github.theword.queqiao.core.config.io.ConfigFileState;
import io.github.theword.queqiao.core.config.io.ConfigLoadResult;
import io.github.theword.queqiao.core.config.io.ConfigLoader;
import io.github.theword.queqiao.core.config.io.ConfigStore;
import io.github.theword.queqiao.core.config.io.ConfigWriteSnapshot;
import io.github.theword.queqiao.core.config.io.ConfigWriter;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;

/**
 * 单个 Runtime 的配置注册表、当前值和最近一次成功加载的文档。
 * Runtime 在启动前完成注册，在 operationLock 内串行加载。值和文档分别发布。
 */
final class RuntimeConfig {

    private final ConfigRegistry registry = new ConfigRegistry();
    private volatile Config config;
    private volatile ConfigDocument document = ConfigDocument.empty();

    RuntimeConfig() {
        ConfigKeys.registerAll(registry);
        config = new Config(registry);
    }

    ConfigRegistry registry() {
        return registry;
    }

    Config current() {
        return config;
    }

    ConfigDocument document() {
        return document;
    }

    /** 仅供受控测试或工具替换引用。已构造的协作者仍持有原实例。 */
    void replace(Config replacement) {
        if (replacement == null) {
            throw new IllegalArgumentException("Config 不能为 null");
        }
        config = replacement;
    }

    /** 原地加载。校验失败时 ConfigLoader 保留旧值，文档也不会被替换。 */
    void load(Path dataDirectory, Logger logger) {
        Path path = ConfigStore.resolveConfigPath(dataDirectory);
        ConfigFileReader.Result file = ConfigFileReader.read(path);
        ConfigFileState state = file.getState();
        boolean generate = state == ConfigFileState.MISSING || state == ConfigFileState.EMPTY;
        Config target = config;
        if (generate) {
            logger.warn("配置文件 {} 不存在或为空，将使用默认配置并生成完整配置文件。", path);
        }

        ConfigLoadResult loaded = new ConfigLoader(registry, target).load(state, file.getMap());
        document = loaded.getDocument();
        if (generate) {
            writeDefaults(path, target, logger);
        } else {
            logUnknownFields(loaded, logger);
        }
    }

    private void writeDefaults(Path path, Config target, Logger logger) {
        try {
            new ConfigWriter().write(ConfigWriteSnapshot.of(registry, target, document), path, logger);
        } catch (IOException e) {
            logger.warn("生成配置文件 {} 失败：{}", path, e.getMessage());
        }
    }

    private static void logUnknownFields(ConfigLoadResult loaded, Logger logger) {
        if (!loaded.getUnknownCorePaths().isEmpty()) {
            logger.warn("配置文件存在当前版本不支持的字段（已保留、不会生效）：{}", loaded.getUnknownCorePaths());
        }
        if (!loaded.getUnknownAddonPaths().isEmpty()) {
            logger.info("检测到 {} 个扩展配置项（已保留）：{}",
                    loaded.getUnknownAddonPaths().size(), loaded.getUnknownAddonPaths());
        }
    }
}
