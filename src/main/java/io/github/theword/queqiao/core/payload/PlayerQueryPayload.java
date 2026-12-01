package io.github.theword.queqiao.core.payload;

import java.util.UUID;

/**
 * 玩家查询负载
 *
 * <p>协议名：{@code get_player}。{@code nickname} 与 {@code uuid} 至少要有一个有效。
 *
 * <p><b>只用于"查询"</b>，不带消息内容——发送类接口请用 {@link PrivateMessagePayload}。
 * 两者字段刻意保持一致（同样的 {@code nickname} / {@code uuid} 语义），
 * 因此客户端可以用同一段"解析目标玩家"的代码驱动两个接口。
 */
public class PlayerQueryPayload {

    /**
     * 目标玩家昵称（可为空）
     */
    private String nickname;

    /**
     * 目标玩家 UUID（可为空）
     */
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
