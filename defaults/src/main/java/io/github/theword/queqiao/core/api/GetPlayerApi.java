package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.PlayerQueryPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlayerQueries;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.PlatformResultCode;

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

        // 昵称可能含玩家自定义字符，只记 UUID，避免日志里出现不可控内容
        logger.debug("查询玩家成功：uuid={}", player.getUuid());
        return player;
    }

    /**
     * {@inheritDoc}
     *
     * <p>只把 {@link PlatformResultCode#PLAYER_NOT_FOUND} 改成 404，其余结果码交回基类。
     */
    @Override
    protected ProtocolException mapPlatformResult(PlatformResult<?> result) {
        if (result.getCode() == PlatformResultCode.PLAYER_NOT_FOUND) {
            return ProtocolException.notFound(result.getMessage());
        }
        return super.mapPlatformResult(result);
    }
}
