package io.github.theword.queqiao.core.command.dynamic;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import io.github.theword.queqiao.core.config.io.ConfigStore;
import io.github.theword.queqiao.core.payload.RegisterCommandPayload;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 动态命令持久化存储
 *
 * <p>把 {@link CommandLifecycle#PERSISTENT} 命令保存到数据目录下的
 * {@code custom-commands.json}，启动时加载。文件内容为注册负载数组，与协议
 * {@code register_command} 的 {@code data} 结构一致。
 *
 * <p>加载采取"尽力恢复"策略：单条非法定义记录告警并跳过，不影响其它命令与服务器启动；
 * 写入复用 {@link ConfigStore#writeAtomically(Path, String, Logger)} 的原子替换保证。
 *
 * @since 0.9.0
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
     * 加载持久化命令
     *
     * <p>文件不存在、为空、格式错误或单条定义非法时返回空列表 / 跳过非法项，不抛异常。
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
            logger.warn("读取持久化动态命令文件失败（{}）：{}", file, e.getMessage());
            return Collections.emptyList();
        }
        if (content.trim().isEmpty()) {
            return Collections.emptyList();
        }

        RegisterCommandPayload[] payloads;
        try {
            payloads = gson.fromJson(content, RegisterCommandPayload[].class);
        } catch (JsonParseException e) {
            logger.warn("解析持久化动态命令文件失败（{}），已忽略：{}", file, e.getMessage());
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
                logger.warn("跳过非法的持久化动态命令定义（{}）：{}", payload.getName(), e.getMessage());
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
