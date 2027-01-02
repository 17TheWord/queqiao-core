package io.github.theword.queqiao.core.translation;

import io.github.theword.queqiao.core.logging.Logger;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * 平台持有的游戏文本翻译服务，从目录加载 JSON 键值并原子发布不可变快照。构造不读盘；目录枚举失败保留旧快照，单文件错误只跳过该文件。
 *
 * @since 0.6.0
 */
public class TranslationService {

    private final Set<String> missingKeys = ConcurrentHashMap.newKeySet();

    private volatile Logger logger;

    /** 翻译文件所在目录，构造后不再变化。 */
    private final Path directory;

    /** 启用状态和翻译映射一起发布，避免读线程看到彼此不匹配的状态。 */
    private volatile TranslationState state = TranslationState.disabled();

    /**
     * 构造翻译服务，不加载任何文件。
     *
     * @param directory 翻译文件目录，不得为 null；目录不存在时视为没有翻译内容
     * @param logger    日志实现，不得为 null
     */
    public TranslationService(Path directory, Logger logger) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * @return true 表示已加载翻译条目且服务处于启用状态
     */
    public boolean isEnabled() {
        return state.enabled;
    }

    /** Runtime 启动时接管平台可能已提前创建的翻译服务，保留服务引用。 */
    public synchronized void reload(boolean enabled, Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
        reload(enabled);
    }

    /**
     * 按开关重载翻译并整体发布。关闭时不读盘；目录读取失败保留旧状态，单文件失败跳过，无有效条目时停用。
     *
     * @param enabled 是否启用翻译，对应配置项 {@code enable_translation}
     */
    public synchronized void reload(boolean enabled) {
        if (!enabled) {
            publish(TranslationState.disabled());
            logger.info("翻译功能已在配置中禁用。");
            return;
        }

        final Map<String, String> translations;
        try {
            translations = scanAndLoad(directory);
        } catch (IOException e) {
            // 本轮无法可靠读取目录时保留上一份完整状态，避免短暂 I/O 故障清空翻译。
            logger.warn("读取翻译目录失败，保留当前翻译状态：{}，原因：{}", directory, e.getClass().getSimpleName());
            return;
        }

        if (translations.isEmpty()) {
            publish(TranslationState.disabled());
            logger.warn("未加载到有效翻译内容，翻译服务已禁用。");
            return;
        }

        publish(new TranslationState(true, translations));
        logger.info("翻译服务已就绪，成功载入 {} 条翻译条目。", translations.size());
    }

    /**
     * 扫描目录并载入翻译数据。单文件错误不会冒泡到这里。
     *
     * @throws IOException 目录无法枚举时抛出；调用方保留上一份完整状态
     */
    private Map<String, String> scanAndLoad(Path folder) throws IOException {
        Map<String, String> result = new LinkedHashMap<>();
        if (Files.notExists(folder)) {
            return result;
        }
        if (!Files.isDirectory(folder)) {
            throw new IOException("翻译路径不是目录");
        }

        List<Path> files = new ArrayList<>();
        try (Stream<Path> paths = Files.list(folder)) {
            paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json"))
                    .forEach(files::add);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        files.sort(Comparator.comparing(path -> path.getFileName().toString()));

        for (Path file : files) {
            Map<String, String> fileContent = loadTranslateFile(file);
            for (Map.Entry<String, String> entry : fileContent.entrySet()) {
                if (result.containsKey(entry.getKey())) {
                    logger.warn("翻译键重复，后加载文件将覆盖前值：key={}, file={}", entry.getKey(), file.getFileName());
                }
                result.put(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    /**
     * 读取单个 JSON 翻译对象；仅接受字符串值。文件无效返回空 Map，单条非字符串值跳过。
     *
     * @param file 待读取的翻译文件
     * @return 该文件提供的键值对；文件不可用时为空 Map（非 null）
     */
    private Map<String, String> loadTranslateFile(Path file) {
        Map<String, String> data = new LinkedHashMap<>();
        try {
            String jsonContent = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            JsonElement root = new JsonParser().parse(jsonContent);
            if (root == null || !root.isJsonObject()) {
                logger.warn("加载翻译文件失败：{}，根节点必须是 JSON object", file.getFileName());
                return Collections.emptyMap();
            }

            JsonObject object = root.getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                JsonElement value = entry.getValue();
                if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                    logger.warn("跳过无效翻译条目：file={}, key={}，翻译值必须是字符串", file.getFileName(), entry.getKey());
                    continue;
                }
                data.put(entry.getKey(), value.getAsString());
            }

            if (!data.isEmpty()) {
                logger.info("加载文件成功: {} ({} 条)", file.getFileName(), data.size());
            }
        } catch (Exception e) {
            // 单文件失败只影响本文件：丢弃本次可能已解析出的部分结果，返回空 Map，
            // 让调用方继续合并其余文件。目录级失败不经过这里（见 scanAndLoad）。
            logger.warn("加载翻译文件失败: {}, 原因: {}", file.getFileName(), e.getClass().getSimpleName());
            return Collections.emptyMap();
        }
        return data;
    }

    /**
     * 按翻译键查询并格式化文本。
     *
     * <p>未启用、key 为 null 或未命中时返回 key 本身。
     *
     * @param key  翻译键，例如 {@code death.attack.player}
     * @param args 与模板中 {@code %s} / {@code %1$s} 对应的参数
     * @return 格式化后的文本，或 key 本身
     */
    public String translate(String key, Object[] args) {
        TranslationState current = state;
        if (!current.enabled || key == null) {
            return key;
        }

        String template = current.translations.get(key);
        if (template == null || template.isEmpty()) {
            if (missingKeys.add(key)) {
                logger.warn("未找到翻译内容，Key: {} (仅提示一次)", key);
            }
            return key;
        }

        if (args == null || args.length == 0 || !template.contains("%")) {
            return template;
        }

        try {
            // Minecraft 翻译文件使用 %s / %1$s 等位置参数，不能用 Tool.format 的 {} 语义替代。
            return String.format(template, args);
        } catch (Exception e) {
            logger.warn("格式化异常，Key: {}", key);
            return template;
        }
    }

    /** 停用翻译服务：发布空状态，不修改任何已发布的 Map。 */
    public synchronized void disable() {
        publish(TranslationState.disabled());
    }

    private void publish(TranslationState next) {
        state = next;
        // 刷新缺失记录，允许新状态中的补全条目生效并重新提示仍缺失的 key。
        missingKeys.clear();
    }

    /** 不可变翻译快照。Map 在构造时复制后包装，调用方无法修改已发布状态。 */
    private static final class TranslationState {
        private final boolean enabled;
        private final Map<String, String> translations;

        private TranslationState(boolean enabled, Map<String, String> translations) {
            this.enabled = enabled;
            this.translations = Collections.unmodifiableMap(new LinkedHashMap<>(translations));
        }

        private static TranslationState disabled() {
            return new TranslationState(false, Collections.<String, String>emptyMap());
        }
    }
}
