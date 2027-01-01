package io.github.theword.queqiao.core.runtime;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class CoreVersionTest {
    @Test
    void resourceMatchesTheCurrentGradleInvocation() {
        String expected = System.getProperty("queqiao.test.projectVersion");
        assertNotNull(expected);
        assertEquals(expected, CoreVersion.VALUE);
    }

    @Test
    void preservesCandidateSuffixAndNeverGuessesMissingMetadata() {
        String candidate = "1.2.3-candidate-0123456789abcdef0123456789abcdef01234567";
        assertEquals(candidate, read(candidate + "\r\n"));
        assertNull(CoreVersion.read(null));
        assertNull(read(""));
        assertNull(read("   \n"));
        assertNull(read("${coreVersion}\n"));
        assertNull(read("one\ntwo"));
        assertNull(CoreVersion.read(new ByteArrayInputStream(new byte[]{(byte) 0xff})));
        assertNull(CoreVersion.read(new InputStream() {
            @Override public int read() throws IOException {
                throw new IOException("unavailable");
            }
        }));
    }

    private static String read(String raw) {
        return CoreVersion.read(new ByteArrayInputStream(raw.getBytes(StandardCharsets.UTF_8)));
    }
}
