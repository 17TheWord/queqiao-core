package io.github.theword.queqiao.core.event.model;

import com.google.gson.annotations.SerializedName;

/**
 * 世界统计快照。name 是平台世界唯一标识，dimension 是可为空的原版维度 key；多个世界可共享 dimension，不支持的字段为 null。
 */
public class WorldModel {

    /** 平台世界唯一标识 / 世界名 */
    private String name;

    /** 原版维度 key（如 minecraft:overworld），可为空 */
    private String dimension;

    /** 世界游戏时间（tick），可为空 */
    private Long time;

    /** 世界日间时间（tick），可为空 */
    @SerializedName("day_time")
    private Long dayTime;

    /** 是否正在下雨，可为空 */
    private Boolean raining;

    /** 是否正在打雷，可为空 */
    private Boolean thundering;

    /** 难度名称（平台原样字符串，如 PEACEFUL / NORMAL），可为空 */
    private String difficulty;

    /** 当前世界在线玩家数，可为空 */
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
