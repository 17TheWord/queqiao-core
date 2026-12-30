package io.github.theword.queqiao.core.websocket;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * WebSocket URL 归一化与部分日志遮蔽：trim、去空、检查 ws/wss 前缀、按首次出现顺序去重。不验证连接可用性。
 *
 * @since 0.6.11
 */
public final class WebSocketUrlNormalizer {

    private static final String WS_SCHEME = "ws://";
    private static final String WSS_SCHEME = "wss://";
    private static final String SCHEME_SEPARATOR = "://";
    private static final String MASK = "***";
    private static final char QUERY_START = '?';
    private static final char USER_INFO_END = '@';

    private WebSocketUrlNormalizer() {
    }

    /** 归一化结果 */
    public static final class Result {

        private final List<String> accepted;
        private final List<String> rejected;

        private Result(List<String> accepted, List<String> rejected) {
            this.accepted = Collections.unmodifiableList(accepted);
            this.rejected = Collections.unmodifiableList(rejected);
        }

        /**
         * 可用的 URL（已 trim、去空、去重、scheme 合法）
         *
         * @return 不可变列表
         */
        public List<String> getAccepted() {
            return accepted;
        }

        /**
         * 因 scheme 非法而拒绝的 URL 列表，已遮蔽 query 和 userinfo。
         *
         * @return 不可变列表
         */
        public List<String> getRejected() {
            return rejected;
        }
    }

    /**
     * 归一化 URL 列表
     *
     * @param rawUrls 原始配置列表，允许为 null
     * @return 归一化结果，永不为 null
     */
    public static Result normalize(List<String> rawUrls) {
        List<String> accepted = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        if (rawUrls == null) {
            return new Result(accepted, rejected);
        }

        Set<String> seen = new LinkedHashSet<>();
        for (String rawUrl : rawUrls) {
            if (rawUrl == null) {
                continue;
            }
            String trimmed = rawUrl.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!hasSupportedScheme(trimmed)) {
                rejected.add(sanitizeForLog(trimmed));
                continue;
            }
            if (seen.add(trimmed)) {
                accepted.add(trimmed);
            }
        }
        return new Result(accepted, rejected);
    }

    /**
     * 判断是否使用了受支持的 scheme
     *
     * @param url 待判断的 URL
     * @return 仅当以 {@code ws://} 或 {@code wss://} 开头（忽略大小写）时为 true
     */
    public static boolean hasSupportedScheme(String url) {
        if (url == null) {
            return false;
        }
        String lowerCaseUrl = url.toLowerCase(Locale.ROOT);
        return lowerCaseUrl.startsWith(WS_SCHEME) || lowerCaseUrl.startsWith(WSS_SCHEME);
    }

    /**
     * 遮蔽 URL 的 query 与 userinfo；路径等其他位置的敏感内容无法保证去除。
     *
     * @param url 原始 URL，允许为 null
     * @return 部分遮蔽后的 URL
     */
    public static String sanitizeForLog(String url) {
        if (url == null) {
            return "";
        }
        String result = url;
        int queryIndex = result.indexOf(QUERY_START);
        if (queryIndex >= 0) {
            result = result.substring(0, queryIndex);
        }

        int schemeIndex = result.indexOf(SCHEME_SEPARATOR);
        if (schemeIndex < 0) {
            return result;
        }
        int userInfoEnd = result.indexOf(USER_INFO_END, schemeIndex + SCHEME_SEPARATOR.length());
        if (userInfoEnd < 0) {
            return result;
        }
        return result.substring(0, schemeIndex + SCHEME_SEPARATOR.length()) + MASK + result.substring(userInfoEnd);
    }
}
