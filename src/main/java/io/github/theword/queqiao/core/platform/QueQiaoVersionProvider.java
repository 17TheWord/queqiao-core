package io.github.theword.queqiao.core.platform;

/**
 * 平台上下文可选实现的鹊桥本体版本来源。旧平台无需实现。
 * 事件发布和能力声明线程只读取本地已有的版本信息，实现须支持并发读取，不等待主线程或发起网络请求。
 */
@FunctionalInterface
public interface QueQiaoVersionProvider {

    /**
     * @return 当前加载的鹊桥插件或模组版本，未知时返回 null
     */
    String getQueQiaoVersion();
}
