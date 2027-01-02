package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.constant.ProtocolConstants;
import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.payload.PrivateMessagePayload;
import io.github.theword.queqiao.core.platform.AbstractPlatformContext;
import io.github.theword.queqiao.core.platform.Messaging;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.PlatformResultCode;
import io.github.theword.queqiao.core.response.PrivateMessageResponse;

/**
 * 发送私聊（send_private_msg）。昵称与 UUID 至少提供一项，UUID 优先。平台返回目标不存在时保留旧协议的 200 + playerNotFound。
 */
public final class SendPrivateMessageApi extends PlatformApi<PrivateMessagePayload, PrivateMessageResponse> {

    private final Messaging capability;

    public SendPrivateMessageApi(Logger logger, AbstractPlatformContext<?, ?, ?> platform) {
        this(logger, (Messaging) platform);
    }

    public SendPrivateMessageApi(Logger logger, Messaging platform) {
        super(PrivateMessagePayload.class, logger, platform);
        this.capability = platform;
    }

    @Override
    public String name() {
        return ProtocolConstants.Api.SEND_PRIVATE_MSG;
    }

    @Override
    protected PrivateMessageResponse doExecute(PrivateMessagePayload payload) throws ProtocolException {
        String nickname = payload.getNickname();
        String normalizedNickname = nickname == null ? null : nickname.trim();

        boolean nicknameMissing = normalizedNickname == null || normalizedNickname.isEmpty();
        if (nicknameMissing && payload.getUuid() == null) {
            PrivateMessageResponse response = PrivateMessageResponse.playerIsNull();
            throw ProtocolException.badRequest(ProtocolConstants.Message.PLAYER_QUERY_EMPTY, response);
        }

        PlatformResult<PlayerModel> result =
                capability.sendPrivateMessage(normalizedNickname, payload.getUuid(), payload.getMessage());

        if (result.getCode() == PlatformResultCode.PLAYER_NOT_FOUND) {
            // 保持迁移前的协议语义：目标玩家不存在不是协议错误，
            // 而是 200 + playerNotFound 负载（客户端依赖该负载判断结果，不能改成 400）。
            return PrivateMessageResponse.playerNotFound();
        }

        PlayerModel target = requireSuccess(result);

        if (target == null) throw ProtocolException.internalError(ProtocolConstants.Message.INTERNAL_ERROR);
        return PrivateMessageResponse.sendSuccess(target);
    }
}
