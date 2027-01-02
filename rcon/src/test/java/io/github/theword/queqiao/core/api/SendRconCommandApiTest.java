package io.github.theword.queqiao.core.api;

import io.github.theword.queqiao.core.logging.Logger;
import com.google.gson.JsonObject;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SendRconCommandApiTest {
    @Test
    void validatesCommandBeforeCallingExecutor() throws ProtocolException {
        SendRconCommandApi api = new SendRconCommandApi(Logger.jdk("test"), command -> "ran " + command);
        JsonObject data = new JsonObject();
        data.addProperty("command", "list");
        assertEquals("ran list", api.execute(data));

        data.addProperty("command", " ");
        assertEquals(400, assertThrows(ProtocolException.class, () -> api.execute(data)).getCode());
    }
}
