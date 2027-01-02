package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import java.util.List;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.WorldModel;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.WorldQueryPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.WorldQueries;

/** 按 get_world_list 的世界名称查询单个世界。空名称返回 400，不存在返回 404，不支持返回 503。 */
public final class GetWorldApi extends PlatformApi<WorldQueryPayload, WorldModel> {

    private final WorldQueries capability;

    public GetWorldApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        this(logger, (WorldQueries) platform);
    }

    public GetWorldApi(Logger logger, WorldQueries platform) {
        super(WorldQueryPayload.class, logger, platform);
        this.capability = platform;
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.GET_WORLD;
    }

    @Override
    protected WorldModel doExecute(WorldQueryPayload payload) throws ProtocolException {
        String name = payload.getName();
        if (isBlank(name)) {
            throw ProtocolException.badRequest(ProtocolConstants.Message.WORLD_NAME_EMPTY);
        }

        List<WorldModel> worlds = requireSuccess(capability.getWorlds());
        if (worlds == null) {
            logger.error("平台 getWorlds 返回成功但世界列表为 null");
            throw ProtocolException.internalError(ProtocolConstants.Message.INTERNAL_ERROR);
        }
        for (WorldModel world : worlds) {
            if (world != null && name.equals(world.getName())) {
                logger.debug("查询世界成功：name={}", name);
                return world;
            }
        }
        throw ProtocolException.notFound(ProtocolConstants.Message.WORLD_NOT_FOUND);
    }

    /**
     * 判断名称是否为空或仅含空白（含 Unicode 空白）
     *
     * <p>只用于输入校验，不改变名称本身：世界名按原始字符串精确匹配，
     * 避免带首尾空白的合法平台世界名无法检索。
     */
    private static boolean isBlank(String value) {
        if (value == null || value.isEmpty()) {
            return true;
        }
        for (int i = 0; i < value.length(); i++) {
            if (!Character.isWhitespace(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
