package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.logging.Logger;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import io.github.theword.queqiao.core.config.io.ConfigStore;
import io.github.theword.queqiao.core.payload.RegisterCommandPayload;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 读写 custom-commands.json 中的持久化命令。跳过非法单条定义；写入复用 ConfigStore 的临时文件替换策略（不支持原子替换时降级）。
 *
 * @since 0.8.1
 */
public final class DynamicCommandStore {

    private final Path file;
    private final Gson gson;
    private final Logger logger;

    public DynamicCommandStore(Path file, Gson gson, Logger logger) {
        this.file = file;
        this.gson = gson;
        this.logger = logger;
    }

    /**
     * @return 持久化文件路径
     */
    public Path getFile() {
        return file;
    }

    /**
     * 读取持久化定义；文件缺失、IO 或 JSON 解析失败时返回空列表，单条非法定义跳过。
     *
     * @return 合法的持久化命令定义列表
     */
    public List<DynamicCommandDefinition> load() {
        if (file == null || !Files.exists(file)) {
            return Collections.emptyList();
        }
        String content;
        try {
            content = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            logger.warn("读取持久化动态命令文件失败（{}）：{}", file, e.getClass().getSimpleName());
            return Collections.emptyList();
        }
        if (content.trim().isEmpty()) {
            return Collections.emptyList();
        }

        RegisterCommandPayload[] payloads;
        try {
            payloads = gson.fromJson(content, RegisterCommandPayload[].class);
        } catch (JsonParseException e) {
            logger.warn("解析持久化动态命令文件失败（{}），已忽略：{}", file, e.getClass().getSimpleName());
            return Collections.emptyList();
        }
        if (payloads == null) {
            return Collections.emptyList();
        }

        List<DynamicCommandDefinition> result = new ArrayList<>();
        for (RegisterCommandPayload payload : payloads) {
            if (payload == null) {
                continue;
            }
            try {
                DynamicCommandDefinition definition = DynamicCommandPayloadMapper.toDefinition(payload);
                if (definition.getLifecycle() != CommandLifecycle.PERSISTENT) {
                    definition = definition.withLifecycle(CommandLifecycle.PERSISTENT);
                }
                result.add(definition);
            } catch (IllegalArgumentException e) {
                logger.warn("跳过非法的持久化动态命令定义（{}）：{}", payload.getName(), e.getClass().getSimpleName());
            }
        }
        return result;
    }

    /**
     * 保存持久化命令
     *
     * @param definitions 持久化命令定义列表，不得为 null
     * @throws IOException 写入失败
     */
    public void save(List<DynamicCommandDefinition> definitions) throws IOException {
        List<RegisterCommandPayload> payloads = new ArrayList<>();
        if (definitions != null) {
            for (DynamicCommandDefinition definition : definitions) {
                if (definition != null) {
                    payloads.add(DynamicCommandPayloadMapper.toPayload(definition));
                }
            }
        }
        String json = gson.toJson(payloads);
        ConfigStore.writeAtomically(file, json, logger);
    }
}
