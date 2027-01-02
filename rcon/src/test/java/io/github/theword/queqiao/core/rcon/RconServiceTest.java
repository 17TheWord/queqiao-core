package io.github.theword.queqiao.core.rcon;

import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.logging.Logger;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RconServiceTest {
    private static final Logger LOG = Logger.jdk("RconServiceTest");

    @Test
    void failedAbortBlocksReplacementAndRetainsClientForRetry() throws Exception {
        AtomicInteger factories = new AtomicInteger();
        AtomicInteger aborts = new AtomicInteger();
        RconService service = new RconService(() -> {
            int id = factories.incrementAndGet();
            return Optional.of(new RconClient(LOG, 1, "", (host, port, password) -> new RconClient.Connection() {
                public String command(String command) { return "server-" + id; }
                public void abort() throws IOException {
                    if (aborts.incrementAndGet() == 1) throw new IOException("first abort failed");
                }
            }));
        });
        assertEquals(0, factories.get());
        service.start();
        assertEquals("server-1", service.execute("list"));
        assertThrows(IllegalStateException.class, service::reload);
        assertEquals(1, factories.get());
        assertEquals(RconService.Availability.DISCONNECTED, service.availability());
        assertEquals(RconException.Kind.DISCONNECTED,
                assertThrows(RconException.class, () -> service.execute("list")).getKind());
        service.reload();
        assertEquals(2, aborts.get());
        assertEquals("server-2", service.execute("list"));
        service.stop();
        service.stop();
        assertEquals(3, aborts.get());
        assertThrows(IllegalStateException.class, service::reload);
        assertEquals(RconService.Availability.DISABLED, service.availability());
    }

    @Test
    void disabledDoesNotConnect() {
        RconService service = new RconService(Optional::empty);
        service.start();
        assertEquals(RconService.Availability.DISABLED, service.availability());
        assertEquals(RconException.Kind.DISABLED,
                assertThrows(RconException.class, () -> service.execute("list")).getKind());
        service.stop();
    }
}
