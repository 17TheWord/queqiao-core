package io.github.theword.queqiao.core.protocol.handler.status;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import com.google.gson.annotations.JsonAdapter;

import java.lang.reflect.Type;
import java.util.Map;

/**
 * Minecraft Server List Ping 结果模型
 *
 * <p>JSON 形状保持与旧实现一致：先输出固定字段 {@code available / host / port / reason / error}，
 * 再把 ping 响应里的动态字段（{@code version} / {@code players} / {@code description} /
 * {@code favicon} 等）扁平合并到同一对象中。动态字段仍以原始 Map 保存，
 * 通过自定义序列化器输出，避免为每种服务端扩展字段维护固定字段。
 */
@JsonAdapter(ServerListPingResult.Serializer.class)
public final class ServerListPingResult {
    private static final String FIELD_AVAILABLE = "available";
    private static final String FIELD_HOST = "host";
    private static final String FIELD_PORT = "port";
    private static final String FIELD_REASON = "reason";
    private static final String FIELD_ERROR = "error";

    private final boolean available;
    private final String host;
    private final int port;
    private final String reason;
    private final String error;
    private final MinecraftPingResponse pingResponse;

    private ServerListPingResult(boolean available, String host, int port, String reason, String error, MinecraftPingResponse pingResponse) {
        this.available = available;
        this.host = host;
        this.port = port;
        this.reason = reason;
        this.error = error;
        this.pingResponse = pingResponse;
    }

    public static ServerListPingResult of(boolean available, String host, int port, String reason, String error, MinecraftPingResponse pingResponse) {
        return new ServerListPingResult(available, host, port, reason, error, pingResponse);
    }

    public boolean isAvailable() {
        return available;
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    public String getReason() {
        return reason;
    }

    public String getError() {
        return error;
    }

    public MinecraftPingResponse getPingResponse() {
        return pingResponse;
    }

    /**
     * 将固定字段与动态 ping 字段扁平合并输出
     */
    public static final class Serializer implements JsonSerializer<ServerListPingResult> {

        @Override
        public JsonElement serialize(
                ServerListPingResult source, Type typeOfSource, JsonSerializationContext context) {
            JsonObject result = new JsonObject();
            result.addProperty(FIELD_AVAILABLE, source.available);
            result.addProperty(FIELD_HOST, source.host);
            result.addProperty(FIELD_PORT, source.port);
            result.add(FIELD_REASON, source.reason == null ? JsonNull.INSTANCE : context.serialize(source.reason));
            result.add(FIELD_ERROR, source.error == null ? JsonNull.INSTANCE : context.serialize(source.error));
            if (source.pingResponse != null) {
                for (Map.Entry<String, Object> entry : source.pingResponse.toMap().entrySet()) {
                    Object value = entry.getValue();
                    result.add(entry.getKey(), value == null ? JsonNull.INSTANCE : context.serialize(value));
                }
            }
            return result;
        }
    }
}
