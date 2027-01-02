package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.response.ProtocolError;
import java.util.List;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.PlayerSummaryModel;
import io.github.theword.queqiao.core.payload.EmptyPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlayerQueries;

/** 查询在线玩家列表（get_player_list），忽略 data，仅返回昵称和 UUID，不分页。完整信息需单独调用 get_player。 */
public final class GetPlayerListApi extends PlatformApi<EmptyPayload, List<PlayerSummaryModel>> {

    private final PlayerQueries capability;

    public GetPlayerListApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        this(logger, (PlayerQueries) platform);
    }

    public GetPlayerListApi(Logger logger, PlayerQueries platform) {
        super(EmptyPayload.class, logger, platform);
        this.capability = platform;
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.GET_PLAYER_LIST;
    }

    @Override
    protected List<PlayerSummaryModel> doExecute(EmptyPayload payload) throws ProtocolException {
        List<PlayerSummaryModel> players = capability.getPlayerSummaries();
        if (players == null) throw ProtocolException.of(ProtocolError.INTERNAL_ERROR);
        return players;
    }
}
