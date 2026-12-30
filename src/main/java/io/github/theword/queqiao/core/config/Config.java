package io.github.theword.queqiao.core.config;

import io.github.theword.queqiao.core.config.codec.ConfigCodec;
import io.github.theword.queqiao.core.config.exception.ConfigValidationException;
import io.github.theword.queqiao.core.config.io.ConfigDocument;
import io.github.theword.queqiao.core.config.schema.ConfigKey;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 类型安全的运行时配置值存储，不负责文件读写。Key 必须属于本 Registry；值通过 Codec 复制，状态原子发布。
 * set/reset 使用 CAS，load 校验整份文档后整体替换，失败保留旧状态；set 不自动落盘。
 *
 * @since 0.6.12
 */
public final class Config {

    private final ConfigRegistry registry;
    private final AtomicReference<State> stateRef;

    /**
     * 构造运行时值存储
     *
     * @param registry Schema 注册中心
     */
    public Config(ConfigRegistry registry) {
        if (registry == null) {
            throw new IllegalArgumentException("ConfigRegistry 不能为 null");
        }
        this.registry = registry;
        this.stateRef = new AtomicReference<>(new State(Collections.<ConfigKey<?>, ValueEntry>emptyMap()));
    }

    // 读取

    /**
     * 读取生效值
     *
     * <p>字段缺失时返回默认值（不是 null）。可变类型返回<b>副本</b>，
     * 修改返回值不会影响内部状态。
     *
     * @param key 配置项
     * @param <T> 值类型
     * @return 生效值副本
     * @throws ConfigValidationException key 不属于本 Runtime 的 Registry
     */
    public <T> T get(ConfigKey<T> key) {
        requireRegistered(key);
        ValueEntry entry = stateRef.get().entries.get(key);
        if (entry == null) {
            return key.defaultValue();
        }
        return key.getCodec().copy(cast(entry.value));
    }

    /**
     * 判断字段是否由用户显式提供；缺失时 get 仍返回默认值。
     *
     * @param key 配置项
     * @return true 表示值来源于用户配置
     */
    public boolean contains(ConfigKey<?> key) {
        requireRegistered(key);
        ValueEntry entry = stateRef.get().entries.get(key);
        return entry != null && entry.source == ConfigValueSource.USER;
    }

    /**
     * 判断值是否来自默认值，而非比较值是否等于默认值。
     *
     * @param key 配置项
     * @return true 表示值来源于默认值
     */
    public boolean isDefault(ConfigKey<?> key) {
        requireRegistered(key);
        ValueEntry entry = stateRef.get().entries.get(key);
        return entry == null || entry.source == ConfigValueSource.DEFAULT;
    }

    // 修改

    /**
     * 按 Key 归属、Codec 与 Validator 校验后保存值；失败保留旧值，不自动落盘。
     *
     * @param key   配置项
     * @param value 新值
     * @param <T>   值类型
     * @throws ConfigValidationException 类型不符或校验不通过
     */
    public <T> void set(ConfigKey<T> key, T value) {
        requireRegistered(key);
        T normalized = normalizeAndValidate(key, value);
        T stored = key.getCodec().copy(normalized);
        update(entries -> entries.put(key, new ValueEntry(stored, ConfigValueSource.USER)));
    }

    /**
     * 恢复默认值副本及 DEFAULT 来源，contains 返回 false。
     *
     * @param key 配置项
     * @param <T> 值类型
     */
    public <T> void reset(ConfigKey<T> key) {
        requireRegistered(key);
        T defaultValue = key.defaultValue();
        update(entries -> entries.put(key, new ValueEntry(defaultValue, ConfigValueSource.DEFAULT)));
    }

    // 批量加载（原子）

    /**
     * 从已解析文档整体加载配置。缺失字段使用默认值，存在但非法的字段使本次加载失败并保留旧状态。
     *
     * @param document 已解析的配置文档，可为 null（等价于空文档）
     * @throws ConfigValidationException 存在类型错误或校验失败的字段
     */
    public void load(Map<String, Object> document) {
        load(new ConfigDocument(document));
    }

