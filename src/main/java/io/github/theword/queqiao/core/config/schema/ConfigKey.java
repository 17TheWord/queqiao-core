package io.github.theword.queqiao.core.config.schema;

import io.github.theword.queqiao.core.config.codec.ConfigCodec;
import io.github.theword.queqiao.core.exception.config.ConfigValidationException;
import io.github.theword.queqiao.core.config.validation.ConfigValidator;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 单个配置项的定义：路径、Codec、默认值、Validator 与注释。按对象身份标识，由 Registry 保证路径唯一；配置值由 Config 存储。
 *
 * @param <T> 配置值类型
 * @since 0.6.12
 */
public final class ConfigKey<T> extends ConfigNode {

    private final ConfigCodec<T> codec;
    private final Supplier<? extends T> defaultValueSupplier;
    private final ConfigValidator<? super T> validator;

    private ConfigKey(
            String path,
            List<String> commentLines,
            ConfigCodec<T> codec,
            Supplier<? extends T> defaultValueSupplier,
            ConfigValidator<? super T> validator) {
        super(path, commentLines);
        this.codec = codec;
        this.defaultValueSupplier = defaultValueSupplier;
        this.validator = validator;
    }

    /**
     * 创建构建器
     *
     * @param path  完整点分路径（必须与现有 YAML 路径保持兼容）
     * @param codec 编解码器
     * @param <T>   值类型
     * @return 构建器
     */
    public static <T> Builder<T> builder(String path, ConfigCodec<T> codec) {
        return new Builder<>(path, codec);
    }

    /**
     * 获取经 Codec 解析、校验与复制的默认值；复制边界取决于 Codec。
     *
     * @return 默认值副本
     */
    public T defaultValue() {
        T value = codec.read(getPath(), defaultValueSupplier.get());
        validate(value);
        return codec.copy(value);
    }

    public ConfigCodec<T> getCodec() {
        return codec;
    }

    public boolean hasValidator() {
        return validator != null;
    }

    /**
     * 解析原始值并校验
     *
     * @param raw YAML 原始值
     * @return 解析后的值
     * @throws ConfigValidationException 类型不符或校验不通过
     */
    public T parse(Object raw) {
        T value = codec.read(getPath(), raw);
        validate(value);
        return value;
    }

    /**
     * 校验一个已解析的值
     *
     * @param value 值
     * @throws ConfigValidationException 校验不通过
     */
    public void validate(T value) {
        if (validator != null) {
            validator.validate(getPath(), value);
        }
    }

    /**
     * {@code ConfigKey} 构建器
     *
     * @param <T> 值类型
     */
    public static final class Builder<T> {

        private final String path;
        private final ConfigCodec<T> codec;
        private Supplier<? extends T> defaultValueSupplier;
        private ConfigValidator<? super T> validator;
        private List<String> commentLines = Collections.emptyList();

        private Builder(String path, ConfigCodec<T> codec) {
            this.path = path;
            this.codec = Objects.requireNonNull(codec, "codec");
        }

        /**
         * 指定默认值。Builder 捕获传入引用，读取时经 Codec 复制；调用方不应再修改传入的可变对象。
         *
         * @param value 默认值
         * @return 构建器
         */
        public Builder<T> defaultValue(T value) {
            this.defaultValueSupplier = () -> value;
            return this;
        }

        /**
         * 指定默认值 Supplier。每次获取默认值时调用 Supplier，再经 Codec 复制。
         *
         * @param supplier 默认值提供者
         * @return 构建器
         */
        public Builder<T> defaultValueSupplier(Supplier<? extends T> supplier) {
            this.defaultValueSupplier = Objects.requireNonNull(supplier, "supplier");
            return this;
        }

        /**
         * 指定校验器
         *
         * @param validator 校验器
         * @return 构建器
         */
        public Builder<T> validator(ConfigValidator<? super T> validator) {
            this.validator = validator;
            return this;
        }

        /**
         * 指定注释行（会写入生成的 config.yml）
         *
         * @param commentLines 注释行
         * @return 构建器
         */
        public Builder<T> comment(String... commentLines) {
            this.commentLines = lines(commentLines);
            return this;
        }

        /**
         * 构建
         *
         * @return 配置项定义
         */
        public ConfigKey<T> build() {
            if (path == null || path.trim().isEmpty()) {
                throw new IllegalArgumentException("配置项的路径不能为空");
            }
            if (defaultValueSupplier == null) {
                throw new IllegalStateException("必须为 " + path + " 指定默认值");
            }
            ConfigKey<T> key = new ConfigKey<>(path, commentLines, codec, defaultValueSupplier, validator);
            // Schema 中的默认值是程序定义，不应静默回退；在注册前暴露错误路径。
            key.defaultValue();
            return key;
        }
    }
}
