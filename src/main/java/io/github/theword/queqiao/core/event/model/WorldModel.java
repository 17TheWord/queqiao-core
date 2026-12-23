package io.github.theword.queqiao.core.event.model;

import com.google.gson.annotations.SerializedName;

/**
 * 世界统计模型
 *
 * <p>用于 {@code get_world_list} / {@code get_world} 协议。平台不支持的字段保持 {@code null}，
 * 以便不同服务端（Bukkit 多世界插件、Fabric/Forge 维度、Folia 等）按能力填充。
 *
 * <p><b>标识约定</b>：{@link #getName()} 是平台世界唯一标识，也是外部执行传送等操作时使用的名称
 * （例如 Bukkit 插件多世界的世界名）；{@link #getDimension()} 是原版维度 key
 * （如 {@code minecraft:overworld} / 模组维度 ID），可为空。Bukkit 多世界下多个世界可能共享
 * 同一个维度 key，因此不能用 {@code dimension} 作为唯一标识。
 */
public class WorldModel {

    /**
     * 平台世界唯一标识 / 世界名
     */
    private String name;

    /**
     * 原版维度 key（如 minecraft:overworld），可为空
     */
    private String dimension;

    /**
     * 世界游戏时间（tick），可为空
     */
    private Long time;

    /**
     * 世界日间时间（tick），可为空
     */
    @SerializedName("day_time")
    private Long dayTime;

    /**
     * 是否正在下雨，可为空
     */
    private Boolean raining;

    /**
     * 是否正在打雷，可为空
     */
    private Boolean thundering;

    /**
     * 难度名称（平台原样字符串，如 PEACEFUL / NORMAL），可为空
     */
    private String difficulty;

    /**
     * 当前世界在线玩家数，可为空
     */
    @SerializedName("player_count")
    private Integer playerCount;

    public WorldModel() {
    }

    public WorldModel(String name, String dimension, Long time, Long dayTime,
                      Boolean raining, Boolean thundering, String difficulty, Integer playerCount) {
        this.name = name;
        this.dimension = dimension;
        this.time = time;
        this.dayTime = dayTime;
        this.raining = raining;
        this.thundering = thundering;
        this.difficulty = difficulty;
        this.playerCount = playerCount;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDimension() {
        return dimension;
    }

    public void setDimension(String dimension) {
        this.dimension = dimension;
    }

    public Long getTime() {
        return time;
    }

    public void setTime(Long time) {
        this.time = time;
    }

    public Long getDayTime() {
        return dayTime;
    }

    public void setDayTime(Long dayTime) {
        this.dayTime = dayTime;
    }

    public Boolean getRaining() {
        return raining;
    }

    public void setRaining(Boolean raining) {
        this.raining = raining;
    }

    public Boolean getThundering() {
        return thundering;
    }

    public void setThundering(Boolean thundering) {
        this.thundering = thundering;
    }

    public String getDifficulty() {
        return difficulty;
    }

    public void setDifficulty(String difficulty) {
        this.difficulty = difficulty;
    }

    public Integer getPlayerCount() {
        return playerCount;
    }

    public void setPlayerCount(Integer playerCount) {
        this.playerCount = playerCount;
    }
}
