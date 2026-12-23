package io.github.theword.queqiao.core.command;

import io.github.theword.queqiao.core.command.builtin.ListCommand;
import io.github.theword.queqiao.core.command.builtin.ReconnectCommand;
import io.github.theword.queqiao.core.command.builtin.HelpCommand;
import io.github.theword.queqiao.core.command.builtin.InfoCommand;
import io.github.theword.queqiao.core.constant.CommandConstant;
import io.github.theword.queqiao.core.config.io.ConfigStore;
import io.github.theword.queqiao.core.runtime.QueQiaoRuntime;
import io.github.theword.queqiao.core.support.FakeCommandExecutionContext;
import io.github.theword.queqiao.core.support.PlatformStubs;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 命令层测试（WS-E：E5 / E6 / E7）
 *
 * <p>
 * 覆盖三条直接读取 Manager 状态的命令：{@code server info}、{@code client list}、
 * {@code client reconnect}。
 *
 * <p>
 * <b>测试方式</b>：写一份配置夹具到 {@code plugins/queqiao/config.yml}（结束时还原原文件），
 * 其中服务端端口使用测试时选定的空闲端口、客户端 URL 指向一个无人监听的端口，
 * 然后创建并启动 {@code QueQiaoRuntime} —— 即可得到"活的" Manager 与真实监听的服务端。
 * 命令对象所需的依赖（命令返回服务、Logger、Config、Manager）全部从该 Runtime 显式取得。
 *
 * <p>
 * <b>已知代价</b>：本类会写工作目录下的配置文件并绑定端口（属评审记录的测试隔离欠债）；
 * 端口用"绑定 0 号端口取空闲端口再释放"获取，存在极小竞态窗口。
 */
@Isolated
class CommandLayerTest {

    static {
        System.setProperty("org.slf4j.simpleLogger.defaultLogLevel", "warn");
    }

    private static final Logger LOGGER = LoggerFactory.getLogger(CommandLayerTest.class);

    private static final String SERVER_NAME = "TestServer";

    /**
     * 测试用的平台原生命令来源占位对象
     */
    private static final Object NATIVE_SOURCE = new Object();

    /**
     * 记录型平台上下文：仅供 Runtime 构造使用。
     *
     * <p>命令回执已不再经过平台上下文——它走 {@link FakeCommandExecutionContext}。
     */
    private final PlatformStubs.RecordingPlatformContext PLATFORM =
            PlatformStubs.recordingPlatformContext();

    /**
     * 当前用例的 Runtime（由 {@link #startRuntime()} 创建并启动）
     */
    private QueQiaoRuntime runtime;

    /**
     * 创建并启动 Runtime；命令树所需的 Manager 只有在 start() 之后才存在
     */
    private void startRuntime() {
        runtime = QueQiaoRuntime.create(null, PLATFORM, null);
        runtime.start();
    }

    @AfterEach
    void tearDown() {
        QueQiaoRuntime current = runtime;
        runtime = null;
        if (current != null) {
            current.shutdown();
        }
    }

    // ------------------------------------------------------------------
    // E5：server info 只读一次连接集合
    // ------------------------------------------------------------------

    @Test
    @DisplayName("server info 列出全部连接且编号连续（E5）")
    void infoCommandListsAllConnections() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            // 必须先等到端口真正可连：WebSocketServer#start() 只是起一个 selector 线程，
            // 真正的 bind 在该线程里异步完成。若客户端抢在 bind 之前 connect，会拿到
            // ECONNREFUSED，而 Java-WebSocket 客户端不会自动重连，onOpen 永远不会触发
            // ——表现为 awaitOpen 干等 10 秒后失败（CI 上就是这样挂的）。
            awaitCondition(() -> isPortAccepting(serverPort), 10_000L, "WebSocket Server 应完成监听");

