package io.github.theword.queqiao.core.utils;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 递归遮蔽 JSON 对象或数组中已知敏感字段，并截断正文。纯文本、非法 JSON 或未知字段不保证脱敏，截断也不是隐私保证。
 *
 * @since 0.6.11
 */
public final class LogSanitizer {

    /** 默认正文保留长度（不计截断提示）。 */
    public static final int DEFAULT_MAX_LENGTH = 1024;

    /** 需要脱敏的字段名（小写匹配） */
    private static final Set<String> SENSITIVE_FIELD_NAMES = new HashSet<>(Arrays.asList(
            "access_token", "authorization", "token", "password", "passwd", "secret", "api_key", "apikey"));

    private static final String MASKED_VALUE = "***";

    private static final String NULL_PLACEHOLDER = "null";

    private LogSanitizer() {
    }

    /**
     * 按已知 JSON 字段尽力脱敏，并按默认正文长度截断。
     *
     * @param rawJsonMessage 原始文本，允许为 null
     * @return 尽力脱敏并截断的文本（可能仍含敏感内容）
     */
    public static String sanitize(String rawJsonMessage) {
        return sanitize(rawJsonMessage, DEFAULT_MAX_LENGTH);
    }

    /**
     * 按已知 JSON 字段尽力脱敏，并截断正文。
     *
     * @param rawJsonMessage 原始文本，允许为 null
     * @param maxLength      正文保留长度上限（不计后缀），小于 1 时按 1 处理
     * @return 尽力脱敏并截断的文本（可能仍含敏感内容）
     */
    public static String sanitize(String rawJsonMessage, int maxLength) {
        if (rawJsonMessage == null) {
            return NULL_PLACEHOLDER;
        }

        int effectiveMaxLength = Math.max(maxLength, 1);
        String masked = maskSensitiveFields(rawJsonMessage);
        if (masked.length() <= effectiveMaxLength) {
            return masked;
        }
        return masked.substring(0, effectiveMaxLength) + "...(已截断，原始长度 " + rawJsonMessage.length() + ")";
    }

    /**
     * 递归遮蔽结构化 JSON 的已知敏感字段；标量、纯文本和解析失败时返回原文。
     *
     * @param rawJsonMessage 原始文本
     * @return 脱敏后的文本，或原文
     */
    private static String maskSensitiveFields(String rawJsonMessage) {
        try {
            JsonElement element = GsonUtils.getGson().fromJson(rawJsonMessage, JsonElement.class);
            if (element == null || !(element.isJsonObject() || element.isJsonArray())) {
                return rawJsonMessage;
            }
            maskSensitiveFields(element);
            return element.toString();
        } catch (RuntimeException e) {
            return rawJsonMessage;
        }
    }

    private static void maskSensitiveFields(JsonElement element) {
        if (element == null) {
            return;
        }
        if (element.isJsonObject()) {
            JsonObject jsonObject = element.getAsJsonObject();
            // 复制一份 entrySet，避免遍历过程中修改对象导致 ConcurrentModificationException
            for (Map.Entry<String, JsonElement> entry : new ArrayList<>(jsonObject.entrySet())) {
                String key = entry.getKey();
                if (key != null && SENSITIVE_FIELD_NAMES.contains(key.toLowerCase(Locale.ROOT))) {
                    jsonObject.addProperty(key, MASKED_VALUE);
                } else {
                    maskSensitiveFields(entry.getValue());
                }
            }
        } else if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                maskSensitiveFields(child);
            }
        }
    }
}
