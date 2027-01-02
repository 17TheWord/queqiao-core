package io.github.theword.queqiao.core.defaults;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.rcon.RconService;
import io.github.theword.queqiao.core.rcon.RconClient;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.support.FakeRconServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeRconTest {
    private static final Logger LOGGER = Logger.jdk("RuntimeRconTest");
    private static final String RCON_PASSWORD = "test-rcon-password";

    @Test
    @DisplayName("RCON 组件停止后，迟到的建连结果不能重新发布")
    void lateConnectionCannotPublishAfterStop() throws Exception {
        AtomicInteger port = new AtomicInteger();
        RconService rcon = new RconService(() -> Optional.of(
                new RconClient(LOGGER, port.get(), RCON_PASSWORD)));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (FakeRconServer server = new FakeRconServer("late", true, false)) {
            port.set(server.getPort());

            try {
                Future<?> connecting = executor.submit(rcon::reload);
                assertTrue(server.awaitAuthenticationStarted(), "应已进入锁外认证");

                Future<?> stopping = executor.submit(rcon::stop);
                stopping.get(2, TimeUnit.SECONDS);

                server.releaseAuthentication();
                connecting.get(10, TimeUnit.SECONDS);
                assertTrue(server.awaitClosedConnections(1), "迟到客户端应已被关闭");
                assertEquals(RconService.Availability.DISABLED, rcon.availability());
                RconException failure = assertThrows(RconException.class, () -> rcon.execute("late"));
                assertEquals(RconException.Kind.DISABLED, failure.getKind());
                assertEquals(0, server.getCommandCount());
            } finally {
                server.releaseAuthentication();
                rcon.stop();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("两次启用都在认证时，先完成的旧连接不能占用新切换的空位")
    void earlierConnectionCannotPublishWhileNewerOneIsPending() throws Exception {
        AtomicInteger port = new AtomicInteger();
        RconService rcon = new RconService(() -> Optional.of(
                new RconClient(LOGGER, port.get(), RCON_PASSWORD)));
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (FakeRconServer first = new FakeRconServer("old", true, false);
             FakeRconServer second = new FakeRconServer("new", true, false)) {
            port.set(first.getPort());
            Future<?> older = executor.submit(rcon::reload);
            assertTrue(first.awaitAuthenticationStarted());

            port.set(second.getPort());
            Future<?> newer = executor.submit(rcon::reload);
            assertTrue(second.awaitAuthenticationStarted());

            first.releaseAuthentication();
            older.get(10, TimeUnit.SECONDS);
            assertTrue(first.awaitClosedConnections(1));
            assertEquals(RconService.Availability.DISCONNECTED, rcon.availability());

            second.releaseAuthentication();
            newer.get(10, TimeUnit.SECONDS);
            assertEquals("new", rcon.execute("list"));
        } finally {
            rcon.stop();
            executor.shutdownNow();
        }
    }
}
