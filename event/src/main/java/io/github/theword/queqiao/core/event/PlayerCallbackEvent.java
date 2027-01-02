package io.github.theword.queqiao.core.event;

import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.event.player.PlayerNoticeEvent;

import java.util.Objects;

/** 隐藏回调命令触发的 player_callback 事件，携带玩家快照和 token。token 绑定、有效期、一次性消费均由对接端校验。 */
public final class PlayerCallbackEvent extends PlayerNoticeEvent {

    private final String token;

    /**
     * 构造函数
     *
     * @param playerModel 触发回调的玩家
     * @param token       对接端生成的回调 token
     */
    public PlayerCallbackEvent(PlayerModel playerModel, String token) {
        super("PlayerCallbackEvent", "player_callback", Objects.requireNonNull(playerModel, "playerModel"));
        this.token = Objects.requireNonNull(token, "token");
    }

    /**
     * 获取回调 token
     *
     * @return 回调 token
     */
    public String getToken() {
        return token;
    }
}
