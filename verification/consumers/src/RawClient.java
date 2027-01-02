import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.rcon.RconClient;
import io.github.theword.queqiao.core.support.FakeRconServer;

public final class RawClient {
    public static void main(String[] args) throws Exception {
        try (FakeRconServer peer = new FakeRconServer("fixture", "raw", false)) {
            RconClient client = new RconClient(Logger.jdk("raw"), peer.getPort(), "fixture");
            try {
                client.connect();
                String output = client.sendCommand("list");
                assert "raw".equals(output) && peer.getCommandCount() == 1;
            } finally {
                client.stop();
            }
            assert !client.isConnected() && peer.awaitClosedConnections(1);
        }
        System.out.println("PASS raw " + System.getProperty("java.version"));
    }
}
