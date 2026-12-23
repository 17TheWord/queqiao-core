package io.github.theword.queqiao.core.command.builtin;

import io.github.theword.queqiao.core.command.ArgumentSpec;
import io.github.theword.queqiao.core.command.ArgumentType;
import io.github.theword.queqiao.core.command.CommandNode;
import io.github.theword.queqiao.core.command.RootCommand;
import io.github.theword.queqiao.core.constant.CommandConstant;
import io.github.theword.queqiao.core.event.PlayerCallbackEvent;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.support.FakeCommandExecutionContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link CallbackCommand} 契约测试
 */
class CallbackCommandTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(CallbackCommandTest.class);

    private static PlayerModel player() {
        PlayerModel player = new PlayerModel("Steve");
        player.setUuid(UUID.fromString("123e4567-e89b-12d3-a456-426614174000"));
        return player;
    }

    private static FakeCommandExecutionContext<Object> playerContext(PlayerModel player) {
        FakeCommandExecutionContext<Object> context =
                new FakeCommandExecutionContext<>(new Object(), false);
        context.setPlayerModel(player);
        return context;
    }

    @Test
    @DisplayName("命令元数据：隐藏、静默、公开，声明单个必填 token")
    void metadata() {
        CallbackCommand<Object> command = new CallbackCommand<>(LOGGER, event -> {
        });

        assertEquals("callback", command.getName());
        assertFalse(command.isListed());
        assertTrue(command.isSilent());
        assertFalse(command.requiresPermission());
        assertEquals(
                Collections.singletonList(ArgumentSpec.required("token", ArgumentType.WORD)),
                command.getArguments());
    }

    @Test
    @DisplayName("构造器拒绝 null 事件发布器")
    void nullPublisherIsRejected() {
        assertThrows(NullPointerException.class, () -> new CallbackCommand<>(LOGGER, null));
    }

    @Test
    @DisplayName("有效 token + 玩家来源：发布携带 token 与玩家快照的 PlayerCallbackEvent，且不回执")
    void publishesCallbackEvent() {
        List<BaseEvent> events = new ArrayList<>();
        CallbackCommand<Object> command = new CallbackCommand<>(LOGGER, events::add);
        PlayerModel player = player();
        FakeCommandExecutionContext<Object> context = playerContext(player);

        int signal = command.execute(context, Collections.singletonList("click_token-123"));

        assertEquals(CommandConstant.SUCCESS_SIGNAL, signal);
        assertEquals(1, events.size());
        PlayerCallbackEvent event = (PlayerCallbackEvent) events.get(0);
        assertEquals("click_token-123", event.getToken());
        assertSame(player, event.getPlayer());
        assertEquals("PlayerCallbackEvent", event.getEventName());
        assertEquals("notice", event.getPostType());
        assertEquals("player_callback", event.getSubType());
        assertTrue(context.getReplies().isEmpty(), "callback 命令必须静默");
    }

    @Test
    @DisplayName("缺失 / 多余 / 空白 / 含空白 / 非 ASCII / 超长 token 均被静默忽略")
    void invalidArgumentsAreIgnoredSilently() {
        List<BaseEvent> events = new ArrayList<>();
        CallbackCommand<Object> command = new CallbackCommand<>(LOGGER, events::add);
        PlayerModel player = player();

        List<List<String>> badArgs = Arrays.asList(
                Collections.<String>emptyList(),
                Arrays.asList("a", "b"),
                Collections.singletonList(""),
                Collections.singletonList("   "),
                Collections.singletonList("a b"),
                Collections.singletonList("中文"),
                Collections.singletonList(repeat('a', CallbackCommand.MAX_TOKEN_LENGTH + 1)));

        for (List<String> args : badArgs) {
            FakeCommandExecutionContext<Object> context = playerContext(player);
            int signal = command.execute(context, args);

            assertEquals(CommandConstant.SUCCESS_SIGNAL, signal);
            assertTrue(context.getReplies().isEmpty(), "非法参数也应保持静默：" + args);
        }
        assertTrue(events.isEmpty(), "非法参数不得发布事件");
    }

    @Test
    @DisplayName("token 长度边界：1 与 256 个可见 ASCII 字符均接受")
    void tokenLengthBoundaries() {
        List<BaseEvent> events = new ArrayList<>();
        CallbackCommand<Object> command = new CallbackCommand<>(LOGGER, events::add);
        PlayerModel player = player();

        command.execute(playerContext(player), Collections.singletonList("a"));
        command.execute(
                playerContext(player),
                Collections.singletonList(repeat('b', CallbackCommand.MAX_TOKEN_LENGTH)));

        assertEquals(2, events.size());
    }

    @Test
    @DisplayName("非玩家来源（playerModel 为 null）：静默忽略，不发布事件")
    void nonPlayerSourceIsIgnored() {
        List<BaseEvent> events = new ArrayList<>();
        CallbackCommand<Object> command = new CallbackCommand<>(LOGGER, events::add);
        FakeCommandExecutionContext<Object> context = playerContext(null);

        int signal = command.execute(context, Collections.singletonList("token"));

        assertEquals(CommandConstant.SUCCESS_SIGNAL, signal);
        assertTrue(context.getReplies().isEmpty());
        assertTrue(events.isEmpty());
    }

    @Test
    @DisplayName("事件发布器抛异常：静默失败并返回失败信号")
    void publisherFailureIsSilent() {
        CallbackCommand<Object> command = new CallbackCommand<>(LOGGER, event -> {
            throw new IllegalStateException("publisher boom");
        });
        FakeCommandExecutionContext<Object> context = playerContext(player());

        int signal = command.execute(context, Collections.singletonList("token"));

        assertEquals(CommandConstant.FAIL_SIGNAL, signal);
        assertTrue(context.getReplies().isEmpty());
    }

    @Test
    @DisplayName("RootCommand 带事件发布器时可路由到 callback 并发布事件")
    void routedThroughRootCommand() {
        List<BaseEvent> events = new ArrayList<>();
        RootCommand<Object> root = new RootCommand<>(
                LOGGER, () -> null, () -> null, () -> null, events::add);

        CommandNode<Object> callback = null;
        for (CommandNode<Object> child : root.getChildren()) {
            if ("callback".equals(child.getName())) {
                callback = child;
            }
        }
        assertNotNull(callback, "根命令下应装配 callback 子命令");

        PlayerModel player = player();
        FakeCommandExecutionContext<Object> context = playerContext(player);
        int signal = callback.execute(context, Collections.singletonList("token"));

        assertEquals(CommandConstant.SUCCESS_SIGNAL, signal);
        assertEquals(1, events.size());
        assertEquals("token", ((PlayerCallbackEvent) events.get(0)).getToken());
    }

    @Test
    @DisplayName("isValidToken 的静态校验边界")
    void tokenValidation() {
        assertFalse(CallbackCommand.isValidToken(null));
        assertFalse(CallbackCommand.isValidToken(""));
        assertFalse(CallbackCommand.isValidToken(" "));
        assertFalse(CallbackCommand.isValidToken("a\tb"));
        assertFalse(CallbackCommand.isValidToken("中"));
        assertTrue(CallbackCommand.isValidToken("Az09._~-:/+="));
        assertTrue(CallbackCommand.isValidToken(repeat('x', CallbackCommand.MAX_TOKEN_LENGTH)));
        assertFalse(CallbackCommand.isValidToken(repeat('x', CallbackCommand.MAX_TOKEN_LENGTH + 1)));
    }

    private static String repeat(char c, int count) {
        StringBuilder builder = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            builder.append(c);
        }
        return builder.toString();
    }
}