    /**
     * 用一份已解析的配置文档原子替换运行时状态
     *
     * <p>与 {@link #load(Map)} 等价，但走的是统一的路径解析入口（{@link ConfigDocument}），
     * 避免出现第二套路径遍历逻辑。
     *
     * @param document 已解析的配置文档，可为 null（等价于空文档）
     * @throws ConfigValidationException 存在类型错误或校验失败的字段
     */
    public void load(ConfigDocument document) {
        ConfigDocument source = document == null ? ConfigDocument.empty() : document;

        Map<ConfigKey<?>, ValueEntry> next = new LinkedHashMap<>();
        for (ConfigKey<?> key : registry.snapshot().getKeys()) {
            next.put(key, buildEntry(key, source));
        }

        // 全部成功后才替换——上面任何一步抛异常都不会走到这里
        stateRef.set(new State(next));
    }

    /**
     * @return 已注册配置项数量
     */
    public int size() {
        return registry.size();
    }

    /**
     * 取当前状态的<b>不可变快照</b>
     *
     * <p>供 Writer 等长操作使用：它们只处理快照，因此不会被并发的 {@code set}/{@code load} 影响，
     * 也不会长时间持锁。
     *
     * @return 运行时快照
     */
    public ConfigSnapshot snapshot() {
        State state = stateRef.get();
        Map<ConfigKey<?>, Object> values = new LinkedHashMap<>();
        Set<ConfigKey<?>> userKeys = new LinkedHashSet<>();
        for (Map.Entry<ConfigKey<?>, ValueEntry> entry : state.entries.entrySet()) {
            values.put(entry.getKey(), entry.getValue().value);
            if (entry.getValue().source == ConfigValueSource.USER) {
                userKeys.add(entry.getKey());
            }
        }
        return new ConfigSnapshot(values, userKeys);
    }

    // 内部实现

    /** 为 Key 构建值条目：缺失使用默认值；显式 null 不接受。 */
    private <T> ValueEntry buildEntry(ConfigKey<T> key, ConfigDocument document) {
        if (!document.has(key.getPath())) {
            return new ValueEntry(key.defaultValue(), ConfigValueSource.DEFAULT);
        }

        Object raw = document.get(key.getPath());
        if (raw == null) {
            throw new ConfigValidationException(
                    key.getPath(), "值不能为 null（非 Optional 配置项不接受 null）");
        }

        T parsed = key.getCodec().read(key.getPath(), raw);
        T normalized = normalizeAndValidate(key, parsed);
        return new ValueEntry(key.getCodec().copy(normalized), ConfigValueSource.USER);
    }

    /** codec 解析（类型一致性）+ validator 校验；任何失败都抛异常且不改状态 */
    private <T> T normalizeAndValidate(ConfigKey<T> key, T value) {
        T normalized = key.getCodec().read(key.getPath(), value);
        key.validate(normalized);
        return normalized;
    }

    /** 按对象身份校验 Key 属于当前 Registry，不支持仅路径相同的其他 Key。 */
    private void requireRegistered(ConfigKey<?> key) {
        if (key == null) {
            throw new IllegalArgumentException("配置项不能为 null");
        }
        if (registry.findByPath(key.getPath()) != key) {
            throw new ConfigValidationException(key.getPath(), "该配置项不属于当前 Config 的 Registry");
        }
    }

    /** CAS 替换状态（无锁） */
    private void update(Consumer<Map<ConfigKey<?>, ValueEntry>> mutator) {
        while (true) {
            State current = stateRef.get();
            Map<ConfigKey<?>, ValueEntry> next = new LinkedHashMap<>(current.entries);
            mutator.accept(next);
            if (stateRef.compareAndSet(current, new State(next))) {
                return;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object value) {
        return (T) value;
    }

    /**
     * 供测试与调试使用的值快照描述
     *
     * @return 形如 {@code websocket_server.port=8080(USER)} 的列表
     */
    public List<String> describeEntries() {
        List<String> result = new ArrayList<>();
        for (Map.Entry<ConfigKey<?>, ValueEntry> entry : stateRef.get().entries.entrySet()) {
            result.add(entry.getKey().getPath() + "=" + entry.getValue().value + "(" + entry.getValue().source + ")");
        }
        return result;
    }

    /** 不可变运行时状态 */
    private static final class State {

        private final Map<ConfigKey<?>, ValueEntry> entries;

        private State(Map<ConfigKey<?>, ValueEntry> entries) {
            this.entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        }
    }

    /** 单个配置项的值条目 */
    private static final class ValueEntry {

        private final Object value;
        private final ConfigValueSource source;

        private ValueEntry(Object value, ConfigValueSource source) {
            this.value = value;
            this.source = source;
        }
    }
}
