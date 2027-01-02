package io.github.theword.queqiao.core.runtime;

import io.github.theword.queqiao.core.defaults.Defaults;
import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.api.DefaultApis.Operation;
import io.github.theword.queqiao.core.api.GetWorldListApi;
import io.github.theword.queqiao.core.event.model.WorldModel;
import io.github.theword.queqiao.core.platform.PlatformMetadata;
import io.github.theword.queqiao.core.platform.PlatformResult;
import io.github.theword.queqiao.core.platform.WorldQueries;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PlatformCapabilitiesTest {
    @TempDir Path directory;

    private class Minimal implements PlatformMetadata {
        public String getServerType() { return "tool"; }
        public String getServerVersion() { return "test"; }
        public Path getDataDirectory() { return directory; }
    }

    @Test
    void metadataOnlyCanStartWithoutGameOperations() {
        Minimal host = new Minimal();
        QueQiaoRuntime runtime = QueQiaoRuntime.builder(host).build();
        try {
            runtime.start();
            runtime.reload();
            assertSame(host, runtime.getMetadata());
            assertNull(runtime.getPlatformContext());
            assertNull(runtime.getWebsocketManager());
            assertTrue(runtime.capabilities().routes.isEmpty());
        } finally {
            runtime.shutdown();
        }
    }

    @Test
    void missingSelectedCapabilitiesFailBeforeStartup() {
        for (Operation op : new Operation[]{Operation.BROADCAST, Operation.GET_PLAYER, Operation.GET_WORLD,
                Operation.SEND_COMMAND, Operation.DYNAMIC_COMMANDS}) {
            assertThrows(IllegalArgumentException.class, () ->
                    new Defaults().defaultsOnly(op).assemble(new Minimal()).build());
        }
    }

    @Test
    void worldSnapshotNeedsNeitherCommandNorPlayerAdapter() throws Exception {
        class Worlds extends Minimal implements WorldQueries {
            public PlatformResult<List<WorldModel>> getWorlds() {
                return PlatformResult.success(Collections.emptyList());
            }
        }
        QueQiaoRuntime runtime = new Defaults().defaultsOnly(Operation.GET_WORLD, Operation.GET_WORLD_LIST)
                .assemble(new Worlds()).build();
        assertEquals(2, runtime.capabilities().routes.size());
        GetWorldListApi api = new GetWorldListApi(Logger.jdk("test"),
                () -> PlatformResult.success(Collections.emptyList()));
        assertTrue(api.execute(null).isEmpty());
    }
}
