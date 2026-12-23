package io.github.theword.queqiao.core.event;

import io.github.theword.queqiao.core.event.model.PlayerModel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link PlayerCallbackEvent} 数据模型测试
 */
class PlayerCallbackEventTest {

    @Test
    @DisplayName("事件名称 / 类型 / 子类型 / token 与玩家数据")
    void fields() {
        PlayerModel player = new PlayerModel("Alex");
        player.setUuid(UUID.fromString("123e4567-e89b-12d3-a456-426614174000"));

        PlayerCallbackEvent event = new PlayerCallbackEvent(player, "token-abc");

        assertEquals("PlayerCallbackEvent", event.getEventName());
        assertEquals("notice", event.getPostType());
        assertEquals("player_callback", event.getSubType());
        assertEquals("token-abc", event.getToken());
        assertSame(player, event.getPlayer());
    }

    @Test
    @DisplayName("playerModel / token 为 null 时 fail-fast")
    void nullFieldsAreRejected() {
        assertThrows(NullPointerException.class, () -> new PlayerCallbackEvent(null, "token"));
        assertThrows(NullPointerException.class, () -> new PlayerCallbackEvent(new PlayerModel("Alex"), null));
    }
}
