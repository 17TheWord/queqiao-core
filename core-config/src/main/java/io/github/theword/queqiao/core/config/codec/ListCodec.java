package io.github.theword.queqiao.core.config.codec;

import io.github.theword.queqiao.core.exception.config.ConfigValidationException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 字符串列表编解码器。复制时返回新列表；需要空列表请使用 []。
 *
 * @since 0.6.12
 */
public final class ListCodec implements ConfigCodec<List<String>> {

    public static final ListCodec INSTANCE = new ListCodec();

    private ListCodec() {
    }

    @Override
    public List<String> read(String path, Object raw) {
        if (!(raw instanceof List)) {
            throw new ConfigValidationException(path, "期望 list，实际 " + CodecSupport.describe(raw));
        }

        List<String> result = new ArrayList<>();
        int index = 0;
        for (Object element : (List<?>) raw) {
            if (element == null) {
                throw new ConfigValidationException(path, "列表元素 " + index + " 不能为 null");
            }
            if (!(element instanceof CharSequence)) {
                throw new ConfigValidationException(
                        path, "列表元素期望 string，实际 " + CodecSupport.describe(element));
            }
            result.add(element.toString());
            index++;
        }
        return result;
    }

    @Override
    public Object write(List<String> value) {
        return value == null ? Collections.emptyList() : new ArrayList<>(value);
    }

    @Override
    public String typeName() {
        return "list of string";
    }

    @Override
    public List<String> copy(List<String> value) {
        return value == null ? new ArrayList<String>() : new ArrayList<>(value);
    }
}
