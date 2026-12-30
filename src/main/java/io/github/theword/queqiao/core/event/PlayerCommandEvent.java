package io.github.theword.queqiao.core.event;

import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.event.player.PlayerMessageEvent;

/**
 * 玩家命令事件
 *
 * @since 0.4.0
 */
public final class PlayerCommandEvent extends PlayerMessageEvent {

    private final String command;

    /**
     * 构造函数
     *
     * @param playerModel 触发事件的玩家
     * @param messageId   消息ID
     * @param rawMessage  平台提供的原始命令表示
     * @param command     命令内容
     */
    public PlayerCommandEvent(PlayerModel playerModel, String messageId, String rawMessage, String command) {
        super("PlayerCommandEvent", "player_command", playerModel, messageId, rawMessage);
        this.command = command;
    }

    public String getCommand() {
        return command;
    }
}
