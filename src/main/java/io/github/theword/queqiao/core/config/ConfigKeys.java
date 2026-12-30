package io.github.theword.queqiao.core.config;

import io.github.theword.queqiao.core.config.codec.BooleanCodec;
import io.github.theword.queqiao.core.config.codec.IntegerCodec;
import io.github.theword.queqiao.core.config.codec.ListCodec;
import io.github.theword.queqiao.core.config.codec.StringCodec;
import io.github.theword.queqiao.core.config.schema.ConfigKey;
import io.github.theword.queqiao.core.config.schema.ConfigRegistry;
import io.github.theword.queqiao.core.config.schema.ConfigSectionNode;
import io.github.theword.queqiao.core.config.validation.ConfigValidators;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Core 内置配置声明：路径、类型、默认值、校验及注释。保持现有配置路径、结构和默认值兼容。
 *
 * @since 0.6.12
 */
public final class ConfigKeys {

    private ConfigKeys() {
    }

    // 顶层

    public static final ConfigKey<Boolean> ENABLE = ConfigKey.builder("enable", BooleanCodec.INSTANCE)
            .defaultValue(true)
            .comment("是否启用 WebSocket 消息接收与事件分发（关闭不等于停止全部服务）")
            .build();

    public static final ConfigKey<Boolean> DEBUG = ConfigKey.builder("debug", BooleanCodec.INSTANCE)
            .defaultValue(false)
            .comment("是否输出额外的调试日志（可能包含消息、命令等敏感内容）")
            .build();

    public static final ConfigKey<String> SERVER_NAME = ConfigKey.builder("server_name", StringCodec.INSTANCE)
            .defaultValue("Server")
            .comment("服务器名称，当有多个服务器时，请使用不同的命名")
            .build();

    public static final ConfigKey<String> ACCESS_TOKEN =
            ConfigKey.builder("access_token", StringCodec.INSTANCE)
                    .defaultValue("")
                    .comment(
                            "WebSocket 访问令牌，留空时不进行 token 鉴权",
                            "安全提示：若把 websocket_server.host 改为非回环地址而此处留空，",
                            "任何能访问该端口并通过其余握手校验的客户端都可调用已启用的 API，包括启用的命令接口。",
                            "浏览器无法在 WebSocket 握手中设置自定义请求头，只能通过 URL query 传递；",
                            "而 URL 会进入反向代理日志，因此能用请求头的客户端请优先使用请求头。")
                    .build();

    public static final ConfigKey<String> MESSAGE_PREFIX =
            ConfigKey.builder("message_prefix", StringCodec.INSTANCE)
                    .defaultValue("[鹊桥]")
                    .comment("消息前缀（不包含 Title、ActionBar）", "设置为空时不会在消息前面添加前缀")
                    .build();

    public static final ConfigKey<Boolean> ENABLE_TRANSLATION =
            ConfigKey.builder("enable_translation", BooleanCodec.INSTANCE)
                    .defaultValue(false)
                    .comment("是否启用消息翻译功能（需要在 config.yml 同级目录下创建 translate 文件夹）")
                    .build();

    public static final ConfigKey<List<String>> IGNORED_COMMANDS =
            ConfigKey.builder("ignored_commands", ListCodec.INSTANCE)
                    .defaultValueSupplier(ArrayList::new)
                    .comment("忽略的命令列表", "按去除一个前导 / 后的首个空格分隔命令名（转小写）精确匹配，例如 tp；请填写小写名称，别名须单独列出")
                    .build();

