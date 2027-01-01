package io.github.theword.queqiao.core.command.dynamic;

import java.util.Locale;

/**
 * 动态命令的清理时机：CONNECTION 绑定连接（默认），SESSION 随 Runtime 存活，PERSISTENT 跨重启保留。命令业务由对接端处理。
 *
 * @since 0.8.1
 */
public enum CommandLifecycle {

    /** 随注册连接断开自动注销 */
    CONNECTION,

    /** 本次服务器启动内有效，连接断开保留，服务器关闭后消失 */
    SESSION,

    /** 持久化到文件，跨服务器重启保留 */
    PERSISTENT;

    /**
     * 解析协议 / 存储中的生命周期字符串
     *
     * <p>null 或空白按默认值 {@link #CONNECTION} 处理；其余值忽略大小写匹配枚举名。
     *
     * @param raw 原始字符串
     * @return 生命周期
     * @throws IllegalArgumentException 值无法识别时
     */
    public static CommandLifecycle fromString(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return CONNECTION;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (CommandLifecycle lifecycle : values()) {
            if (lifecycle.name().equals(normalized)) {
                return lifecycle;
            }
        }
        throw new IllegalArgumentException("未知的命令生命周期：" + raw);
    }
}
