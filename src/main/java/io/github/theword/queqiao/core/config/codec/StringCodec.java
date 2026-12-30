package io.github.theword.queqiao.core.config.codec;

import io.github.theword.queqiao.core.config.exception.ConfigValidationException;

/**
 * 字符串编解码器。配置中的空字符串应显式写成 ""，而非 null。
 *
 * @since 0.6.12
 */
public final class StringCodec implements ConfigCodec<String> {

    public static final StringCodec INSTANCE = new StringCodec();

    private StringCodec() {
    }

    @Override
    public String read(String path, Object raw) {
        if (raw instanceof CharSequence) {
            return raw.toString();
        }
        throw new ConfigValidationException(path, "期望 string，实际 " + CodecSupport.describe(raw));
    }

    @Override
    public Object write(String value) {
        return value;
    }

    @Override
    public String typeName() {
        return "string";
    }

    @Override
    public String copy(String value) {
        return value;
    }
}
