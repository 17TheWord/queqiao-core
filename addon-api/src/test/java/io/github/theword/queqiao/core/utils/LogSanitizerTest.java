package io.github.theword.queqiao.core.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogSanitizerTest {
    @Test
    void masksUnknownFieldsNestedCommandsAndMalformedMessages() {
        for (String raw : new String[]{"{\"access_token\":\"secret\"}",
                "{\"data\":[{\"command\":\"op Steve\",\"newKey\":\"secret\"}]}",
                "secret", "{\"password\":", "\"secret\"", "null"}) {
            assertEquals("***", LogSanitizer.sanitize(raw));
        }
        assertEquals("null", LogSanitizer.sanitize(null));
    }

    @Test
    void boundsLongInputWithoutExposingPrefix() {
        String result = LogSanitizer.sanitize("secret", 0);
        assertTrue(result.startsWith("*..."));
        assertTrue(result.contains("6"));
        assertFalse(result.contains("secret"));
    }
}
