package io.github.theword.queqiao.core.api;

import java.util.List;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.WorldModel;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.WorldQueryPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import org.slf4j.Logger;

/**
 * 查询单个世界统计
 *
 * <p>协议名：{@code get_world}。按 {@code name}（与 {@code get_world_list} 返回的世界名一致）查询。
 *
 * <p>空名称/纯空白 → 400；找不到对应世界 → 404；平台不支持世界查询 → 503。
 * 实现复用 {@link AbstractPlatformContext#getWorlds()} 并在 Core 侧按名称匹配，
 * 避免为平台增加一套只查单个世界的接口。
 */
public final class GetWorldApi extends PlatformApi<WorldQueryPayload, WorldModel> {

    public GetWorldApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        super(WorldQueryPayload.class, logger, platform);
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

        List<WorldModel> worlds = requireSuccess(platform.getWorlds());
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
