package io.github.theword.queqiao.core.logging;

/**
 * 宿主按实例提供的日志出口。实现应支持多线程调用，不修改全局日志等级。
 * 参数依次替换字面量 {}，末尾的 Throwable 单独交给宿主。调用方负责移除敏感数据。
 */
public interface Logger {
    enum Level { DEBUG, INFO, WARN, ERROR }

    boolean isEnabled(Level level);

    /** 接收已格式化的消息，未携带异常时 cause 为 null。 */
    void log(Level level, String message, Throwable cause);

    default boolean isDebugEnabled() {
        return isEnabled(Level.DEBUG);
    }

    default void debug(String message, Object... args) { write(Level.DEBUG, message, args); }
    default void info(String message, Object... args) { write(Level.INFO, message, args); }
    default void warn(String message, Object... args) { write(Level.WARN, message, args); }
    default void error(String message, Object... args) { write(Level.ERROR, message, args); }

    default void write(Level level, String message, Object... args) {
        if (!isEnabled(level)) return;
        int count = args == null ? 0 : args.length;
        Throwable cause = count > 0 && args[count - 1] instanceof Throwable
                ? (Throwable) args[--count] : null;
        String pattern = String.valueOf(message);
        StringBuilder out = new StringBuilder();
        int start = 0;
        for (int i = 0; i < count; i++) {
            int marker = pattern.indexOf("{}", start);
            if (marker < 0) break;
            out.append(pattern, start, marker);
            String value = String.valueOf(args[i]);
            if (value.length() > 1024) value = value.substring(0, 1024) + "...";
            out.append(value.replace('\r', ' ').replace('\n', ' '));
            start = marker + 2;
        }
        log(level, out.append(pattern, start, pattern.length()).toString(), cause);
    }

    /** 独立使用的默认出口。DEBUG 对应 FINE。 */
    static Logger jdk(String name) {
        final java.util.logging.Logger target = java.util.logging.Logger.getLogger(name);
        return new Logger() {
            private java.util.logging.Level map(Level level) {
                switch (level) {
                    case DEBUG: return java.util.logging.Level.FINE;
                    case INFO: return java.util.logging.Level.INFO;
                    case WARN: return java.util.logging.Level.WARNING;
                    default: return java.util.logging.Level.SEVERE;
                }
            }

            @Override public boolean isEnabled(Level level) { return target.isLoggable(map(level)); }
            @Override public void log(Level level, String message, Throwable cause) {
                target.log(map(level), message, cause);
            }
        };
    }
}
