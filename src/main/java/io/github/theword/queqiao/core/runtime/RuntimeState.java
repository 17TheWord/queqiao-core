package io.github.theword.queqiao.core.runtime;

/**
 * Runtime 生命周期：NEW → STARTING → RUNNING → STOPPING → STOPPED，启动失败进入 FAILED。仅 NEW 可启动，终态不可复用；
 * NEW 时 shutdown 不改变状态。
 *
 * @since 0.7.0
 */
public enum RuntimeState {
    /** 已创建、尚未启动 */
    NEW,

    /** 正在启动（{@code doStart()} 执行中） */
    STARTING,

    /** 启动成功，正常运行 */
    RUNNING,

    /** 正在关闭（资源清理中） */
    STOPPING,

    /** 关闭流程已完成，不代表底层资源全部释放。明确失败见 Runtime.getShutdownFailures。 */
    STOPPED,

    /** 启动失败，已尝试清理资源，不可再次启动。 */
    FAILED
}
