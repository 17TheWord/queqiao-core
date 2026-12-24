package io.github.theword.queqiao.core.protocol;

/**
 * 协议请求上下文
 *
 * <p>承载与请求来源相关的元信息，与具体传输方式无关。当前仅包含连接标识，
 * 供需要按连接管理状态的协议 API（如动态命令生命周期）使用。
 *
 * <p>无连接来源（HTTP 入口、直接调用）时连接标识为 null，使用 {@link #EMPTY}。
 *
 * @since 0.9.0
 */
public final class ProtocolRequestContext {

    /**
     * 空上下文（无连接标识）
     */
    public static final ProtocolRequestContext EMPTY = new ProtocolRequestContext(null);

    private final String connectionId;

    /**
     * @param connectionId 连接标识，可为 null
     */
    public ProtocolRequestContext(String connectionId) {
        this.connectionId = connectionId;
    }

    /**
     * @return 连接标识；无连接来源时为 null
     */
    public String getConnectionId() {
        return connectionId;
    }
}
