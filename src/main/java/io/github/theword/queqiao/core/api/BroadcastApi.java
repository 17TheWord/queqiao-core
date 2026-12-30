package io.github.theword.queqiao.core.api;

import java.util.Collections;
import java.util.Set;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.MessagePayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import org.slf4j.Logger;

/** 广播消息（broadcast，别名 send_msg），成功不返回平台数据。 */
public final class BroadcastApi extends PlatformApi<MessagePayload, Void> {

    public BroadcastApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        super(MessagePayload.class, logger, platform);
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.BROADCAST;
    }

    @Override
    public Set<String> aliases() {
        return Collections.singleton(ProtocolConstants.Api.SEND_MSG);
    }

    @Override
    protected Void doExecute(MessagePayload payload) throws ProtocolException {
        requireSuccess(platform.broadcast(payload.getMessage()));
        return null;
    }
}
