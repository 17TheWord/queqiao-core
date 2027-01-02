package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import java.util.List;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.WorldModel;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.EmptyPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.WorldQueries;

/** 查询世界列表（get_world_list），忽略 data。平台不支持返回 503，空列表为正常结果。 */
public final class GetWorldListApi extends PlatformApi<EmptyPayload, List<WorldModel>> {

    private final WorldQueries capability;

    public GetWorldListApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        this(logger, (WorldQueries) platform);
    }

    public GetWorldListApi(Logger logger, WorldQueries platform) {
        super(EmptyPayload.class, logger, platform);
        this.capability = platform;
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.GET_WORLD_LIST;
    }

    @Override
    protected List<WorldModel> doExecute(EmptyPayload payload) throws ProtocolException {
        List<WorldModel> worlds = requireSuccess(capability.getWorlds());
        if (worlds == null) {
            logger.error("平台 getWorlds 返回成功但世界列表为 null");
            throw ProtocolException.internalError(ProtocolConstants.Message.INTERNAL_ERROR);
        }
        logger.debug("查询世界列表成功：共 {} 个世界", worlds.size());
        return worlds;
    }
}
