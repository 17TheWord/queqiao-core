package example.blocks;

import io.github.theword.queqiao.core.logging.Logger;
import io.github.theword.queqiao.core.api.Api;
import io.github.theword.queqiao.core.exception.protocol.ProtocolException;
import io.github.theword.queqiao.core.response.ProtocolError;
import io.github.theword.queqiao.core.extension.QueQiaoExtension;
import io.github.theword.queqiao.core.extension.QueQiaoExtensionContext;
import io.github.theword.queqiao.core.protocol.ProtocolRequestContext;

import java.util.List;
import java.util.concurrent.Callable;

/** 示例附属自己的契约和 DTO。只依赖 core-extension 的编译类路径。 */
final class BlockAddon implements QueQiaoExtension {
    interface WorldAccess {
        List<Block> read(Area area);
        List<Block> fill(Area area, String state);
    }

    interface Permission {
        boolean allows(ProtocolRequestContext source, Area area, boolean write);
    }

    interface GameThread {
        <T> T call(Callable<T> task) throws ProtocolException;
    }

    static final class Block {
        final int x, y, z;
        final String state;

        Block(int x, int y, int z, String state) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.state = state;
        }
    }

    static final class Area {
        String world;
        Integer x, y, z, dx, dy, dz;
        String state;

        void validate(boolean write) throws ProtocolException {
            if (world == null || world.trim().isEmpty()
                    || !validAxis(x, dx) || !validAxis(y, dy) || !validAxis(z, dz)
                    || dx * dy * dz > 8) {
                throw ProtocolException.badRequest("Invalid region");
            }
            if (write && !"stone".equals(state) && !"air".equals(state)) {
                throw ProtocolException.badRequest("Invalid test state");
            }
        }

        private static boolean validAxis(Integer start, Integer size) {
            return start != null && size != null && size > 0 && size <= 8
                    && start >= -100 && start <= 100 - size;
        }
    }

    private final WorldAccess world;
    private final Permission permission;
    private final GameThread thread;
    private final Logger log;

    BlockAddon(WorldAccess world, Permission permission, GameThread thread, Logger log) {
        this.world = world;
        this.permission = permission;
        this.thread = thread;
        this.log = log;
    }

    @Override
    public void register(QueQiaoExtensionContext context) {
        context.registerApi(new BlocksApi(false));
        context.registerApi(new BlocksApi(true));
    }

    private final class BlocksApi extends Api<Area, List<Block>> {
        private final boolean write;

        BlocksApi(boolean write) {
            super(Area.class, log);
            this.write = write;
        }

        @Override public String name() {
            return write ? "set_blocks" : "get_blocks";
        }

        @Override protected List<Block> doExecute(Area area) throws ProtocolException {
            return doExecute(area, ProtocolRequestContext.EMPTY);
        }

        @Override
        protected List<Block> doExecute(Area area, ProtocolRequestContext source) throws ProtocolException {
            area.validate(write);
            return thread.call(() -> {
                if (!permission.allows(source, area, write)) {
                    throw ProtocolException.custom(ProtocolError.PERMISSION_DENIED,
                            "building:REGION_DENIED", "禁止访问该区域", null);
                }
                return write ? world.fill(area, area.state) : world.read(area);
            });
        }
    }
}
