package io.github.theword.queqiao.core.command.builtin;

import io.github.theword.queqiao.core.command.ArgumentSpec;
import io.github.theword.queqiao.core.command.ArgumentType;
import io.github.theword.queqiao.core.command.CommandExecutionContext;
import io.github.theword.queqiao.core.command.CommandNode;
import io.github.theword.queqiao.core.event.PlayerCallbackEvent;
import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.event.model.PlayerModel;
import org.slf4j.Logger;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 内部点击回调命令：{@code /queqiao callback <token>}
 *
 * <p>该命令用于承接可点击消息中的 {@code clickEvent.run_command}：
 * <ul>
 *     <li>不出现在帮助与 Tab 补全中（{@link #isListed()} 为 false）；</li>
 *     <li>静默执行，不向聊天栏输出任何自动回执；</li>
 *     <li>所有玩家均可执行（{@link #requiresPermission()} 为 false）；</li>
 *     <li>只接受一个 token 参数，格式为 1~256 个非空白可见 ASCII 字符。</li>
 * </ul>
 *
 * <p>命令本身不解释 token，也不校验其业务有效性；它只把 token 与玩家快照包装成
 * {@link PlayerCallbackEvent} 交给事件发布器，由对接端决定绑定、过期与一次性消费。
 */
public final class CallbackCommand<NCS> extends CommandNode<NCS> {

    /**
     * 命令名
     */
    public static final String NAME = "callback";

    /**
     * token 最大长度
     */
    public static final int MAX_TOKEN_LENGTH = 256;

    private final Consumer<BaseEvent> eventPublisher;

    /**
     * 构造回调命令
     *
     * @param logger         日志实现，不得为 null
     * @param eventPublisher 事件发布器，不得为 null；只应发布回调事件
     */
    public CallbackCommand(Logger logger, Consumer<BaseEvent> eventPublisher) {
        super(logger, ArgumentSpec.required("token", ArgumentType.WORD));
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getDescription() {
        return "内部点击回调命令（由 clickEvent 触发）";
    }

    @Override
    public boolean isListed() {
        return false;
    }

    @Override
    public boolean isSilent() {
        return true;
    }

    @Override
    public boolean requiresPermission() {
        return false;
    }

    @Override
    protected void onExecute(CommandExecutionContext<NCS> context, List<String> args) {
        if (args.size() != 1) {
            logger.debug("callback 命令参数数量不正确，已忽略");
            return;
        }
        String token = args.get(0);
        if (!isValidToken(token)) {
            logger.debug("callback 命令 token 不合法，已忽略");
            return;
        }
        PlayerModel player = context.getPlayerModel();
        if (player == null) {
            logger.debug("callback 命令来源不是玩家，已忽略");
            return;
        }
        eventPublisher.accept(new PlayerCallbackEvent(player, token));
    }

    /**
     * 校验 token 是否满足协议约定
     *
     * <p>只接受 1~256 个非空白可见 ASCII 字符；这样做既避免不可见字符进入命令参数，
     * 也保证 token 不会在日志或命令回显中破坏文本布局。
     *
     * @param token 原始 token
     * @return 是否合法
     */
    public static boolean isValidToken(String token) {
        if (token == null || token.isEmpty() || token.length() > MAX_TOKEN_LENGTH) {
            return false;
        }
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c < 0x21 || c > 0x7e) {
                return false;
            }
        }
        return true;
    }
}
