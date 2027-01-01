package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.command.ArgumentSpec;
import io.github.theword.queqiao.core.command.ArgumentType;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynamicCommandArgumentsTest {

    @Test
    void validatesWordAndLiteralCase() {
        DynamicCommandDefinition definition = definition(ArgumentSpec.required("name", ArgumentType.WORD));
        assertTrue(valid(definition, "probe", "abc_1+.-"));
        assertFalse(valid(definition, "PROBE", "abc"));
        assertFalse(valid(definition, "probe", "中文"));
        assertFalse(valid(definition, "probe", "\"abc\""));
        assertFalse(valid(definition, "probe", "abc def"));
        assertFalse(valid(definition, "probe", ""));
        assertFalse(valid(definition, "probe", "abc", "extra"));
    }

    @Test
    void validatesQuotedStringAndNextArgument() {
        DynamicCommandDefinition definition = definition(
                ArgumentSpec.required("text", ArgumentType.STRING),
                ArgumentSpec.required("code", ArgumentType.WORD, Arrays.asList("alpha", "beta")));
        assertTrue(valid(definition, "probe", "\"中文", "空格\"", "alpha"));
        assertTrue(valid(definition, "probe", "'a", "b'", "alpha"));
        assertTrue(valid(definition, "probe", "\"\"", "alpha"));
        assertTrue(valid(definition, "probe", "\"a\\\"b\"", "alpha"));
        assertFalse(valid(definition, "probe", "\"a\\qb\"", "alpha"));
        assertFalse(valid(definition, "probe", "\"a\"b", "alpha"));
        assertFalse(valid(definition, "probe", "\"a", "alpha"));
        assertEquals(Collections.singletonList("alpha"),
                DynamicCommandArguments.completeArguments(definition, new String[]{"probe", "\"a", "b\"", "a"}));
        assertTrue(DynamicCommandArguments.completeArguments(definition, new String[]{"probe", "\"a", "b"}).isEmpty());
    }

    @Test
    void formatsSuggestionsAsValidInput() {
        ArgumentSpec string = ArgumentSpec.required("text", ArgumentType.STRING,
                Arrays.asList("plain", "中文 空格", "a\"b", ""));
        assertEquals(Arrays.asList("plain", "\"中文 空格\"", "\"a\\\"b\"", "\"\""),
                DynamicCommandArguments.suggest(string, ""));
        assertEquals(Collections.singletonList("'中文 空格'"), DynamicCommandArguments.suggest(string, "'中"));
        assertEquals(Collections.singletonList("\"a\\\"b\""), DynamicCommandArguments.suggest(string, "\"a\\\""));
        assertEquals(Collections.singletonList("plain"),
                DynamicCommandArguments.suggest(ArgumentSpec.required("word", ArgumentType.WORD,
                        Arrays.asList("plain", "中文", "a b", "")), ""));
    }

    @Test
    void greedyAndNestedPath() {
        DynamicCommandNode child = DynamicCommandNode.of("send", null,
                Collections.singletonList(ArgumentSpec.required("message", ArgumentType.GREEDY_STRING)), null);
        DynamicCommandDefinition definition = DynamicCommandDefinition.of(
                "probe", null, true, false, CommandLifecycle.SESSION, null, Collections.singletonList(child));
        assertTrue(valid(definition, "probe", "send", "中文", "消息"));
        assertFalse(valid(definition, "probe", "SEND", "中文"));
        assertFalse(valid(definition, "probe", "send"));
        assertFalse(valid(definition, "probe"));
        assertEquals(Collections.singletonList("send"),
                DynamicCommandArguments.completeArguments(definition, new String[]{"probe", "s"}));
    }

    private static boolean valid(DynamicCommandDefinition definition, String... args) {
        return DynamicCommandArguments.isValidInvocation(definition, args);
    }

    private static DynamicCommandDefinition definition(ArgumentSpec... args) {
        return DynamicCommandDefinition.of("probe", null, true, false, CommandLifecycle.SESSION,
                Arrays.asList(args), null);
    }
}
