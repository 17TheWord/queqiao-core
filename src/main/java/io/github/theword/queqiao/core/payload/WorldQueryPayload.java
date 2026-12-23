package io.github.theword.queqiao.core.payload;

/**
 * 世界查询负载
 *
 * <p>协议名：{@code get_world}。按世界唯一标识 {@code name}（与 {@code get_world_list} 中的
 * {@code name} 一致）查询单个世界统计。
 */
public class WorldQueryPayload {

    /**
     * 世界唯一标识 / 世界名
     */
    private String name;

    public WorldQueryPayload() {
    }

    public WorldQueryPayload(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }
}
