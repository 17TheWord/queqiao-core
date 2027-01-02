package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.response.ProtocolError;
import io.github.theword.queqiao.core.payload.PlayerQueryPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlayerQueries;

/**
 * 查询单个在线玩家（get_player），UUID 优先于昵称，纯空白视为缺失。不在线返回 404，成功返回完整 PlayerModel（含地址等字段）；平台快照可能弱一致。
 */
public final class GetPlayerApi extends PlatformApi<PlayerQueryPayload, PlayerModel> {

    private final PlayerQueries capability;

    public GetPlayerApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        this(logger, (PlayerQueries) platform);
    }

    public GetPlayerApi(Logger logger, PlayerQueries platform) {
        super(PlayerQueryPayload.class, logger, platform);
        this.capability = platform;
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.GET_PLAYER;
    }

    @Override
    protected PlayerModel doExecute(PlayerQueryPayload payload) throws ProtocolException {
        String nickname = payload.getNickname();
        String normalizedNickname = nickname == null ? null : nickname.trim();
        boolean nicknameMissing = normalizedNickname == null || normalizedNickname.isEmpty();

        if (nicknameMissing && payload.getUuid() == null) {
            throw ProtocolException.badRequest(ProtocolConstants.Message.PLAYER_QUERY_EMPTY);
        }

        String uuid = payload.getUuid() == null ? null : payload.getUuid().toString();
        PlayerModel player = requireSuccess(capability.findPlayerModel(normalizedNickname, uuid));

        if (player == null) throw ProtocolException.of(ProtocolError.INTERNAL_ERROR);
        return player;
    }
}
