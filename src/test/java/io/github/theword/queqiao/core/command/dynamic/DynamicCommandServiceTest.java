package io.github.theword.queqiao.core.command.dynamic;

import com.google.gson.Gson;
import io.github.theword.queqiao.core.command.ArgumentSpec;
import io.github.theword.queqiao.core.command.ArgumentType;
import io.github.theword.queqiao.core.support.PlatformStubs;
import io.github.theword.queqiao.core.utils.GsonUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 动态命令服务与持久化测试
 */
class DynamicCommandServiceTest {

    static {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(DynamicCommandServiceTest.class);
    private static final Gson GSON = GsonUtils.getGson();

    @TempDir
    Path tempDir;

    private final List<DynamicCommandService> services = new ArrayList<>();

    @AfterEach
    void closeServices() {
        for (DynamicCommandService service : services) {
            service.stop();
        }
    }

    private DynamicCommandService newService(PlatformStubs.RecordingPlatformContext platform) {
        DynamicCommandStore store = new DynamicCommandStore(tempDir.resolve("custom-commands.json"), GSON, LOGGER);
        DynamicCommandService service = new DynamicCommandService(LOGGER, platform, store);
        services.add(service);
        return service;
    }

    private static DynamicCommandDefinition definition(String name, CommandLifecycle lifecycle) {
        return DynamicCommandDefinition.of(
                DynamicCommandNode.of(
                        name,
                        "desc",
                        Collections.singletonList(ArgumentSpec.required("arg", ArgumentType.GREEDY_STRING)),
                        null),
                true,
                false,
                lifecycle);
    }

    @Test
    @DisplayName("CONNECTION 生命周期命令随连接关闭清理并同步平台")
    void connectionLifecycleRemovedOnClose() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);

        service.register(definition("qqmsg", CommandLifecycle.CONNECTION), "conn-1");
        assertEquals(1, service.snapshot().size());
        assertEquals(1, platform.getSyncedDynamicCommands().size());

        service.onConnectionClosed("other-conn");
        assertEquals(1, service.snapshot().size(), "其他连接断开不影响本连接命令");

