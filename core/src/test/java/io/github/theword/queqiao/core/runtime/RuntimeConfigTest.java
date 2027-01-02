package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.config.codec.StringCodec;
import io.github.theword.queqiao.core.config.io.ConfigDocument;
import io.github.theword.queqiao.core.config.io.ConfigFileReader;
import io.github.theword.queqiao.core.config.io.ConfigFileState;
import io.github.theword.queqiao.core.config.io.ConfigStore;
import io.github.theword.queqiao.core.config.schema.ConfigKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeConfigTest {

    private static final Logger LOGGER = Logger.jdk(RuntimeConfigTest.class.getName());

    @Test
    void missingAndEmptyFilesGenerateCoreAndAddonDefaults(@TempDir Path directory) throws IOException {
        RuntimeConfig runtime = new RuntimeConfig();
        ConfigKey<String> model = ConfigKey.builder("addons.ai.model", StringCodec.INSTANCE)
                .defaultValue("default-model").build();
        runtime.registry().register(model);
        runtime.registry().freeze();
        Config config = runtime.current();
        Path path = ConfigStore.resolveConfigPath(directory);

        runtime.load(directory, LOGGER);
        assertDefaults(runtime, path, model);

        Files.write(path, "server_name: custom\nfuture_option: retained\n".getBytes(StandardCharsets.UTF_8));
        runtime.load(directory, LOGGER);
        assertEquals("custom", config.get(ConfigKeys.SERVER_NAME));
        assertTrue(runtime.document().has("future_option"));

        Files.write(path, "# empty\n".getBytes(StandardCharsets.UTF_8));
        runtime.load(directory, LOGGER);
        assertSame(config, runtime.current());
        assertDefaults(runtime, path, model);
    }

    private static void assertDefaults(RuntimeConfig runtime, Path path, ConfigKey<String> model) {
        assertTrue(runtime.document().getRoot().isEmpty());
        assertTrue(runtime.current().isDefault(ConfigKeys.SERVER_NAME));
        assertTrue(runtime.current().isDefault(model));
        ConfigFileReader.Result file = ConfigFileReader.read(path);
        assertEquals(ConfigFileState.VALID, file.getState(), file.getErrorMessage());
        ConfigDocument generated = new ConfigDocument(file.getMap());
        assertEquals(ConfigKeys.SERVER_NAME.defaultValue(), generated.get(ConfigKeys.SERVER_NAME.getPath()));
        assertEquals(model.defaultValue(), generated.get(model.getPath()));
    }

    @Test
    void writeFailureKeepsLoadedDefaults(@TempDir Path directory) throws IOException {
        RuntimeConfig runtime = new RuntimeConfig();
        runtime.registry().freeze();
        runtime.current().set(ConfigKeys.ENABLE_TRANSLATION, true);
        // 普通文件不能作为配置目录，在生成 YAML 时稳定触发 IOException。
        Path file = Files.createFile(directory.resolve("not-a-directory"));
        runtime.load(file, LOGGER);
        assertTrue(runtime.current().isDefault(ConfigKeys.ENABLE_TRANSLATION));
        assertTrue(Files.isRegularFile(file));
    }
}
