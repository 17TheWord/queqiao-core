package io.github.theword.queqiao.core.lifecycle;

/**
 * 由宿主交给单个 Runtime 管理的服务。构造时不取得资源。
 * start、reload、stop 在生命周期锁内串行执行，不得回调生命周期或等待该锁。
 * API 可通过构造器共享同一服务；服务须自行防护在途请求。
 */
public interface RuntimeService {
    /** 配置已加载，按注册顺序启动。 */
    void start();

    /** 配置成功提交后调用，不重复启动。 */
    default void reload() {}

    /** 连接关闭时的快速清理，可能与请求、重载和停止并发。不得等待主线程。 */
    default void onConnectionClosed(String connectionId) {}

    /** 逆序释放，包括 start 部分成功后抛错的服务。也须释放剩余连接的状态。 */
    void stop();
}
