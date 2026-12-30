package io.github.theword.queqiao.core.config.io;

import io.github.theword.queqiao.core.config.schema.ConfigKey;
import io.github.theword.queqiao.core.config.schema.ConfigNode;
import io.github.theword.queqiao.core.config.schema.ConfigSectionNode;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.schema.ConfigTree;
import io.github.theword.queqiao.core.config.exception.ConfigValidationException;
import io.github.theword.queqiao.core.config.sync.ConfigPaths;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 将已解析文档转换为 Runtime 配置。缺失或空文件使用默认值；非法文档/字段拒绝加载，保留旧状态。不读取文件或自动写盘。
 *
 * @since 0.6.12
 */
public final class ConfigLoader {

    /** {@code addons} 扩展命名空间 */
    public static final String ADDONS_KEY = ConfigPaths.ADDONS;

    private final ConfigRegistry registry;
    private final Config runtime;

    /**
     * 构造加载器
     *
     * @param registry Schema 注册中心
     * @param runtime  运行时值存储
     */
    public ConfigLoader(ConfigRegistry registry, Config runtime) {
        if (registry == null) {
            throw new IllegalArgumentException("ConfigRegistry 不能为 null");
        }
        if (runtime == null) {
            throw new IllegalArgumentException("Config 不能为 null");
        }
        this.registry = registry;
        this.runtime = runtime;
    }

    /**
     * 加载一份已解析的配置文档
     *
     * @param state       文件状态（由 {@code ConfigFileReader} 判定）
     * @param rawDocument 已解析的根节点，可为 null
     * @return 加载结果（含未知字段信息）
     * @throws ConfigValidationException 文档结构非法、字段类型错误或校验失败
     */
    public ConfigLoadResult load(ConfigFileState state, Map<String, Object> rawDocument) {
        if (state == ConfigFileState.INVALID) {
            // 非法配置不修改 Runtime
            throw new ConfigValidationException("<config.yml>", "YAML 解析失败；原文件与运行时状态均保持不变");
        }

        if (state == ConfigFileState.MISSING || state == ConfigFileState.EMPTY) {
            runtime.load(ConfigDocument.empty());
            return new ConfigLoadResult(state, ConfigDocument.empty(), Collections.<String>emptyList(), Collections.<String>emptyList());
        }

        // 1. 文档结构校验：根必须是 Mapping，所有 key 必须是 String
        ConfigDocument document = new ConfigDocument(rawDocument);

        // Schema 快照用于文档校验；正常运行前 Registry 已冻结。
        ConfigTree schema = registry.snapshot();

        // 3. 区块结构校验：已注册区块与 addons 都必须是 Mapping
        validateSections(schema, document);
        validateAddons(document);

        // 4. 未知字段检测（只记录，不阻止提交）
        List<String> unknownCore = new ArrayList<>();
        List<String> unknownAddon = new ArrayList<>();
        collectUnknown(schema, document, unknownCore, unknownAddon);

        // 5. 一次提交（内部原子：先全部转换校验，再整份替换状态）
        runtime.load(document);

        return new ConfigLoadResult(state, document, unknownCore, unknownAddon);
    }

    /** 校验已注册区块在文档中为 Mapping；标量或列表属于配置错误。 */
    private void validateSections(ConfigTree schema, ConfigDocument document) {
        List<String> sectionPaths = new ArrayList<>();
        collectSectionPaths(schema.getRoot(), sectionPaths);
        for (String sectionPath : sectionPaths) {
            if (sectionPath.isEmpty()) {
                continue;
            }
            if (document.has(sectionPath) && !document.isSection(sectionPath)) {
                throw new ConfigValidationException(
                        sectionPath,
                        "该配置区块必须是 Mapping，实际为 " + describe(document.get(sectionPath)));
            }
        }
    }

    private void collectSectionPaths(ConfigNode node, List<String> paths) {
        if (!(node instanceof ConfigSectionNode)) {
            return;
        }
        if (!node.getPath().isEmpty()) {
            paths.add(node.getPath());
        }
        for (ConfigNode child :
                ((ConfigSectionNode) node).getChildren()) {
            collectSectionPaths(child, paths);
        }
    }

    /** 校验 {@code addons} 本身必须是 Mapping */
    private void validateAddons(ConfigDocument document) {
        if (document.has(ADDONS_KEY) && !document.isSection(ADDONS_KEY)) {
            throw new ConfigValidationException(
                    ADDONS_KEY,
                    "addons 必须是配置区块（Mapping），实际为 "
                            + describe(document.get(ADDONS_KEY)));
        }
    }

    /**
     * 收集未知字段：叶子路径集合 减去 已注册路径集合
     *
     * <p>{@code addons} 下的未知字段单独收集——它们属于 Addon，必须保留，
     * 未来 {@code sync} 也只处理核心未知字段。
     */
    private void collectUnknown(
            ConfigTree schema, ConfigDocument document, List<String> unknownCore, List<String> unknownAddon) {
        Set<String> registered = new HashSet<>();
        for (ConfigKey<?> key : schema.getKeys()) {
            registered.add(key.getPath());
        }

        for (String leafPath : document.leafPaths()) {
            if (registered.contains(leafPath)) {
                continue;
            }
            if (ADDONS_KEY.equals(leafPath) || leafPath.startsWith(ADDONS_KEY + ".")) {
                unknownAddon.add(leafPath);
            } else {
                unknownCore.add(leafPath);
            }
        }
    }

    private static String describe(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName() + "(" + value + ")";
    }
}
