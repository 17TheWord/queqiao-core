package io.github.theword.queqiao.core.event.model;

import java.util.UUID;

/** 在线玩家列表的最小摘要（昵称与 UUID），不包含地址等完整 PlayerModel 字段。 */
public class PlayerSummaryModel {

    /** 昵称 */
    private String nickname;

    /** UUID */
    private UUID uuid;

    public PlayerSummaryModel() {
    }

    public PlayerSummaryModel(String nickname, UUID uuid) {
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