    /** 不可通过用户配置取消的内置忽略命令名称；与用户列表取并集，不覆盖用户配置。 */
    public static final Set<String> MANDATORY_IGNORED_COMMANDS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList("l", "login", "register", "reg")));

    /**
     * 返回内置强制忽略名称与用户配置的并集。
     *
     * @param runtime 运行时值存储
     * @return 生效集合
     */
    public static Set<String> effectiveIgnoredCommands(Config runtime) {
        Set<String> result = new LinkedHashSet<>(MANDATORY_IGNORED_COMMANDS);
        result.addAll(runtime.get(IGNORED_COMMANDS));
        return result;
    }

    // websocket_server

    /** WebSocket Server（{@code websocket_server}） */
    public static final class WebSocket {

        private WebSocket() {
        }

        public static final ConfigKey<Boolean> ENABLE =
                ConfigKey.builder("websocket_server.enable", BooleanCodec.INSTANCE)
                        .defaultValue(true)
                        .comment("是否启用")
                        .build();

        public static final ConfigKey<String> HOST =
                ConfigKey.builder("websocket_server.host", StringCodec.INSTANCE)
                        .defaultValue("127.0.0.1")
                        .comment(
                                "WebSocket Server 地址",
                                "默认仅本机可访问；改为 0.0.0.0 等非回环地址前，请先设置 access_token")
                        .build();

        public static final ConfigKey<Integer> PORT =
                ConfigKey.builder("websocket_server.port", IntegerCodec.INSTANCE)
                        .defaultValue(8080)
                        .validator(ConfigValidators.range(1, 65535))
                        .comment("WebSocket Server 监听端口（1~65535；缺失使用默认值，非法值拒绝加载）")
                        .build();
    }

    // websocket_client

    /** WebSocket Client（{@code websocket_client}） */
    public static final class WebSocketClient {

        private WebSocketClient() {
        }

        public static final ConfigKey<Boolean> ENABLE =
                ConfigKey.builder("websocket_client.enable", BooleanCodec.INSTANCE)
                        .defaultValue(false)
                        .comment("是否启用")
                        .build();

        public static final ConfigKey<Integer> RECONNECT_INTERVAL =
                ConfigKey.builder("websocket_client.reconnect_interval", IntegerCodec.INSTANCE)
                        .defaultValue(5)
                        .validator(ConfigValidators.range(1, 3600))
                        .comment("基础重连间隔（秒，1~3600）；非法值拒绝加载，实际退避延迟限制在 1~60 秒")
                        .build();

        public static final ConfigKey<Integer> RECONNECT_MAX_TIMES =
                ConfigKey.builder("websocket_client.reconnect_max_times", IntegerCodec.INSTANCE)
                        .defaultValue(5)
                        .validator(ConfigValidators.range(0, 1000))
                        .comment("最大重连次数（取值范围 0~1000；0 表示禁用自动重连）")
                        .build();

        public static final ConfigKey<List<String>> URL_LIST =
                ConfigKey.builder("websocket_client.url_list", ListCodec.INSTANCE)
                        .defaultValueSupplier(() -> new ArrayList<>(
                                Collections.singletonList("ws://127.0.0.1:8080/minecraft/ws")))
                        .comment("WebSocket 连接地址列表")
                        .build();
    }

    // rcon

    /** Rcon 客户端（{@code rcon}） */
    public static final class Rcon {

        private Rcon() {
        }

        public static final ConfigKey<Boolean> ENABLE = ConfigKey.builder("rcon.enable", BooleanCodec.INSTANCE)
                .defaultValue(false)
                .comment("是否启用")
                .build();

        /** RCON 地址。默认 IPv4 回环地址，避免 localhost 优先解析为 IPv6；具体地址解析由连接端处理。 */
        public static final ConfigKey<String> HOST =
                ConfigKey.builder("rcon.host", StringCodec.INSTANCE)
                        .defaultValue("127.0.0.1")
                        .validator(ConfigValidators.nonBlank())
                        .comment(
                                "Rcon 服务器地址（主机名 / IPv4 / IPv6 / 域名）",
                                "默认使用 IPv4 回环地址，避免 localhost 被解析为 ::1 而 RCON 只监听 IPv4")
                        .build();

        public static final ConfigKey<Integer> PORT = ConfigKey.builder("rcon.port", IntegerCodec.INSTANCE)
                .defaultValue(25575)
                .validator(ConfigValidators.range(1, 65535))
                .comment("RCON 端口（1~65535；缺失使用默认值，非法值拒绝加载）")
                .build();

        public static final ConfigKey<String> PASSWORD =
                ConfigKey.builder("rcon.password", StringCodec.INSTANCE)
                        .defaultValue("")
                        .comment("Rcon 密码")
                        .build();
    }

    // command

    /** 控制台命令接口配置（{@code command}） */
    public static final class Command {

        private Command() {
        }

        public static final ConfigKey<Boolean> ENABLE =
                ConfigKey.builder("command.enable", BooleanCodec.INSTANCE)
                        .defaultValue(false)
                        .comment(
                                "是否允许通过 send_command 接口执行服务端控制台命令（默认关闭）",
                                "开启后任何能连接 WebSocket 的客户端都可以执行控制台命令；监听地址与 access_token 由使用者自行负责",
                                "send_command 只表示命令已提交且未抛出异常，不返回执行输出；需要输出或结果请使用 send_rcon_command")
                        .build();
    }

    /** 状态快照采集配置 */
    public static final class Status {

        private Status() {
        }

        public static final ConfigKey<Integer> REFRESH_INTERVAL_SECONDS =
                ConfigKey.builder("status.refresh_interval_seconds", IntegerCodec.INSTANCE)
                        .defaultValue(10)
                        .validator(ConfigValidators.atLeast(5))
                        .comment("状态快照后台采集间隔（秒，最小 5 秒；数值越大，状态更新越慢）")
                        .build();
    }

    // subscribe_event

    /** 订阅事件（{@code subscribe_event}） */
    public static final class SubscribeEvent {

        private SubscribeEvent() {
        }

        public static final ConfigKey<Boolean> PLAYER_CHAT =
                ConfigKey.builder("subscribe_event.player_chat", BooleanCodec.INSTANCE)
                        .defaultValue(true)
                        .comment("玩家聊天事件监听")
                        .build();

        public static final ConfigKey<Boolean> PLAYER_DEATH =
                ConfigKey.builder("subscribe_event.player_death", BooleanCodec.INSTANCE)
                        .defaultValue(true)
                        .comment("玩家死亡事件监听")
                        .build();

        public static final ConfigKey<Boolean> PLAYER_JOIN =
                ConfigKey.builder("subscribe_event.player_join", BooleanCodec.INSTANCE)
                        .defaultValue(true)
                        .comment("玩家登录事件监听")
                        .build();

        public static final ConfigKey<Boolean> PLAYER_QUIT =
                ConfigKey.builder("subscribe_event.player_quit", BooleanCodec.INSTANCE)
                        .defaultValue(true)
                        .comment("玩家退出事件监听")
                        .build();

        public static final ConfigKey<Boolean> PLAYER_COMMAND =
                ConfigKey.builder("subscribe_event.player_command", BooleanCodec.INSTANCE)
                        .defaultValue(true)
                        .comment("玩家命令事件监听")
                        .build();

        public static final ConfigKey<Boolean> PLAYER_ADVANCEMENT =
                ConfigKey.builder("subscribe_event.player_advancement", BooleanCodec.INSTANCE)
                        .defaultValue(true)
                        .comment("玩家成就事件监听")
                        .build();
    }

    /**
     * 全部核心配置项（按 YAML 中的自然顺序）
     *
     * @return 配置项列表
     */
    public static List<ConfigKey<?>> all() {
        return Collections.unmodifiableList(Arrays.<ConfigKey<?>>asList(
                ENABLE,
                DEBUG,
                SERVER_NAME,
                ACCESS_TOKEN,
                MESSAGE_PREFIX,
                ENABLE_TRANSLATION,
                WebSocket.ENABLE,
                WebSocket.HOST,
                WebSocket.PORT,
                WebSocketClient.ENABLE,
                WebSocketClient.RECONNECT_INTERVAL,
                WebSocketClient.RECONNECT_MAX_TIMES,
                WebSocketClient.URL_LIST,
                Rcon.ENABLE,
                Rcon.HOST,
                Rcon.PORT,
                Rcon.PASSWORD,
                Command.ENABLE,
                Status.REFRESH_INTERVAL_SECONDS,
                SubscribeEvent.PLAYER_CHAT,
                SubscribeEvent.PLAYER_DEATH,
                SubscribeEvent.PLAYER_JOIN,
                SubscribeEvent.PLAYER_QUIT,
                SubscribeEvent.PLAYER_COMMAND,
                SubscribeEvent.PLAYER_ADVANCEMENT,
                IGNORED_COMMANDS));
    }

    /**
     * 区块的注释与排版（供 Writer 生成带注释的 YAML）
     *
     * <p>注意：{@code ignored_commands} 是配置项而非区块，它的注释声明在 {@link #IGNORED_COMMANDS} 上。
     *
     * @return 区块列表
     */
    public static List<ConfigSectionNode> sections() {
        return Collections.unmodifiableList(Arrays.asList(
                ConfigSectionNode.of("websocket_server").comment("WebSocket Server配置项").blankLinesBefore(1),
                ConfigSectionNode.of("websocket_client").comment("WebSocket Client配置项").blankLinesBefore(1),
                ConfigSectionNode.of("rcon").comment("Rcon 客户端配置项").blankLinesBefore(1),
                ConfigSectionNode.of("command").comment("控制台命令接口配置项").blankLinesBefore(1),
                ConfigSectionNode.of("status").comment("状态采集配置项").blankLinesBefore(1),
                ConfigSectionNode.of("subscribe_event").comment("订阅事件配置项").blankLinesBefore(1)));
    }

    /**
     * 把全部核心配置项与区块注册到 Registry
     *
     * @param registry 注册中心
     */
    public static void registerAll(ConfigRegistry registry) {
        for (ConfigKey<?> key : all()) {
            registry.register(key);
        }
        for (ConfigSectionNode section : sections()) {
            registry.register(section);
        }
    }
}
