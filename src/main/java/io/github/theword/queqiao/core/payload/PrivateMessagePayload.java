package io.github.theword.queqiao.core.payload;

import io.github.theword.queqiao.core.utils.Tool;
import com.google.gson.JsonElement;

import java.util.UUID;

/** 私聊消息负载 */
public class PrivateMessagePayload extends MessagePayload {

    /** 目标玩家的 UUID（可为空） */
    private UUID uuid;

    /** 目标玩家的昵称（可为空） */
    private String nickname;

    public PrivateMessagePayload() {
    }

    public PrivateMessagePayload(JsonElement message, UUID uuid, String nickname) {
        super(message);
        this.uuid = uuid;
        this.nickname = nickname;
    }

    public UUID getUuid() {
        return uuid;
    }

    public void setUuid(UUID uuid) {
        this.uuid = uuid;
    }

    public String getNickname() {
        return nickname;
    }

    public void setNickname(String nickname) {
        this.nickname = nickname;
    }

    /**
     * 生成私聊日志描述，按可用昵称或 UUID 回退；包含消息内容。
     *
     * @return 描述目标与消息内容的字符串
     */
    @Override
    public String toString() {
        String tempTargetPlayerName;

        if (nickname != null && !nickname.isEmpty()) {
            if (uuid != null) {
                tempTargetPlayerName = Tool.format("@{}:{}", nickname, uuid);
            } else {
                tempTargetPlayerName = nickname;
            }
        } else if (uuid != null) {
            tempTargetPlayerName = uuid.toString();
        } else {
            tempTargetPlayerName = "Unknown player";
        }

        return Tool.format("send private message to {}: {}", tempTargetPlayerName, super.toString());
    }
}
