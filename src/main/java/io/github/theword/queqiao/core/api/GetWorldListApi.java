package io.github.theword.queqiao.core.api;

import java.util.List;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.WorldModel;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.EmptyPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import org.slf4j.Logger;

/**
 * 查询世界列表与统计
 *
 * <p>协议名：{@code get_world_list}。无负载，与 {@code get_player_list} 一样忽略 {@code data}。
 *
 * <p>返回 {@link WorldModel} 数组；不支持的平台由 {@link AbstractPlatformContext#getWorlds()}
 * 返回 {@code UNSUPPORTED}，映射为 503。空列表是正常结果（不是 404）。
 */
public final class GetWorldListApi extends PlatformApi<EmptyPayload, List<WorldModel>> {

    public GetWorldListApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        super(EmptyPayload.class, logger, platform);
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.GET_WORLD_LIST;
    }

    @Override
    protected List<WorldModel> doExecute(EmptyPayload payload) throws ProtocolException {
        List<WorldModel> worlds = requireSuccess(platform.getWorlds());
        if (worlds == null) {
            logger.error("平台 getWorlds 返回成功但世界列表为 null");
            throw ProtocolException.internalError(ProtocolConstants.Message.INTERNAL_ERROR);
        }
        logger.debug("查询世界列表成功：共 {} 个世界", worlds.size());
        return worlds;
    }
}
