package io.github.theword.queqiao.core.command.dynamic;

import io.github.theword.queqiao.core.command.ArgumentSpec;
import io.github.theword.queqiao.core.command.ArgumentType;
import io.github.theword.queqiao.core.payload.ArgumentPayload;
import io.github.theword.queqiao.core.payload.CommandNodePayload;
import io.github.theword.queqiao.core.payload.RegisterCommandPayload;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动态命令定义与负载转换测试
 */
class DynamicCommandDefinitionTest {

    @Test
    @DisplayName("合法定义可创建并完成负载往返转换")
    void validDefinitionRoundTrips() {
        DynamicCommandNode send = DynamicCommandNode.of(
                "send",
                "发送消息",
                Collections.singletonList(ArgumentSpec.required(
                        "message", ArgumentType.GREEDY_STRING, Collections.singletonList("测试"))),
                null);
        DynamicCommandDefinition definition = DynamicCommandDefinition.of(
                "qqmsg",
                "向 QQ 群发送消息",
                true,
                false,
                CommandLifecycle.SESSION,
                null,
                Collections.singletonList(send));

        assertEquals("qqmsg", definition.getName());
        assertEquals(CommandLifecycle.SESSION, definition.getLifecycle());
        assertTrue(definition.isListed());
        assertEquals(1, definition.getChildren().size());

        RegisterCommandPayload payload = DynamicCommandPayloadMapper.toPayload(definition);
        assertEquals("qqmsg", payload.getName());
        assertEquals("session", payload.getLifecycle());
        assertNull(payload.getArguments());
        assertEquals(1, payload.getChildren().size());
        assertEquals("GREEDY_STRING", payload.getChildren().get(0).getArguments().get(0).getType());

        DynamicCommandDefinition restored = DynamicCommandPayloadMapper.toDefinition(payload);
        assertEquals("qqmsg", restored.getName());
        assertEquals(CommandLifecycle.SESSION, restored.getLifecycle());
        assertEquals("send", restored.getChildren().get(0).getName());
        assertEquals("message", restored.getChildren().get(0).getArguments().get(0).getName());
    }

    @Test
    @DisplayName("默认值：listed=true、requiresPermission=false、lifecycle=CONNECTION")
    void defaultsApplied() {
        RegisterCommandPayload payload = new RegisterCommandPayload();
        payload.setName("ping");
        DynamicCommandDefinition definition = DynamicCommandPayloadMapper.toDefinition(payload);

        assertTrue(definition.isListed());
        assertEquals(false, definition.isRequiresPermission());
        assertEquals(CommandLifecycle.CONNECTION, definition.getLifecycle());
    }

    @Test
    @DisplayName("非法命令名被拒绝")
    void invalidNameRejected() {
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandDefinition.of(
                "QQMsg", null, true, false, CommandLifecycle.CONNECTION, null, null));
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandDefinition.of(
                "a b", null, true, false, CommandLifecycle.CONNECTION, null, null));
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandDefinition.of(
                new String(new char[33]).replace('\0', 'a'),
                null, true, false, CommandLifecycle.CONNECTION, null, null));
    }

    @Test
    @DisplayName("节点不能同时声明参数与子命令")
    void argumentsAndChildrenAreMutuallyExclusive() {
        DynamicCommandNode child = DynamicCommandNode.of("sub", null, null, null);
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandNode.of(
                "parent",
                null,
                Collections.singletonList(ArgumentSpec.required("arg", ArgumentType.WORD)),
                Collections.singletonList(child)));
    }

    @Test
    @DisplayName("嵌套层级与节点数量受上限约束")
    void depthAndNodeCountLimits() {
        DynamicCommandNode level3 = DynamicCommandNode.of("d", null, null, null);
        DynamicCommandNode level2 = DynamicCommandNode.of("c", null, null, Collections.singletonList(level3));
        DynamicCommandNode level1 = DynamicCommandNode.of("b", null, null, Collections.singletonList(level2));
        // root(a) -> b -> c -> d 共 4 层，合法
        DynamicCommandDefinition ok = DynamicCommandDefinition.of(
                DynamicCommandNode.of("a", null, null, Collections.singletonList(level1)),
                true, false, CommandLifecycle.CONNECTION);
        assertEquals("a", ok.getName());

        // 再多一层即超过 3 层子命令限制
        DynamicCommandNode extra = DynamicCommandNode.of("e", null, null, null);
        DynamicCommandNode tooDeep = DynamicCommandNode.of("d", null, null, Collections.singletonList(extra));
        DynamicCommandNode c2 = DynamicCommandNode.of("c", null, null, Collections.singletonList(tooDeep));
        DynamicCommandNode b2 = DynamicCommandNode.of("b", null, null, Collections.singletonList(c2));
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandDefinition.of(
                DynamicCommandNode.of("a", null, null, Collections.singletonList(b2)),
                true, false, CommandLifecycle.CONNECTION));

        List<DynamicCommandNode> many = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            many.add(DynamicCommandNode.of("n" + i, null, null, null));
        }
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandDefinition.of(
                DynamicCommandNode.of("root", null, null, many),
                true, false, CommandLifecycle.CONNECTION));
    }

    @Test
    @DisplayName("可选参数与非法参数类型被拒绝")
    void optionalAndUnknownTypeRejected() {
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandNode.of(
                "cmd",
                null,
                Collections.singletonList(ArgumentSpec.optional("arg", ArgumentType.WORD)),
                null));

        RegisterCommandPayload payload = new RegisterCommandPayload();
        payload.setName("cmd");
        ArgumentPayload argument = new ArgumentPayload("arg", "UNKNOWN", true, null);
        CommandNodePayload node = new CommandNodePayload();
        node.setName("cmd");
        node.setArguments(Collections.singletonList(argument));
        payload.setArguments(Collections.singletonList(argument));
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandPayloadMapper.toDefinition(payload));

        RegisterCommandPayload optionalPayload = new RegisterCommandPayload();
        optionalPayload.setName("cmd");
        ArgumentPayload optional = new ArgumentPayload("arg", "WORD", false, null);
        optionalPayload.setArguments(Collections.singletonList(optional));
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandPayloadMapper.toDefinition(optionalPayload));
    }

    @Test
    @DisplayName("未知生命周期被拒绝")
    void unknownLifecycleRejected() {
        assertThrows(IllegalArgumentException.class, () -> CommandLifecycle.fromString("forever"));
    }

    @Test
    @DisplayName("同层重复子命令与重复参数名被拒绝")
    void duplicateNamesRejected() {
        DynamicCommandNode a = DynamicCommandNode.of("sub", null, null, null);
        DynamicCommandNode b = DynamicCommandNode.of("sub", null, null, null);
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandNode.of(
                "root", null, null, Arrays.asList(a, b)));

        ArgumentSpec arg1 = ArgumentSpec.required("arg", ArgumentType.WORD);
        ArgumentSpec arg2 = ArgumentSpec.required("ARG", ArgumentType.WORD);
        assertThrows(IllegalArgumentException.class, () -> DynamicCommandNode.of(
                "root", null, Arrays.asList(arg1, arg2), null));
    }
}
