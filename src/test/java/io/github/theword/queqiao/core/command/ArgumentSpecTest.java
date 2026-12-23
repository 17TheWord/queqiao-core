package io.github.theword.queqiao.core.command;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ArgumentSpec} 的参数声明契约测试
 */
class ArgumentSpecTest {

    @Test
    @DisplayName("required / optional 工厂正确设置参数名、类型与必填标记")
    void factoriesSetFields() {
        ArgumentSpec required = ArgumentSpec.required("token", ArgumentType.WORD);
        assertEquals("token", required.getName());
        assertEquals(ArgumentType.WORD, required.getType());
        assertTrue(required.isRequired());
        assertTrue(required.getSuggestions().isEmpty());

        ArgumentSpec optional = ArgumentSpec.optional("reason", ArgumentType.GREEDY_STRING);
        assertEquals("reason", optional.getName());
        assertEquals(ArgumentType.GREEDY_STRING, optional.getType());
        assertFalse(optional.isRequired());
        assertTrue(optional.getSuggestions().isEmpty());
    }

    @Test
    @DisplayName("补全候选防御性复制并保持只读")
    void suggestionsAreDefensivelyCopiedAndUnmodifiable() {
        List<String> source = new ArrayList<>(Arrays.asList("all", "none"));
        ArgumentSpec spec = ArgumentSpec.required("scope", ArgumentType.WORD, source);

        source.add("mutated");
        assertEquals(Arrays.asList("all", "none"), spec.getSuggestions(), "构造后修改原列表不得影响参数声明");
        assertThrows(
                UnsupportedOperationException.class,
                () -> spec.getSuggestions().add("x"),
                "补全候选列表必须只读");
    }

    @Test
    @DisplayName("formatForUsage 按必填/可选与贪婪类型生成用法片段")
    void formatForUsage() {
        assertEquals("<token>", ArgumentSpec.required("token", ArgumentType.WORD).formatForUsage());
        assertEquals("[reason]", ArgumentSpec.optional("reason", ArgumentType.STRING).formatForUsage());
        assertEquals("<message...>", ArgumentSpec.required("message", ArgumentType.GREEDY_STRING).formatForUsage());
        assertEquals("[extra...]", ArgumentSpec.optional("extra", ArgumentType.GREEDY_STRING).formatForUsage());
    }

    @Test
    @DisplayName("非法参数名、类型与补全候选 fail-fast")
    void invalidInputsAreRejected() {
        assertThrows(NullPointerException.class, () -> ArgumentSpec.required(null, ArgumentType.WORD));
        assertThrows(NullPointerException.class, () -> ArgumentSpec.required("token", null));
        assertThrows(IllegalArgumentException.class, () -> ArgumentSpec.required("", ArgumentType.WORD));
        assertThrows(IllegalArgumentException.class, () -> ArgumentSpec.required("   ", ArgumentType.WORD));
        assertThrows(IllegalArgumentException.class, () -> ArgumentSpec.required("a b", ArgumentType.WORD));
        assertThrows(
                IllegalArgumentException.class,
                () -> ArgumentSpec.required("scope", ArgumentType.WORD, Collections.singletonList((String) null)));
    }

    @Test
    @DisplayName("参数名两端空白会被去除")
    void nameIsTrimmed() {
        assertEquals("token", ArgumentSpec.required("  token  ", ArgumentType.WORD).getName());
    }

    @Test
    @DisplayName("值语义：同字段相等且 hashCode 一致")
    void valueEquality() {
        ArgumentSpec a = ArgumentSpec.required("scope", ArgumentType.WORD, Arrays.asList("a", "b"));
        ArgumentSpec b = ArgumentSpec.required("scope", ArgumentType.WORD, Arrays.asList("a", "b"));
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertFalse(a.equals(ArgumentSpec.optional("scope", ArgumentType.WORD, Arrays.asList("a", "b"))));
    }
}
