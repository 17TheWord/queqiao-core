package io.github.theword.queqiao.core.payload;

import java.util.UUID;

/** get_player 查询负载；昵称、UUID 至少提供一项，不含消息内容。 */
public class PlayerQueryPayload {

    /** 目标玩家昵称（可为空） */
    private String nickname;

    /** 目标玩家 UUID（可为空） */
    private UUID uuid;

    public PlayerQueryPayload() {
    }

    public PlayerQueryPayload(String nickname, UUID uuid) {
        this.nickname = nickname;
        this.uuid = uuid;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    public UUID getUuid() {
        return uuid;
    }

    public void setUuid(UUID uuid) {
        this.uuid = uuid;
    }
}
