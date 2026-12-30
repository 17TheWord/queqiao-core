package io.github.theword.queqiao.core.utils;

import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import org.slf4j.Logger;

import java.util.Objects;

/**
 * Runtime 作用域的命令过滤和日志工具。每次读取所持配置实例的当前值；Logger 在构造时确定。
 *
 * @since 0.7.0
 */
public final class RuntimeUtils {

    private final Config config;
    private final Logger logger;

    /**
     * 构造 Runtime 作用域工具
     *
     * @param config 配置运行时状态，不得为 null
     * @param logger 日志实现，不得为 null
     */
    public RuntimeUtils(Config config, Logger logger) {
        this.config = Objects.requireNonNull(config, "config");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * 判断是否为需要忽略的命令
     *
     * <p><b>返回值语义保持不变</b>（勿改为 boolean）：
     * 该方法是面向平台适配器的公开能力，调用方依赖"空串表示忽略"这一约定。
     *
     * @param command 命令
     * @return 如果是需要忽略的命令，返回空字符串；否则返回归一化后的命令
     * @since 0.4.2
     */
    public String isIgnoredCommand(String command) {
        if (command == null) return "";

        command = command.trim();
        if (command.isEmpty()) return "";

        if (command.startsWith("/")) command = command.substring(1);

        String commandHeader = command.split(" ", 2)[0].toLowerCase();
        if (ConfigKeys.effectiveIgnoredCommands(config).contains(commandHeader)) return "";
        return command;
    }

    /**
     * DEBUG 模式 用于输出更多内容
     *
     * @param message 消息
     */
    public void debugLog(String message) {
        if (!isDebugEnabled()) {
            return;
        }
        logger.info("[DEBUG] " + message);
    }

    /**
     * DEBUG 模式 用于输出更多内容
     *
     * @param format 格式
     * @param args   参数
     */
    public void debugLog(String format, Object... args) {
        if (!isDebugEnabled()) {
            return;
        }
        logger.info("[DEBUG] " + format, args);
    }

    /**
     * 在构造日志参数前判断 debug 开关，避免关闭日志时仍计算昂贵参数。
     *
     * @return true 表示开启了 debug
     */
    public boolean isDebugEnabled() {
        return Boolean.TRUE.equals(config.get(ConfigKeys.DEBUG));
    }
}
