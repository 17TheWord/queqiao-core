package io.github.theword.queqiao.core.protocol;

/**
 * 传输无关的请求来源信息，目前仅记录连接标识；无连接时使用 EMPTY。
 *
 * @since 0.8.1
 */
public final class ProtocolRequestContext {

    /** 空上下文（无连接标识） */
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
