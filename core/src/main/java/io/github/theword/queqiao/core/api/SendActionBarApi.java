package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.MessagePayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import org.slf4j.Logger;

/** 发送 ActionBar（send_actionbar），平台不支持返回 503。 */
public final class SendActionBarApi extends PlatformApi<MessagePayload, Void> {

    public SendActionBarApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        super(MessagePayload.class, logger, platform);
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.SEND_ACTIONBAR;
    }

    @Override
    protected Void doExecute(MessagePayload payload) throws ProtocolException {
        requireSuccess(platform.sendActionBar(payload.getMessage()));
        return null;
    }
}
