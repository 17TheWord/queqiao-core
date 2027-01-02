package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import java.util.Objects;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.payload.EmptyPayload;
import io.github.theword.queqiao.core.protocol.handler.status.ServerStatusCollector;
import io.github.theword.queqiao.core.protocol.handler.status.ServerStatusResponse;

/** 查询服务器状态（get_status），无负载，仅依赖状态采集器。 */
public final class GetStatusApi extends Api<EmptyPayload, ServerStatusResponse> {

    private final ServerStatusCollector serverStatusCollector;

    public GetStatusApi(Logger logger, ServerStatusCollector serverStatusCollector) {
        super(EmptyPayload.class, logger);
        this.serverStatusCollector = Objects.requireNonNull(serverStatusCollector, "serverStatusCollector");
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.GET_STATUS;
    }

    /**
     * 通常读取最近发布的快照。初次采集或缓存失效时可能等待或同步采集本地指标；同步回退不发起 Ping。
     *
     * @param payload 空负载
     * @return 状态快照模型
     */
    @Override
    protected ServerStatusResponse doExecute(EmptyPayload payload) {
        this.logger.debug("收到 get_status 请求，返回服务器状态快照");
        return serverStatusCollector.collectStatusSnapshot();
    }
}
