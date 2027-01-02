package io.github.theword.queqiao.core.utils;

/**
 * 不解析或输出不受信任的正文。未知附属字段、嵌套内容和损坏的 JSON 也可能携带凭据。
 */
public final class LogSanitizer {
    public static final int DEFAULT_MAX_LENGTH = 1024;

    private LogSanitizer() { }

    public static String sanitize(String message) {
        return sanitize(message, DEFAULT_MAX_LENGTH);
    }

    /** 仅保留掩码及超限提示，不按正文长度分配内存。 */
    public static String sanitize(String message, int maxLength) {
        if (message == null) return "null";
        int limit = Math.max(1, maxLength);
        return "***".substring(0, Math.min(3, limit))
                + (message.length() > limit ? "...(已截断，原始长度 " + message.length() + ")" : "");
    }
}
