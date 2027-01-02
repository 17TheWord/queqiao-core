package io.github.theword.queqiao.core.event.base;

import com.google.gson.annotations.SerializedName;

/**
 * 所有事件的基类。发布方在序列化前填充服务器上下文和软件版本。
 *
 * @since 0.6.11
 */
public class BaseEvent {

    /** 事件名称 */
    @SerializedName("event_name")
    private final String eventName;

    /** 事件类型，如 message、notice、request 等 */
    @SerializedName("post_type")
    private final String postType;

    /** 事件子类型，如 chat、join、quit 等 */
    @SerializedName("sub_type")
    private final String subType;

    /** 时间戳，秒级 */
    private final int timestamp = (int) (System.currentTimeMillis() / 1000);

    /**
     * 服务器名
     *
     * <p>由 {@link #fillServerContext(String, String, String)} 在发布前填充。
     */
    @SerializedName("server_name")
    private String serverName;

    /**
     * 服务器版本号
     *
     * <p>由 {@link #fillServerContext(String, String, String)} 在发布前填充。
     */
    @SerializedName("server_version")
    private String serverVersion;

    /**
     * 服务器类型
     *
     * <p>由 {@link #fillServerContext(String, String, String)} 在发布前填充。
     */
    @SerializedName("server_type")
    private String serverType;

    /** Core 构建版本，未知时为 null。 */
    @SerializedName("core_version")
    private String coreVersion;

    /** 宿主提供的鹊桥插件或模组版本，未知时为 null。 */
    @SerializedName("queqiao_version")
    private String queQiaoVersion;

    /**
     * 构造函数
     *
     * @param eventName 事件名称
     * @param postType  事件类型
     * @param subType   事件子类型
     */
    public BaseEvent(String eventName, String postType, String subType) {
        this.eventName = eventName;
        this.postType = postType;
        this.subType = subType;
    }

    /**
     * 仅填充服务器上下文。直接序列化未填充的事件时这些字段为 null。
     *
     * @param serverName    服务器名
     * @param serverVersion 服务器版本号
     * @param serverType    服务器类型
     */
    public void fillServerContext(String serverName, String serverVersion, String serverType) {
        this.serverName = serverName;
        this.serverVersion = serverVersion;
        this.serverType = serverType;
    }

    /** Runtime 发布事件前同时填充服务器上下文和两个可空的软件版本。 */
    public void fillServerContext(String serverName, String serverVersion, String serverType,
                                  String coreVersion, String queQiaoVersion) {
        fillServerContext(serverName, serverVersion, serverType);
        this.coreVersion = coreVersion;
        this.queQiaoVersion = queQiaoVersion;
    }

    public String getEventName() {
        return eventName;
    }

    public String getPostType() {
        return postType;
    }

    public String getSubType() {
        return subType;
    }

    public int getTimestamp() {
        return timestamp;
    }

    public String getServerName() {
        return serverName;
    }

    public String getServerVersion() {
        return serverVersion;
    }

    public String getServerType() {
        return serverType;
    }

    public String getCoreVersion() {
        return coreVersion;
    }

    public String getQueQiaoVersion() {
        return queQiaoVersion;
    }
}