            ProbeClient first = new ProbeClient(serverPort);
            ProbeClient second = new ProbeClient(serverPort);
            try {
                first.connect();
                second.connect();
                assertTrue(first.awaitOpen(10_000L), "第一个客户端应完成握手");
                assertTrue(second.awaitOpen(10_000L), "第二个客户端应完成握手");
                awaitCondition(
                        () -> runtime.getWebsocketManager().getWsServer().getConnections().size() == 2,
                        10_000L,
                        "服务端应登记 2 个连接");

                FakeCommandExecutionContext<Object> source = new FakeCommandExecutionContext<>(NATIVE_SOURCE);
                new InfoCommand<>(LOGGER, () -> runtime.getConfig(), () -> runtime.getWebsocketManager())
                        .execute(source, Collections.emptyList());
                List<String> messages = source.getReplies();

                assertTrue(containsAny(messages, "已有 2 个连接"), "应报告 2 个连接，实际=" + messages);
                assertTrue(containsAny(messages, "1 来自"), "应有第 1 条连接明细，实际=" + messages);
                assertTrue(containsAny(messages, "2 来自"), "应有第 2 条连接明细，实际=" + messages);
                assertTrue(containsAny(messages, "127.0.0.1"), "连接明细应含远端地址，实际=" + messages);
            } finally {
                first.close();
                second.close();
            }
        }
    }

    // ------------------------------------------------------------------
    // E6：client list 取一次配置副本 + 编号从 1 开始
    // ------------------------------------------------------------------

    @Test
    @DisplayName("client list 编号从 1 开始且数量正确（E6）")
    void listCommandNumbersFromOne() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            FakeCommandExecutionContext<Object> source = new FakeCommandExecutionContext<>(NATIVE_SOURCE);
            new ListCommand<>(LOGGER, () -> runtime.getConfig(), () -> runtime.getWebsocketManager())
                    .execute(source, Collections.emptyList());
            List<String> messages = source.getReplies();

            assertTrue(containsAny(messages, "共 2 个 Client"), "应报告 2 个 Client，实际=" + messages);
            assertTrue(containsAny(messages, "1 连接至"), "编号应从 1 开始，实际=" + messages);
            assertTrue(containsAny(messages, "2 连接至"), "应有第 2 项，实际=" + messages);
            assertTrue(
                    messages.stream().noneMatch(message -> message.contains("0 连接至")),
                    "不应出现从 0 开始的编号，实际=" + messages);
        }
    }

    // ------------------------------------------------------------------
    // E7：reconnect 措辞与语义
    // ------------------------------------------------------------------

    @Test
    @DisplayName("client reconnect 提示为“已安排重连”而非“已重新连接”（E7）")
    void reconnectCommandReportsScheduledInsteadOfConnected() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            FakeCommandExecutionContext<Object> source = new FakeCommandExecutionContext<>(NATIVE_SOURCE);
            new ReconnectCommand<>(LOGGER, () -> runtime.getWebsocketManager())
                    .reconnect(source, false);
            List<String> messages = source.getReplies();

            assertTrue(
                    containsAny(messages, CommandConstant.RECONNECTED),
                    "应使用“已安排重连”措辞，实际=" + messages);
            assertTrue(
                    containsAny(messages, "正在重连未打开的 Websocket Client"),
                    "起始提示应为动作描述，实际=" + messages);
            // 两个客户端都未打开（指向无人监听的端口），因此都应被安排重连
            assertTrue(
                    messages.stream().filter(message -> message.contains("正在尝试重连")).count() == 2,
                    "两个未连接的客户端都应被安排重连，实际=" + messages);
        }
    }

    // ------------------------------------------------------------------
    // 路由（§26.6）
    // ------------------------------------------------------------------

    /**
     * 构造命令路由：依赖全部来自当前 Runtime（与平台侧装配方式一致）
     */
    private CommandRouter<Object> newRouter() {
        return new CommandRouter<>(
                LOGGER, runtime.getConfig(), runtime.getWebsocketManager(), runtime::reload);
    }

    @Test
    @DisplayName("路由：空参数落到根命令")
    void routingWithEmptyArgsHitsRoot() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(NATIVE_SOURCE);
            int signal = newRouter().execute(context, new String[0]);

            assertTrue(
                    context.hasReplyContaining("请使用帮助命令查看可用子命令"),
                    "空参数应执行根命令，实际=" + context.getReplies());
            assertTrue(signal == CommandConstant.SUCCESS_SIGNAL, "根命令应返回成功信号");
        }
    }

    @Test
    @DisplayName("路由：一级子命令 help")
    void routingHitsFirstLevelChild() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(NATIVE_SOURCE);
            newRouter().execute(context, new String[]{"help"});

            assertTrue(
                    context.hasReplyContaining("获取命令帮助"),
                    "help 应输出命令树（含自身描述），实际=" + context.getReplies());
        }
    }

    @Test
    @DisplayName("路由：二级子命令 client list")
    void routingHitsNestedChild() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(NATIVE_SOURCE);
            newRouter().execute(context, new String[]{"client", "list"});

            assertTrue(
                    context.hasReplyContaining("共 2 个 Client"),
                    "client list 应输出客户端列表，实际=" + context.getReplies());
        }
    }

    @Test
    @DisplayName("路由：未知子命令回退到已匹配的最深节点（不抛异常）")
    void routingFallsBackToDeepestMatchedNode() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(NATIVE_SOURCE);
            int signal = newRouter().execute(context, new String[]{"__unknown__"});

            assertTrue(
                    context.hasReplyContaining("请使用帮助命令查看可用子命令"),
                    "未知子命令应回退到根命令，实际=" + context.getReplies());
            assertTrue(signal == CommandConstant.SUCCESS_SIGNAL);
        }
    }

    // ------------------------------------------------------------------
    // 格式化占位符（§6）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("client reconnect 的回执包含实际 WebSocket URI，且无残留占位符")
    void reconnectReplyContainsActualUri() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(NATIVE_SOURCE);
            new ReconnectCommand<>(LOGGER, () -> runtime.getWebsocketManager()).reconnect(context, false);

            List<String> messages = context.getReplies();
            String expectedUrlPrefix = "ws://127.0.0.1:" + deadPort;

            assertTrue(
                    messages.stream().anyMatch(message -> message.contains(expectedUrlPrefix)),
                    "回执必须包含实际 URI（" + expectedUrlPrefix + "），实际=" + messages);
            assertTrue(
                    messages.stream().noneMatch(message -> message.contains("{}")),
                    "回执不得残留未替换的 {} 占位符，实际=" + messages);
            assertTrue(
                    messages.stream().noneMatch(message -> message.contains("%s")),
                    "回执不得残留未替换的 %s 占位符，实际=" + messages);
        }
    }

    // ------------------------------------------------------------------
    // 注册生命周期：首次 dispatch 自动冻结（§4）
    // ------------------------------------------------------------------

    @Test
    @DisplayName("首次 execute 后命令树被冻结，结构不可再修改")
    void routerFreezesTreeOnFirstDispatch() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            CommandRouter<Object> router = newRouter();
            assertFalse(router.getRootCommand().isFrozen(), "构造后不应自动冻结");

            FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(NATIVE_SOURCE);
            router.execute(context, new String[]{"help"});

            assertTrue(router.getRootCommand().isFrozen(), "首次 execute 后应已冻结");
            assertThrows(
                    IllegalStateException.class,
                    () -> router.getRootCommand().addChild(new HelpCommand<>(LOGGER)),
                    "冻结后不得再注册子命令");
        }
    }

    // ------------------------------------------------------------------
    // Locale 无关性（§7 / §8）
    // ------------------------------------------------------------------

    /**
     * 名称含大写 {@code I} 的探针节点
     *
     * <p>在 Turkish locale 下 {@code "INFO".toLowerCase()} 会变成 {@code "ınfo"}（无点 ı），
     * 而用户输入的 {@code "i"} 仍是有点 i —— 若补全用默认 Locale 匹配，两者对不上，
     * {@code INFO} 就会从候选里消失。命令名含大写 I 才暴露这个问题，
     * 而内置命令恰好全是小写，所以必须用探针节点来固定这条回归。
     */
    private static final class UpperCaseProbeNode extends CommandNode<Object> {

        private UpperCaseProbeNode() {
            super(LOGGER);
        }

        @Override
        public String getName() {
            return "INFO";
        }

        @Override
        public String getDescription() {
            return "大写 I 探针节点";
        }

        @Override
        protected void onExecute(CommandExecutionContext<Object> context, List<String> args) {
            // 探针：不需要执行行为
        }
    }

    @Test
    @DisplayName("tab 补全不受默认 Locale 影响（Turkish i 回归）")
    void tabCompletionIsLocaleIndependent() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            CommandRouter<Object> router = newRouter();
            router.getRootCommand().addChild(new UpperCaseProbeNode());

            FakeCommandExecutionContext<Object> context = new FakeCommandExecutionContext<>(NATIVE_SOURCE);

            Locale original = Locale.getDefault();
            List<String> completions;
            try {
                Locale.setDefault(new Locale("tr", "TR"));
                completions = router.tabComplete(context, new String[] {"i"});
            } finally {
                Locale.setDefault(original);
            }

            assertTrue(
                    completions.contains("INFO"),
                    "Turkish locale 下输入 i 仍应补全 INFO（补全必须用 Locale.ROOT），实际=" + completions);
        }
    }

    @Test
    @DisplayName("tab 补全过滤未列出节点，并放行公开节点（requiresPermission=false）")
    void tabCompletionFiltersListedAndPermission() throws Exception {
        int serverPort = findFreePort();
        int deadPort = findFreePort();

        try (ConfigFixture ignored = new ConfigFixture(serverPort, deadPort)) {
            startRuntime();

            CommandRouter<Object> router = newRouter();
            CommandNode<Object> hiddenParent = new CommandNode<Object>(LOGGER) {
                @Override
                public String getName() {
                    return "hidden_probe";
                }

                @Override
                public String getDescription() {
                    return "未列出探针";
                }

                @Override
                public boolean isListed() {
                    return false;
                }

                @Override
                protected void onExecute(CommandExecutionContext<Object> context, List<String> args) {
                }
            };
            hiddenParent.addChild(new CommandNode<Object>(LOGGER) {
                @Override
                public String getName() {
                    return "leaked_child";
                }

                @Override
                public String getDescription() {
                    return "隐藏节点的公开子节点";
                }

                @Override
                public boolean requiresPermission() {
                    return false;
                }

                @Override
                protected void onExecute(CommandExecutionContext<Object> context, List<String> args) {
                }
            });
            router.getRootCommand().addChild(hiddenParent);
            router.getRootCommand().addChild(new CommandNode<Object>(LOGGER) {
                @Override
                public String getName() {
                    return "public_probe";
                }

                @Override
                public String getDescription() {
                    return "公开探针";
                }

                @Override
                public boolean requiresPermission() {
                    return false;
                }

                @Override
                protected void onExecute(CommandExecutionContext<Object> context, List<String> args) {
                }
            });

            FakeCommandExecutionContext<Object> context =
                    new FakeCommandExecutionContext<>(NATIVE_SOURCE, false);
            List<String> completions = router.tabComplete(context, new String[] {""});

            assertTrue(
                    completions.contains("public_probe"),
                    "公开节点应出现在补全中，实际=" + completions);
            assertFalse(
                    completions.contains("hidden_probe"),
                    "未列出节点不应出现在补全中，实际=" + completions);
            assertFalse(
                    completions.contains("help"),
                    "无权限的普通节点不应出现在补全中，实际=" + completions);

            List<String> hiddenSubtree = router.tabComplete(context, new String[] {"hidden_probe", ""});
            assertTrue(
                    hiddenSubtree.isEmpty(),
                    "经过未列出节点时不应补全其子树，实际=" + hiddenSubtree);
            List<String> hiddenDescendant = router.tabComplete(
                    context, new String[] {"hidden_probe", "leaked_child"});
            assertTrue(
                    hiddenDescendant.isEmpty(),
                    "未列出节点的后代入参也不应产生补全，实际=" + hiddenDescendant);
            List<String> deniedSubtree = router.tabComplete(context, new String[] {"client", ""});
            assertTrue(
                    deniedSubtree.isEmpty(),
                    "无权限的中间节点不应继续补全其子树，实际=" + deniedSubtree);
        }
    }

    // ------------------------------------------------------------------
    // 测试辅助
    // ------------------------------------------------------------------

    private static boolean containsAny(List<String> messages, String fragment) {
        return messages.stream().anyMatch(message -> message.contains(fragment));
    }

    private static void awaitCondition(BooleanSupplier condition, long timeoutMillis, String description)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(50L);
        }
        throw new AssertionError("等待超时（" + timeoutMillis + "ms）：" + description);
    }

    private static int findFreePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            return socket.getLocalPort();
        }
    }

    /**
     * 探测端口是否已经可以建立 TCP 连接
     *
     * <p>只做一次短超时的 {@code connect}：连接成功即说明服务端已完成 bind。
     * 这条裸 TCP 连接不会污染 {@code getConnections()}——Java-WebSocket 只在
     * <b>握手成功</b>后才把连接登记进去，探测连接在握手前就关闭了。
     *
     * @param port 端口
     * @return true 表示端口已在监听
     */
    private static boolean isPortAccepting(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 连接到测试服务端的探测客户端
     */
    private static final class ProbeClient extends WebSocketClient {

        private final CountDownLatch openLatch = new CountDownLatch(1);

        private ProbeClient(int port) throws Exception {
            super(new URI("ws://127.0.0.1:" + port + "/minecraft/ws"));
            addHeader("x-self-name", SERVER_NAME);
            addHeader("x-client-origin", "test-probe");
        }

        @Override
        public void onOpen(ServerHandshake serverHandshake) {
            openLatch.countDown();
        }

        @Override
        public void onMessage(String message) {
        }

        @Override
        public void onClose(int code, String reason, boolean remote) {
        }

        @Override
        public void onError(Exception exception) {
        }

        private boolean awaitOpen(long timeoutMillis) throws InterruptedException {
            return openLatch.await(timeoutMillis, TimeUnit.MILLISECONDS);
        }
    }

    /**
     * 配置夹具：服务端监听空闲端口、客户端指向无人监听的端口；结束时还原原配置
     */
    private static final class ConfigFixture implements AutoCloseable {

        private static final Path CONFIG_PATH = ConfigStore.resolveConfigPath(
                PlatformStubs.noopPlatformContext().getDataDirectory());
        private static final Path BACKUP_PATH = CONFIG_PATH.resolveSibling(CONFIG_PATH.getFileName() + ".bak");

        private final byte[] previousContent;

        private ConfigFixture(int serverPort, int deadPort) throws IOException {
            this.previousContent = Files.exists(CONFIG_PATH) ? Files.readAllBytes(CONFIG_PATH) : null;
            Files.createDirectories(CONFIG_PATH.getParent());

            String content = String.join("\n",
                    "enable: true",
                    "debug: false",
                    "server_name: \"" + SERVER_NAME + "\"",
                    "access_token: \"\"",
                    "message_prefix: \"[鹊桥]\"",
                    "enable_translation: false",
                    "websocket_server:",
                    "  enable: true",
                    "  host: \"127.0.0.1\"",
                    "  port: " + serverPort,
                    "websocket_client:",
                    "  enable: true",
                    "  reconnect_interval: 1",
                    "  reconnect_max_times: 1",
                    "  url_list:",
                    "    - \"ws://127.0.0.1:" + deadPort + "/client-a\"",
                    "    - \"ws://127.0.0.1:" + deadPort + "/client-b\"",
                    "rcon:",
                    "  enable: false",
                    "  port: 25575",
                    "  password: \"\"",
                    "subscribe_event:",
                    "  player_chat: false",
                    "  player_death: false",
                    "  player_join: false",
                    "  player_quit: false",
                    "  player_command: false",
                    "  player_advancement: false",
                    "ignored_commands: []",
                    "");

            Files.write(CONFIG_PATH, content.getBytes(StandardCharsets.UTF_8));
            LOGGER.info("已写入命令层测试配置：serverPort={}, deadPort={}", serverPort, deadPort);
        }

        @Override
        public void close() throws IOException {
            if (previousContent != null) {
                Files.write(CONFIG_PATH, previousContent);
                return;
            }
            Files.deleteIfExists(CONFIG_PATH);
            Files.deleteIfExists(BACKUP_PATH);
        }
    }
}
