package io.github.theword.queqiao.core.platform;

import java.util.Map;

/**
 * 平台上下文可选实现的内置 API 能力声明。未实现此接口的宿主仍按原方式装配。
 * 只提供已有的本地元数据，调用过程须线程安全，不执行平台动作、等待主线程或发起网络探测。
 */
@FunctionalInterface
public interface PlatformCapabilityProvider {

    /** 平台对操作的实现声明，与当前配置开关独立。 */
    enum Support {
        /** 平台明确实现该操作。 */
        SUPPORTED,
        /** 平台明确不支持该操作。 */
        UNSUPPORTED,
        /** 平台没有提供判断依据。 */
        UNKNOWN
    }

    /**
     * 按内置 API 主名声明平台支持情况。别名沿用主名，未声明的项视为未知。
     * 返回值在本次读取期间须保持稳定。
     *
     * @return 主名到平台支持情况的映射
     */
    Map<String, Support> platformApiSupport();
}
