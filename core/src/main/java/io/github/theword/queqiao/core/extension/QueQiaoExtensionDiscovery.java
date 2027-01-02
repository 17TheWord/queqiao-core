package io.github.theword.queqiao.core.extension;

import java.util.Collection;

/**
 * 由平台提供扩展发现机制。返回非空且不含 null 的集合；发现异常使 Runtime 创建失败。不支持扩展的平台无需实现。
 *
 * @since 0.7.0-beta.3
 */
@FunctionalInterface
public interface QueQiaoExtensionDiscovery {

    /**
     * 发现当前平台上的全部扩展实例
     *
     * @return 扩展集合；没有扩展时返回空集合，<b>不得</b>返回 {@code null}
     */
    Collection<? extends QueQiaoExtension> discover();
}
