package io.github.theword.queqiao.core.event.model;

import java.util.UUID;

/**
 * 玩家摘要模型
 *
 * <p>只承载"识别一个玩家"所需的最小信息：昵称与 UUID。
 * 用于 {@code get_player_list} 这类<b>列表</b>协议——列表会把数据量乘以在线人数，
 * 因此<b>刻意不包含</b> {@link PlayerModel} 里的网络地址、血量、坐标、OP 状态等字段。
 *
 * <p>需要完整信息时，客户端应对列表中的目标再调用一次 {@code get_player}，
 * 那里返回的是与事件推送一致的完整 {@link PlayerModel}。
 *
 * <p>与 {@link PlayerModel} 的关系：字段是它的严格子集，但不是它的子类——
 * 两者的序列化形状不同（{@code serializeNulls} 开启时，把父类字段置 null 仍会输出
 * {@code "address": null}），因此必须是独立类型。
 */
public class PlayerSummaryModel {

    /**
     * 昵称
     */
    private String nickname;

    /**
     * UUID
     */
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
