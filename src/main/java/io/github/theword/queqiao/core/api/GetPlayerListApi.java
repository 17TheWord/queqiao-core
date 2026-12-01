package io.github.theword.queqiao.core.api;

import java.util.List;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.PlayerSummaryModel;
import io.github.theword.queqiao.core.payload.EmptyPayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import org.slf4j.Logger;

/**
 * 查询在线玩家列表
 *
 * <p>协议名：{@code get_player_list}。无负载——与 {@code get_status} 一样，
 * 请求里的 {@code data} 字段会被忽略（客户端习惯性发送 {@code "data": {}} 或 {@code null}）。
 *
 * <p><b>只返回在线玩家</b>：数据源是 {@link AbstractPlatformContext#getPlayers()}，
 * 没有分页——在线人数受服务端槽位上限约束，且每个元素只有昵称与 UUID，
 * 整体体积很小。若将来确实需要分页，应作为新协议引入，而不是给本协议加参数。
 *
 * <p><b>为什么返回 {@link PlayerSummaryModel} 而不是 {@link
 * io.github.theword.queqiao.core.event.model.PlayerModel}</b>：
 * 列表会把暴露面乘以在线人数。完整快照含 {@code address}（玩家 IP）、{@code is_op}、
 * 坐标与血量，一次性下发全部在线玩家的这些字段，比单查与事件推送的风险高一个量级。
 * 客户端若需要某个玩家的完整信息，应对其再调用 {@code get_player}。
 *
 * <p>日志级别为 debug：该接口可能被高频轮询（如面板/机器人定时拉取）。
 */
public final class GetPlayerListApi extends PlatformApi<EmptyPayload, List<PlayerSummaryModel>> {

    public GetPlayerListApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        super(EmptyPayload.class, logger, platform);
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.GET_PLAYER_LIST;
    }

    @Override
    protected List<PlayerSummaryModel> doExecute(EmptyPayload payload) {
        List<PlayerSummaryModel> players = platform.getPlayerSummaries();
        this.logger.debug("收到 get_player_list 请求，返回 {} 名在线玩家", players.size());
        return players;
    }
}
