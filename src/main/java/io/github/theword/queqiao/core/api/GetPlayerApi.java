package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.PlayerQueryPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.PlatformResultCode;
import org.slf4j.Logger;

/**
 * 查询单个在线玩家
 *
 * <p>协议名：{@code get_player}。
 *
 * <p>校验规则与 {@code send_private_msg} 一致：{@code nickname} 与 {@code uuid} 至少要有一个有效，
 * {@code nickname} 使用 {@code trim()} 后判空，因此纯空白字符串视为未提供。
 * 两者同时提供时的优先级由 {@link AbstractPlatformContext#findPlayer(String, String)} 决定（UUID 优先）。
 *
 * <p><b>只能查到在线玩家</b>：底层数据源是 {@link AbstractPlatformContext#getPlayers()}，
 * 离线玩家一律返回 404。这与 {@code get_status} 里 {@code players.online} 的口径一致，
 * 但<b>不能</b>用来做"这个玩家是否注册过"的判断。
 *
 * <p><b>为什么返回完整 {@link PlayerModel}</b>：事件推送（加入 / 退出 / 聊天等）已经在给同一批
 * 客户端下发含 {@code address}、{@code is_op} 的完整快照，单查不新增暴露面；
 * 客户端也只需要认一种"玩家形状"。真正会把暴露面放大的是一口气返回全部玩家的列表接口，
 * 因此列表类协议应使用精简模型，而不是复用本接口的返回类型。
 *
 * <p><b>快照的弱一致性</b>：{@link AbstractPlatformContext#getPlayerModel(Object)} 读取实体当前状态，
 * 而本 Api 运行在 WebSocket 读线程上，取到的数值可能来自不同 tick。协议只承诺"某一时刻的近似值"。
 *
 * <p><b>为什么覆盖 {@code PLAYER_NOT_FOUND} 的映射</b>：基类默认把它归到 500，
 * 但"玩家不在线"是请求合法、目标不存在，语义上就是 404 —— 客户端需要据此区分
 * "查不到这个人"和"服务端出错"。
 */
public final class GetPlayerApi extends PlatformApi<PlayerQueryPayload, PlayerModel> {

    public GetPlayerApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        super(PlayerQueryPayload.class, logger, platform);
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
        PlayerModel player = requireSuccess(platform.findPlayerModel(normalizedNickname, uuid));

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
