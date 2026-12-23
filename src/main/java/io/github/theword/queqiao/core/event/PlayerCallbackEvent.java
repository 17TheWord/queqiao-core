package io.github.theword.queqiao.core.event;

import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.event.player.PlayerNoticeEvent;

import java.util.Objects;

/**
 * 玩家点击回调事件
 *
 * <p>由隐藏命令 {@code /queqiao callback <token>} 触发。
 * 外部对接端在可点击消息的 {@code clickEvent.run_command} 中携带该 token，
 * 玩家点击后服务端把事件以 {@code notice / player_callback} 推送给对接端，
 * 由对接端自行校验 token（绑定玩家、过期、一次性消费）并执行对应动作。
 *
 * <p>QueQiao 只负责透传 token 与玩家快照，不解释 token 内容，也不执行任何动作。
 */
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
