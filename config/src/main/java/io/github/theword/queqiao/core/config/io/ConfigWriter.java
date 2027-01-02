package io.github.theword.queqiao.core.config.io;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.config.schema.ConfigKey;
import io.github.theword.queqiao.core.config.schema.ConfigNode;
import io.github.theword.queqiao.core.config.schema.ConfigSectionNode;
import io.github.theword.queqiao.core.config.codec.ConfigCodec;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 按 Schema 顺序渲染完整生效配置（含默认值）与注释，保留原文档未知字段。不修改 Runtime 或文档。
 *
 * @since 0.6.12
 */
public final class ConfigWriter {

    /** 缩进单位（两个空格） */
    private static final String INDENT_UNIT = "  ";

    /**
     * 渲染成 YAML 文本
     *
     * @param snapshot 写盘快照
     * @return YAML 文本
     */
    public String render(ConfigWriteSnapshot snapshot) {
        StringBuilder out = new StringBuilder();
        emitChildren(
                snapshot.getTree().getRoot().getChildren(),
                snapshot.getDocument().getRoot(),
                snapshot,
                0,
                out);
        return out.toString();
    }

    /**
     * 先渲染，再由 ConfigStore 轮换备份并以临时文件替换目标；不支持原子移动时降级普通替换。
     *
     * @param snapshot 写盘快照
     * @param target   目标文件
     * @param logger   日志实现，可为 null
     * @throws IOException 写盘失败
     */
    public void write(ConfigWriteSnapshot snapshot, Path target, Logger logger) throws IOException {
        String yaml = render(snapshot);
        ConfigStore.backupAndWriteAtomically(target, yaml, logger);
    }

    // 渲染

    private void emitChildren(
            List<ConfigNode> schemaChildren,
            Map<String, Object> documentMap,
            ConfigWriteSnapshot snapshot,
            int depth,
            StringBuilder out) {
        for (ConfigNode child : schemaChildren) {
            if (child instanceof ConfigSectionNode) {
                emitSection((ConfigSectionNode) child, snapshot, depth, out);
            } else {
                emitKey((ConfigKey<?>) child, snapshot, depth, out);
            }
        }

        // 未知字段：稳定追加到所属层级的末尾（不丢弃，也不参与 Schema）
        Set<String> knownNames = new HashSet<>();
        for (ConfigNode child : schemaChildren) {
            knownNames.add(child.getName());
        }
        for (Map.Entry<String, Object> entry : documentMap.entrySet()) {
            if (knownNames.contains(entry.getKey())) {
                continue;
            }
            emitUnknown(entry.getKey(), entry.getValue(), depth, out);
        }
    }

    private void emitSection(ConfigSectionNode section, ConfigWriteSnapshot snapshot, int depth, StringBuilder out) {
        appendBlankLines(out, section.getBlankLinesBefore());
        appendComments(out, section.getCommentLines(), depth);
        out.append(indent(depth)).append(section.getName()).append(":\n");

        Map<String, Object> documentSection = documentSectionOf(snapshot, section.getPath());
        emitChildren(section.getChildren(), documentSection, snapshot, depth + 1, out);

        appendBlankLines(out, section.getBlankLinesAfter());
    }

    private void emitKey(ConfigKey<?> key, ConfigWriteSnapshot snapshot, int depth, StringBuilder out) {
        appendComments(out, key.getCommentLines(), depth);
        String value = emitValue(key, snapshot, depth);
        out.append(indent(depth)).append(key.getName()).append(':');
        if (value.startsWith("\n")) {
            // 块形式（列表）：冒号后直接换行，避免产生尾随空格
            out.append(value);
        } else {
            out.append(' ').append(value);
        }
        out.append('\n');
    }

    /**
     * 取一个配置项的值并序列化
     *
     * <p>标量表示由 codec 决定（{@code codec.write}），Writer 不再复制一套类型系统。
     * 默认值同样会被写出——生成的 config.yml 本身就是可读文档。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private String emitValue(ConfigKey<?> key, ConfigWriteSnapshot snapshot, int depth) {
        Object value = snapshot.getRuntime().valueOf(key);
        // 通配符捕获无法直接调用 codec.write(T)，这里按 raw 类型调用（类型已由 ConfigKey 保证）
        Object raw = ((ConfigKey) key).getCodec().write(value);
        return emitYamlValue(raw, depth);
    }

    private String emitYamlValue(Object raw, int depth) {
        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            if (list.isEmpty()) {
                return "[]";
            }
            StringBuilder block = new StringBuilder();
            for (Object item : list) {
                block.append('\n').append(indent(depth + 1)).append("- ").append(scalar(item));
            }
            return block.toString();
        }
        return scalar(raw);
    }

    /** 渲染并保留原文档的未知字段（含未加载附属模块的配置）。 */
    @SuppressWarnings("unchecked")
    private void emitUnknown(String name, Object value, int depth, StringBuilder out) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setIndent(2);
        options.setIndicatorIndent(0);
        options.setPrettyFlow(true);
        options.setSplitLines(false);
        String dumped = new Yaml(options).dump(Collections.singletonMap(name, value));
        String prefix = indent(depth);
        for (String line : dumped.split("\\n", -1)) {
            if (!line.isEmpty()) {
                out.append(prefix).append(line).append('\n');
            }
        }
    }

    // 排版与标量

    private void appendComments(StringBuilder out, List<String> commentLines, int depth) {
        for (String line : commentLines) {
            if (line == null || line.isEmpty()) {
                // 不产生孤立的 "#"
                continue;
            }
            out.append(indent(depth)).append("# ").append(line).append('\n');
        }
    }

    /** 空行只在<b>这一处</b>管理，避免不同分支各加一次导致数量不可预测 */
    private void appendBlankLines(StringBuilder out, int count) {
        for (int i = 0; i < count; i++) {
            out.append('\n');
        }
    }

    private static String indent(int depth) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) {
            sb.append(INDENT_UNIT);
        }
        return sb.toString();
    }

    /** 将 YAML-safe 值渲染为标量；字符串 quoting 委托给 SnakeYAML，避免类型误判。 */
    private static String scalar(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Boolean || value instanceof Number) {
            return value.toString();
        }
        String text = value.toString();
        if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return doubleQuote(text);
        }
        return representWithSnakeYaml(text);
    }

    /** 用 SnakeYAML 生成字符串标量；多行表示退回双引号形式。 */
    private static String representWithSnakeYaml(String text) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        String dumped = new Yaml(options).dump(Collections.singletonMap("k", text));

        String prefix = "k: ";
        if (!dumped.startsWith(prefix)) {
            return doubleQuote(text);
        }
        String remainder = dumped.substring(prefix.length());
        int newline = remainder.indexOf('\n');
        if (newline < 0) {
            return doubleQuote(text);
        }
        String scalar = remainder.substring(0, newline);
        if (remainder.indexOf('\n', newline + 1) >= 0) {
            // dump 出多行（折行 / 块标量）→ 用确定性的双引号形式
            return doubleQuote(text);
        }
        return scalar;
    }

    private static String doubleQuote(String text) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\':
                    sb.append("\\\\");
                    break;
                case '"':
                    sb.append("\\\"");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    /** 取文档中某个区块的原始映射（不存在时返回空映射） */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> documentSectionOf(ConfigWriteSnapshot snapshot, String path) {
        Object value = snapshot.getDocument().get(path);
        return value instanceof Map ? (Map<String, Object>) value : Collections.<String, Object>emptyMap();
    }
}
