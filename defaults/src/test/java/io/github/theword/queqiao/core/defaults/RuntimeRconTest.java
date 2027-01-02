package io.github.theword.queqiao.core.defaults;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.config.Config;
import io.github.theword.queqiao.core.config.ConfigKeys;
import io.github.theword.queqiao.core.exception.rcon.RconException;
import io.github.theword.queqiao.core.support.FakeRconServer;
import io.github.theword.queqiao.core.support.PlatformStubs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeRconTest {
    private static final Logger LOGGER = Logger.jdk("RuntimeRconTest");
    private static final String RCON_PASSWORD = "test-rcon-password";

    @Test
    @DisplayName("RCON 组件停止后，迟到的建连结果不能重新发布")
    void lateConnectionCannotPublishAfterStop() throws Exception {
        RuntimeRcon rcon = new RuntimeRcon(LOGGER);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (FakeRconServer server = new FakeRconServer("late", true, false)) {
            Config config = PlatformStubs.defaultConfig();
            config.set(ConfigKeys.Rcon.ENABLE, true);
            config.set(ConfigKeys.Rcon.HOST, "127.0.0.1");
            config.set(ConfigKeys.Rcon.PORT, server.getPort());
            config.set(ConfigKeys.Rcon.PASSWORD, RCON_PASSWORD);

            try {
                Future<Boolean> connecting = executor.submit(() -> rcon.apply(config.snapshot()));
                assertTrue(server.awaitAuthenticationStarted(), "应已进入锁外认证");

                Future<Boolean> stopping = executor.submit(rcon::stop);
                assertTrue(stopping.get(2, TimeUnit.SECONDS), "停止不能等待尚未发布的客户端");

                server.releaseAuthentication();
                assertTrue(connecting.get(10, TimeUnit.SECONDS));
                assertTrue(server.awaitClosedConnections(1), "迟到客户端应已被关闭");
                assertEquals(RuntimeRcon.Availability.DISABLED, rcon.availability());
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
        RuntimeRcon rcon = new RuntimeRcon(LOGGER);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (FakeRconServer first = new FakeRconServer("old", true, false);
             FakeRconServer second = new FakeRconServer("new", true, false)) {
            Config config = PlatformStubs.defaultConfig();
            config.set(ConfigKeys.Rcon.ENABLE, true);
            config.set(ConfigKeys.Rcon.HOST, "127.0.0.1");
            config.set(ConfigKeys.Rcon.PASSWORD, RCON_PASSWORD);
            config.set(ConfigKeys.Rcon.PORT, first.getPort());
            Future<Boolean> older = executor.submit(() -> rcon.apply(config.snapshot()));
            assertTrue(first.awaitAuthenticationStarted());

            config.set(ConfigKeys.Rcon.PORT, second.getPort());
            Future<Boolean> newer = executor.submit(() -> rcon.apply(config.snapshot()));
            assertTrue(second.awaitAuthenticationStarted());

            first.releaseAuthentication();
            assertTrue(older.get(10, TimeUnit.SECONDS));
            assertTrue(first.awaitClosedConnections(1));
            assertEquals(RuntimeRcon.Availability.DISCONNECTED, rcon.availability());

            second.releaseAuthentication();
            assertTrue(newer.get(10, TimeUnit.SECONDS));
            assertEquals("new", rcon.execute("list"));
        } finally {
            rcon.stop();
            executor.shutdownNow();
        }
    }
}
