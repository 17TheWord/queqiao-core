package io.github.theword.queqiao.core.event;

import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.event.player.PlayerMessageEvent;

/**
 * 玩家聊天事件
 *
 * @since 0.4.0
 */
public final class PlayerChatEvent extends PlayerMessageEvent {


    private final String message;

    /**
     * 构造函数
     *
     * @param playerModel 触发事件的玩家
     * @param messageId   消息ID
     * @param rawMessage  平台提供的原始消息表示
     * @param message     消息内容
     */
    public PlayerChatEvent(PlayerModel playerModel, String messageId, String rawMessage, String message) {
        super("PlayerChatEvent", "player_chat", playerModel, messageId, rawMessage);
        this.message = message;
    }

    public String getMessage() {
        return message;
    }

}
