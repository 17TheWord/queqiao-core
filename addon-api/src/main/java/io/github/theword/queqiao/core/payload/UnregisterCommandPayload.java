package io.github.theword.queqiao.core.payload;

/**
 * 注销动态命令负载
 *
 * <p>协议名：{@code unregister_command}。
 *
 * @since 0.8.1
 */
public class UnregisterCommandPayload {

    private String name;

    public UnregisterCommandPayload() {
    }

    public UnregisterCommandPayload(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
}
