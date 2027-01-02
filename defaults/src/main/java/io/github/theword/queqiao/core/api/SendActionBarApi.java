package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.MessagePayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.Messaging;

/** 发送 ActionBar（send_actionbar），平台不支持返回 503。 */
public final class SendActionBarApi extends PlatformApi<MessagePayload, Void> {

    private final Messaging capability;

    public SendActionBarApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        this(logger, (Messaging) platform);
    }

    public SendActionBarApi(Logger logger, Messaging platform) {
        super(MessagePayload.class, logger, platform);
        this.capability = platform;
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.SEND_ACTIONBAR;
    }

    @Override
    protected Void doExecute(MessagePayload payload) throws ProtocolException {
        requireSuccess(capability.sendActionBar(payload.getMessage()));
        return null;
    }
}
