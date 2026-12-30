package io.github.theword.queqiao.core.command;

import io.github.theword.queqiao.core.event.model.PlayerModel;

import java.util.Objects;

/**
 * 一次命令调用的上下文，绑定非空原生命令来源（NCS）。调用结束后不得缓存上下文或来源；跨线程访问须遵守平台规则。NCS 仅用于命令子系统。
 *
 * @param <NCS> Native Command Source，平台原生命令来源类型
 * @since 0.7.0
 */
public abstract class CommandExecutionContext<NCS> {

    /** 本次调用的非空原生命令来源，引用在调用期间不变。 */
    public final NCS nativeSource;

    /**
     * @param nativeSource 平台原生命令来源，不得为 null
     */
    protected CommandExecutionContext(NCS nativeSource) {
        this.nativeSource = Objects.requireNonNull(nativeSource, "nativeSource");
    }

    /**
     * 向当前命令调用者发送回复
     *
     * <p>"文本如何变成平台组件"由平台实现决定 —— Core 不关心是否走 JSON 转换、用什么样式。
     *
     * @param message 回执内容
     */
    public abstract void reply(String message);

    /**
     * 由平台判定当前命令来源的权限（不限定玩家）。
     *
     * @param permission 权限节点
     * @return 是否具备该权限
     */
    public abstract boolean hasPermission(String permission);

    /**
     * 获取本次调用的玩家快照；非玩家来源或默认实现返回 null。不得跨调用缓存。
     *
     * @return 玩家快照；非玩家来源或平台未提供时返回 {@code null}
     */
    public PlayerModel getPlayerModel() {
        return null;
    }
}
