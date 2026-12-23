package io.github.theword.queqiao.core.event.model;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.theword.queqiao.core.utils.GsonUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link WorldModel} 与 {@link PlayerModel#getWorld()} 模型测试
 */
class WorldModelTest {

    @Test
    @DisplayName("WorldModel 字段读写与 JSON 字段名（day_time / player_count）")
    void worldSerialization() {
        WorldModel world = new WorldModel(
                "world_nether",
                "minecraft:the_nether",
                1200L,
                2400L,
                false,
                true,
                "NORMAL",
                3);

        JsonObject json = GsonUtils.getGson().toJsonTree(world).getAsJsonObject();

        assertEquals("world_nether", json.get("name").getAsString());
        assertEquals("minecraft:the_nether", json.get("dimension").getAsString());
        assertEquals(1200L, json.get("time").getAsLong());
        assertEquals(2400L, json.get("day_time").getAsLong());
        assertEquals(false, json.get("raining").getAsBoolean());
        assertEquals(true, json.get("thundering").getAsBoolean());
        assertEquals("NORMAL", json.get("difficulty").getAsString());
        assertEquals(3, json.get("player_count").getAsInt());
    }

    @Test
    @DisplayName("WorldModel 可空字段默认 null")
    void worldNullableFields() {
        WorldModel world = new WorldModel();
        assertNull(world.getName());
        assertNull(world.getDimension());
        assertNull(world.getTime());
        assertNull(world.getDayTime());
        assertNull(world.getRaining());
        assertNull(world.getThundering());
        assertNull(world.getDifficulty());
        assertNull(world.getPlayerCount());
    }

    @Test
    @DisplayName("PlayerModel 增加 world 字段并参与 JSON 序列化")
    void playerWorldSerialization() {
        PlayerModel player = new PlayerModel("Steve", UUID.fromString("123e4567-e89b-12d3-a456-426614174000"));
        player.setWorld("world_the_end");

        assertEquals("world_the_end", player.getWorld());
        JsonObject json = new JsonParser()
                .parse(GsonUtils.getGson().toJson(player)).getAsJsonObject();
        assertEquals("world_the_end", json.get("world").getAsString());
        assertEquals("Steve", json.get("nickname").getAsString());
    }
}
