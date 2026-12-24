package io.github.theword.queqiao.core.command.dynamic;

import java.util.Locale;

/**
 * 动态命令生命周期
 *
 * <p>描述一条动态注册命令在什么时机被清理：
 * <ul>
 *     <li>{@link #CONNECTION}：绑定注册它的 WebSocket 连接，连接断开即注销（默认）；</li>
 *     <li>{@link #SESSION}：在本次服务器启动期间保留，连接断开不注销，服务器关闭后消失；</li>
 *     <li>{@link #PERSISTENT}：持久化到数据目录，跨服务器重启保留。</li>
 * </ul>
 *
 * <p>无论哪种生命周期，命令执行时都不由 QueQiao 执行业务：玩家输入命令仍由平台原生的
 * {@code player_command} 事件广播，对接端自行解析与处理。
 *
 * @since 0.9.0
 */
public enum CommandLifecycle {

    /**
     * 随注册连接断开自动注销
     */
    CONNECTION,

    /**
     * 本次服务器启动内有效，连接断开保留，服务器关闭后消失
     */
    SESSION,

    /**
     * 持久化到文件，跨服务器重启保留
     */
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
