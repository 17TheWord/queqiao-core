import io.github.theword.queqiao.core.event.base.BaseEvent;
import io.github.theword.queqiao.core.platform.PlatformMetadata;
import io.github.theword.queqiao.core.runtime.QueQiaoRuntime;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Standalone {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("event-only");
        PlatformMetadata metadata = new PlatformMetadata() {
            public String getServerType() { return "tool"; }
            public String getServerVersion() { return "test"; }
            public Path getDataDirectory() { return directory; }
        };
        QueQiaoRuntime runtime = QueQiaoRuntime.builder(metadata).build();
        try {
            runtime.start();
            runtime.sendEvent(new BaseEvent("ToolReady", "notice", "ready"));
            runtime.reload();
            assert runtime.getWebsocketManager() == null;
        } finally {
            runtime.shutdown();
            Files.deleteIfExists(directory.resolve("config.yml"));
            Files.delete(directory);
        }
        assert runtime.getShutdownFailures().isEmpty();
        System.out.println("PASS standalone " + System.getProperty("java.version"));
    }
}
