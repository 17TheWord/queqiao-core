package io.github.theword.queqiao.core.payload;

import com.google.gson.annotations.SerializedName;

/**
 * register_command 的注册负载，包含命令树、展示/权限元数据和生命周期。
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