        service.onConnectionClosed("conn-1");
        assertTrue(service.snapshot().isEmpty());
        assertTrue(platform.getSyncedDynamicCommands().isEmpty());
    }

    @Test
    @DisplayName("SESSION 生命周期命令连接断开后保留，且不落盘")
    void sessionLifecycleSurvivesDisconnect() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);

        service.register(definition("qqmsg", CommandLifecycle.SESSION), "conn-1");
        service.onConnectionClosed("conn-1");

        assertEquals(1, service.snapshot().size());
        assertEquals(1, platform.getSyncedDynamicCommands().size());
        assertTrue(service.persistentSnapshot().isEmpty());

        // 新服务（模拟服务器重启）不会加载 session 命令
        DynamicCommandService restarted = newService(PlatformStubs.recordingPlatformContext());
        restarted.start();
        assertTrue(restarted.snapshot().isEmpty());
    }

    @Test
    @DisplayName("PERSISTENT 生命周期命令落盘并在重启后恢复")
    void persistentLifecycleSavedAndReloaded() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);
        service.start();

        service.register(definition("qqmsg", CommandLifecycle.PERSISTENT), "conn-1");
        assertTrue(java.nio.file.Files.exists(tempDir.resolve("custom-commands.json")));

        PlatformStubs.RecordingPlatformContext restartedPlatform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService restarted = newService(restartedPlatform);
        restarted.start();

        assertEquals(1, restarted.snapshot().size());
        assertEquals("qqmsg", restarted.snapshot().get(0).getName());
        assertEquals(CommandLifecycle.PERSISTENT, restarted.snapshot().get(0).getLifecycle());
        assertEquals(1, restartedPlatform.getSyncedDynamicCommands().size());
    }

    @Test
    @DisplayName("不同连接抢占 CONNECTION 命令返回冲突；同连接更新成功")
    void connectionOwnershipConflict() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);
        service.register(definition("qqmsg", CommandLifecycle.CONNECTION), "conn-1");

        DynamicCommandException conflict = assertThrows(DynamicCommandException.class,
                () -> service.register(definition("qqmsg", CommandLifecycle.CONNECTION), "conn-2"));
        assertEquals(DynamicCommandException.Kind.CONFLICT, conflict.getKind());

        service.register(definition("qqmsg", CommandLifecycle.CONNECTION), "conn-1");
        assertEquals(1, service.snapshot().size());
    }

    @Test
    @DisplayName("保留名返回冲突，单连接数量超限返回非法")
    void reservedAndLimitChecks() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);

        DynamicCommandException reserved = assertThrows(DynamicCommandException.class,
                () -> service.register(definition("help", CommandLifecycle.CONNECTION), "conn-1"));
        assertEquals(DynamicCommandException.Kind.CONFLICT, reserved.getKind());

        for (int i = 0; i < DynamicCommandRegistry.MAX_COMMANDS_PER_CONNECTION; i++) {
            service.register(definition("cmd" + i, CommandLifecycle.CONNECTION), "conn-1");
        }
        DynamicCommandException limit = assertThrows(DynamicCommandException.class,
                () -> service.register(definition("overflow", CommandLifecycle.CONNECTION), "conn-1"));
        assertEquals(DynamicCommandException.Kind.INVALID, limit.getKind());
    }

    @Test
    @DisplayName("平台不支持时注册失败并回滚")
    void unsupportedPlatformRollsBack() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        platform.setDynamicCommandsSupported(false);
        DynamicCommandService service = newService(platform);

        DynamicCommandException error = assertThrows(DynamicCommandException.class,
                () -> service.register(definition("qqmsg", CommandLifecycle.SESSION), "conn-1"));
        assertEquals(DynamicCommandException.Kind.UNAVAILABLE, error.getKind());
        assertTrue(service.snapshot().isEmpty());
    }

    @Test
    @DisplayName("平台同步失败时回滚注册")
    void syncFailureRollsBack() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);
        platform.setDynamicSyncFailNext(true);

        DynamicCommandException error = assertThrows(DynamicCommandException.class,
                () -> service.register(definition("qqmsg", CommandLifecycle.SESSION), "conn-1"));
        assertEquals(DynamicCommandException.Kind.UNAVAILABLE, error.getKind());
        assertTrue(service.snapshot().isEmpty());
    }

    @Test
    @DisplayName("其他连接注销 CONNECTION 命令返回冲突且命令保留；持有者可以注销")
    void unregisterOwnershipConflict() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);
        service.register(definition("qqmsg", CommandLifecycle.CONNECTION), "conn-1");

        DynamicCommandException conflict = assertThrows(DynamicCommandException.class,
                () -> service.unregister("qqmsg", "conn-2"));
        assertEquals(DynamicCommandException.Kind.CONFLICT, conflict.getKind());
        assertEquals(1, service.snapshot().size(), "冲突注销不得移除命令");
        assertEquals(1, platform.getSyncedDynamicCommands().size());

        service.unregister("qqmsg", "conn-1");
        assertTrue(service.snapshot().isEmpty());
        assertTrue(platform.getSyncedDynamicCommands().isEmpty());
    }

    @Test
    @DisplayName("SESSION 命令不绑定连接，任意连接均可注销")
    void sessionUnregisterByOtherConnectionAllowed() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);
        service.register(definition("qqmsg", CommandLifecycle.SESSION), "conn-1");

        service.unregister("qqmsg", "conn-2");
        assertTrue(service.snapshot().isEmpty());
    }

    @Test
    @DisplayName("平台同步抛出异常时注册回滚并返回不可用")
    void syncExceptionRollsBackRegister() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);
        platform.setDynamicSyncThrowNext(true);

        DynamicCommandException error = assertThrows(DynamicCommandException.class,
                () -> service.register(definition("qqmsg", CommandLifecycle.SESSION), "conn-1"));
        assertEquals(DynamicCommandException.Kind.UNAVAILABLE, error.getKind());
        assertTrue(service.snapshot().isEmpty());
    }

    @Test
    @DisplayName("平台同步抛出异常时注销回滚并返回不可用")
    void syncExceptionRollsBackUnregister() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);
        service.register(definition("qqmsg", CommandLifecycle.SESSION), "conn-1");
        platform.setDynamicSyncThrowNext(true);

        DynamicCommandException error = assertThrows(DynamicCommandException.class,
                () -> service.unregister("qqmsg", "conn-1"));
        assertEquals(DynamicCommandException.Kind.UNAVAILABLE, error.getKind());
        assertEquals(1, service.snapshot().size(), "同步异常时注销必须回滚");
    }

    @Test
    @DisplayName("注销不存在的命令返回 NOT_FOUND；注销成功同步平台")
    void unregisterBehavior() {
        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);

        DynamicCommandException missing = assertThrows(DynamicCommandException.class,
                () -> service.unregister("missing", "conn-1"));
        assertEquals(DynamicCommandException.Kind.NOT_FOUND, missing.getKind());

        service.register(definition("qqmsg", CommandLifecycle.SESSION), "conn-1");
        service.unregister("qqmsg", "conn-1");
        assertTrue(service.snapshot().isEmpty());
        assertTrue(platform.getSyncedDynamicCommands().isEmpty());
    }

    @Test
    @DisplayName("持久化文件中的非法条目被跳过，合法条目正常加载")
    void storeSkipsInvalidEntries() throws Exception {
        Path file = tempDir.resolve("custom-commands.json");
        String json = "["
                + "{\"name\":\"good\",\"lifecycle\":\"persistent\"},"
                + "{\"name\":\"BAD NAME\",\"lifecycle\":\"persistent\"},"
                + "{\"name\":\"help\",\"lifecycle\":\"persistent\"}"
                + "]";
        java.nio.file.Files.write(file, json.getBytes(java.nio.charset.StandardCharsets.UTF_8));

        PlatformStubs.RecordingPlatformContext platform = PlatformStubs.recordingPlatformContext();
        DynamicCommandService service = newService(platform);
        service.start();

        assertEquals(1, service.snapshot().size());
        assertEquals("good", service.snapshot().get(0).getName());
    }

}
