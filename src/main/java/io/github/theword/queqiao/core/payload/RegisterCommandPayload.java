package io.github.theword.queqiao.core.payload;

import com.google.gson.annotations.SerializedName;

/**
 * 注册动态命令负载
 *
 * <p>协议名：{@code register_command}。
 *
 * <p>示例：
 * <pre>{@code
 * {
 *   "api": "register_command",
 *   "data": {
 *     "name": "qqmsg",
 *     "description": "向 QQ 群发送消息",
 *     "listed": true,
 *     "requires_permission": false,
 *     "lifecycle": "session",
 *     "children": [
 *       {
 *         "name": "send",
 *         "arguments": [
 *           { "name": "message", "type": "GREEDY_STRING", "required": true }
 *         ]
 *       }
 *     ]
 *   }
 * }
 * }</pre>
 *
 * @since 0.9.0
 */
public class RegisterCommandPayload extends CommandNodePayload {

    private Boolean listed;

    @SerializedName("requires_permission")
    private Boolean requiresPermission;

    private String lifecycle;

    public Boolean getListed() {
        return listed;
    }

    public void setListed(Boolean listed) {
        this.listed = listed;
    }

    public Boolean getRequiresPermission() {
        return requiresPermission;
    }

    public void setRequiresPermission(Boolean requiresPermission) {
        this.requiresPermission = requiresPermission;
    }

    public String getLifecycle() {
        return lifecycle;
    }

    public void setLifecycle(String lifecycle) {
        this.lifecycle = lifecycle;
    }
}
