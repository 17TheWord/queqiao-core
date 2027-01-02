package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import java.util.Collections;
import java.util.Set;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.MessagePayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.Messaging;

/** 广播消息（broadcast，别名 send_msg），成功不返回平台数据。 */
public final class BroadcastApi extends PlatformApi<MessagePayload, Void> {

    private final Messaging capability;

    public BroadcastApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        this(logger, (Messaging) platform);
    }

    public BroadcastApi(Logger logger, Messaging platform) {
        super(MessagePayload.class, logger, platform);
        this.capability = platform;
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
        requireSuccess(capability.broadcast(payload.getMessage()));
        return null;
    }
}
