package io.github.theword.queqiao.core.event;

import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.event.model.TranslateModel;
import io.github.theword.queqiao.core.event.player.PlayerNoticeEvent;

/**
 * 玩家死亡事件
 *
 * @since 0.4.0
 */
public final class PlayerDeathEvent extends PlayerNoticeEvent {

    /**
     * 死亡信息数据模型。
     * <p>
     * ️ <b>重大变更：</b> 自 0.6.0 起，为了支持多语言翻译，
     * 该字段类型由 {@code DeathModel} 变更为 {@link TranslateModel}。
     * </p>
     *
     * @see TranslateModel
     * @since 0.6.0
     */
    private final TranslateModel death;

    /**
     * 构造玩家死亡事件，使用 TranslateModel 描述死亡消息。
     *
     * @param playerModel 触发事件的玩家
     * @param deathModel  死亡信息的翻译模型
     */
    public PlayerDeathEvent(PlayerModel playerModel, TranslateModel deathModel) {
        super("PlayerDeathEvent", "player_death", playerModel);
        this.death = deathModel;
    }

    public TranslateModel getDeath() {
        return death;
    }

}
