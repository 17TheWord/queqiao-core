package io.github.theword.queqiao.core.websocket;

/**
 * 自动（onClose）与手动重连的统一原因。onError 仅记录，不重复安排重连。
 *
 * @since 0.6.11
 */
public enum ReconnectReason {

    /** 连接层关闭（含连接失败、异常关闭、心跳超时被库关闭） */
    REMOTE_CLOSE,

    /** 手动触发（管理员命令） */
    MANUAL
}
