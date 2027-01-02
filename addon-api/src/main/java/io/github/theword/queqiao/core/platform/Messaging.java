package io.github.theword.queqiao.core.platform;

import com.google.gson.JsonElement;
import io.github.theword.queqiao.core.event.model.PlayerModel;
import java.util.UUID;

/** 以 JSON 表示消息。实现负责原生组件转换与平台线程切换。 */
public interface Messaging {
    PlatformResult<Void> broadcast(JsonElement message);
    PlatformResult<Void> sendTitle(JsonElement title, JsonElement subtitle, int fadeIn, int stay, int fadeOut);
    PlatformResult<Void> sendActionBar(JsonElement message);
    PlatformResult<PlayerModel> sendPrivateMessage(String nickname, UUID uuid, JsonElement message);
}
