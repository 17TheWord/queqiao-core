package io.github.theword.queqiao.core.logging;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LoggerTest {
    @Test
    void formatsOnlyEnabledMessagesAndForwardsThrowable() {
        Exception failure = new Exception();
        java.util.List<String> lines = new java.util.ArrayList<>();
        Logger logger = new Logger() {
            public boolean isEnabled(Level level) { return level == Level.ERROR; }
            public void log(Level level, String message, Throwable cause) {
                assertSame(failure, cause);
                lines.add(message);
            }
        };
        logger.info("{}", new Object() {
            @Override public String toString() { throw new AssertionError(); }
        });
        logger.error("{} {} {}", "$\\{}", "a\nb", failure);
        assertEquals(java.util.Collections.singletonList("$\\{} a b {}"), lines);
        logger.error("{}", new String(new char[4096]), failure);
        assertEquals(1027, lines.get(1).length());
    }
}
