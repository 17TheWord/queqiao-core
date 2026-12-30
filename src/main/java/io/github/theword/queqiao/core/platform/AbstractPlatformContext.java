package io.github.theword.queqiao.core.platform;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import com.google.gson.JsonElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.theword.queqiao.core.command.dynamic.DynamicCommandDefinition;
import io.github.theword.queqiao.core.constant.BaseConstant;
import io.github.theword.queqiao.core.constant.ServerTypeConstant;
import io.github.theword.queqiao.core.event.model.PlayerModel;
import io.github.theword.queqiao.core.event.model.PlayerSummaryModel;
import io.github.theword.queqiao.core.event.model.ServerPerformance;
import io.github.theword.queqiao.core.event.model.TranslateModel;
import io.github.theword.queqiao.core.event.model.WorldModel;
import io.github.theword.queqiao.core.translation.TranslationService;

/**
 * 平台上下文：core 与具体服务端之间的唯一接入点。
 *
 * <p>平台侧继承本类并实现抽象原语，core 侧只通过本类的公开方法访问平台能力，
 * 因此 core 不依赖任何具体服务端类型。本类只描述"平台本身能做什么"（元数据、玩家查询、
 * 组件转换、广播、私聊、Title、ActionBar、数据目录、翻译服务）；命令来源相关能力
 * （回执与权限判定）属于 {@code CommandExecutionContext}。
 *
 * <p>Core 面向协议调用的平台操作通过 {@link PlatformResult} 表达执行结果，不依赖任何协议类型 ——
 * 把它翻译成协议状态是 {@code Api} 层的职责。平台原生类型（{@code S / C / P}）只出现在
 * 平台适配原语上；Core 侧调用的方法签名中不出现它们，因此持有
 * {@code AbstractPlatformContext<?, ?, ?>} 时仍可直接调用。
 *
 * <p>构造时即持有服务端实例；{@link #getServerType()}、{@link #getServerVersion()} 与
 * {@link #getDataDirectory()} 必须不晚于 Runtime {@code start()} 可用 ——
 * Core 从 {@code start()} 起开始使用它们。
 *
 * <p><b>线程调用契约</b>
 *
 * <p>Core <b>不保证</b>通过本上下文调用的平台方法运行在服务端主线程或其它特定线程。
 * 例如通过 WebSocket 接收的协议请求（{@code HandleProtocolMessage → ProtocolRouter → Api}）
 * 可能<b>直接由 WebSocket 工作线程</b>进入平台 API，也可能来自服务端线程或其它调用线程。
 *
 * <p>因此<b>平台适配实现负责保证平台 API 的线程安全</b>。若某项操作要求在服务端主线程、
 * Server Thread、Region Thread 或 Entity Thread 等特定执行上下文中执行，
 * 平台实现必须自行完成相应调度 —— Core 不提供自动线程切换。
 *
 * <p>若平台实现采用异步调度，必须自行处理异步执行带来的返回值与结果语义：
 * 不能在平台方法已经返回后才真正执行操作，却仍然返回 {@link PlatformResult#success}
 * 之类的"已完成"结果；也不能假定异步任务在本方法返回前已经完成。
 *
 * <p>不同平台的线程约束并不相同（Bukkit / Spigot / Paper 的部分 API 要求主线程，
 * Folia 要求对应 Region 或 Entity 线程，Fabric / Forge / NeoForge 的部分游戏状态操作
 * 要求在 Server Thread），Core 不假设存在统一的调度方式。
 *
 * @param <S> 服务端实例类型
 * @param <C> 消息组件类型
 * @param <P> 玩家类型
 */
public abstract class AbstractPlatformContext<S, C, P> {

    /**
     * 目标玩家不存在时返回给调用方的说明文本。
     */
    private static final String MESSAGE_PLAYER_NOT_FOUND = "Target player not found.";

    /**
     * 平台未实现标题功能时返回的说明文本。
     */
    private static final String MESSAGE_TITLE_UNSUPPORTED = "当前平台未实现标题功能";

    /**
     * 平台未实现 ActionBar 功能的说明
     */
    private static final String MESSAGE_ACTIONBAR_UNSUPPORTED = "当前平台未实现 ActionBar 功能";

    /**
     * 平台未实现控制台命令执行的说明
     */
    private static final String MESSAGE_COMMAND_UNSUPPORTED = "当前平台未实现控制台命令执行";

    /**
     * 平台未实现世界查询的说明
     */
    private static final String MESSAGE_WORLDS_UNSUPPORTED = "当前平台未实现世界查询";

    /**
     * 平台未实现性能采集的说明
     */
    private static final String MESSAGE_PERFORMANCE_UNSUPPORTED = "当前平台未实现服务器性能采集";

    /**
     * 平台未实现动态命令同步的说明
     */
    private static final String MESSAGE_DYNAMIC_COMMANDS_UNSUPPORTED = "当前平台未实现动态命令注册";

    /**
     * 基类自建组件使用的日志实现，logger 名取 {@link BaseConstant#MODULE_NAME}。
     */
    private static final Logger LOGGER = LoggerFactory.getLogger(BaseConstant.MODULE_NAME);

    /**
     * 服务端实例，构造时给出。
     */
    public final S server;

    /**
     * 平台翻译服务，首次 {@link #getTranslationService()} 时创建；volatile + 双重检查。
     */
    private volatile TranslationService translationService;

    public AbstractPlatformContext(S server) {
        this.server = server;
    }

    // ------------------------------------------------------------------
    // 平台元数据
    // ------------------------------------------------------------------

    /**
     * 平台类型
     *
     * <p>应返回 {@link ServerTypeConstant} 中的规范值（如 {@code "fabric"} / {@code "spigot"}），
     * 而不是服务端返回的原始字符串（后者可能形如 {@code "spigot-beta-satshop"}，不可控）。
     *
     * @return 平台类型
     */
    public abstract String getServerType();

    /**
     * 服务端版本
     *
     * @return 服务端版本，未知时可返回 null
     */
    public abstract String getServerVersion();

    /**
     * @return 是否为模组服务端
     * @deprecated 改用 {@link #getDataDirectory()} —— "模组 = config 目录"只是常见规律，
     * 由它推导路径会把平台差异编码进调用方。
     */
    @Deprecated
    public boolean isModServer() {
        return ServerTypeConstant.isModType(getServerType());
    }

    /**
     * 返回 QueQiao 数据目录（{@code config.yml} 与 {@code translate/} 的父目录）。
     *
     * <p>默认根据服务端类型选择 config 或 plugins 目录，且返回相对工作目录的相对路径；
     * 特殊平台可覆盖此方法，覆盖后也允许返回绝对路径。
     *
     * <p>同一个 PlatformContext 生命周期内应返回稳定值 —— Runtime 用它定位配置与翻译。
     *
     * @return 数据目录
     */
    public Path getDataDirectory() {
        return ServerTypeConstant.isModType(getServerType())
                ? Paths.get("config", BaseConstant.MODULE_NAME)
                : Paths.get("plugins", BaseConstant.MODULE_NAME);
    }

    // ------------------------------------------------------------------
    // 平台必须实现的原语
    // ------------------------------------------------------------------

    /**
     * 把 JSON 组件转换为平台自己的组件类型
     *
     * @param json JSON 组件
     * @return 平台组件
     */
    public abstract C jsonToComponent(JsonElement json);

    /**
     * @return 当前在线玩家集合
     */
    public abstract Collection<P> getPlayers();

    /**
     * @param player 玩家
     * @return 玩家昵称
     */
    public abstract String getPlayerName(P player);

    /**
     * @param player 玩家
     * @return 玩家 UUID
     */
    public abstract UUID getPlayerUUID(P player);

    /**
     * 把平台玩家对象转换为 {@link PlayerModel} 快照。
     *
     * @param player 玩家
     * @return {@link PlayerModel} 快照
     */
    public abstract PlayerModel getPlayerModel(P player);

    /**
     * 广播组件给所有玩家。
     *
     * <p>Core 只区分成功与失败，因此不返回任何领域数据；{@code C} 不会离开平台层。
     *
     * @param component 平台组件
     * @return 成功 / 失败结果
     */
    public abstract PlatformResult<Void> broadcast(C component);

    /**
     * 发送组件给指定玩家
     *
     * @param player    玩家
     * @param component 平台组件
     * @return 成功 / 失败结果
     */
    public abstract PlatformResult<Void> sendPrivateMessage(P player, C component);

    // ------------------------------------------------------------------
    // 可选原语：默认表示"平台不支持"，平台按需覆盖
    // ------------------------------------------------------------------

    /**
     * 向所有玩家发送标题（可选能力）
     *
     * <p>默认返回 {@link PlatformResultCode#UNSUPPORTED}，表示当前平台不支持标题。
     * 支持标题的平台覆盖本方法即可。
     *
     * @param title    主标题组件，可为 null
     * @param subtitle 副标题组件，可为 null
     * @param fadeIn   淡入时间（ticks）
     * @param stay     停留时间（ticks）
     * @param fadeOut  淡出时间（ticks）
     * @return 成功 / 失败结果
     */
    public PlatformResult<Void> sendTitleComponent(C title, C subtitle, int fadeIn, int stay, int fadeOut) {
        return PlatformResult.failure(
                PlatformResultCode.UNSUPPORTED, MESSAGE_TITLE_UNSUPPORTED);
    }

    /**
     * 向所有玩家发送 ActionBar（可选能力）
     *
     * <p>默认返回 {@link PlatformResultCode#UNSUPPORTED}，表示当前平台不支持 ActionBar。
     * 支持的平台覆盖本方法即可。
     *
     * @param component 平台组件
     * @return 成功 / 失败结果
     */
    public PlatformResult<Void> sendActionBarComponent(C component) {
        return PlatformResult.failure(
                PlatformResultCode.UNSUPPORTED, MESSAGE_ACTIONBAR_UNSUPPORTED);
    }

    /**
     * 以服务端控制台身份执行一条命令（可选能力）
     *
     * <p>默认返回 {@link PlatformResultCode#UNSUPPORTED}，表示当前平台不支持该能力。
     * 支持控制台命令的平台覆盖本方法即可。
     *
     * <p><b>返回值语义</b>：{@link PlatformResult#isSuccess()} 只表示命令已经交给服务端的
     * 命令系统执行，且分发过程没有抛出异常；它<b>不</b>保证命令在业务上执行成功。
     * Minecraft 的许多命令失败只会向命令来源发送反馈而不会抛出异常，且不同平台能拿到的
     * 返回值并不一致。需要真实输出或结果时请使用 RCON。
     *
     * <p><b>线程与完成语义</b>：平台必须遵守其线程约束（例如 Bukkit 主线程、Fabric/Forge
     * Server thread、Folia 全局 region 线程）。若需要异步调度，必须在命令真正提交执行之后
     * 才返回成功；不允许先返回成功再异步执行。无法等待执行或无法满足线程约束时，应返回
     * {@link PlatformResultCode#UNSUPPORTED} 或 {@link PlatformResultCode#FAILED}，不要伪成功。
     * 本方法运行在 WebSocket 读线程等非平台线程上，线程调度由平台实现负责。
     *
     * <p>命令文本由 Core 规范化：已去除首尾空白与前导 {@code /}，且保证非空白。
     *
     * @param command 已规范化的命令文本（无前导 {@code /}）
     * @return 成功 / 不支持 / 失败结果
     */
    public PlatformResult<Void> executeConsoleCommand(String command) {
        return PlatformResult.failure(
                PlatformResultCode.UNSUPPORTED, MESSAGE_COMMAND_UNSUPPORTED);
    }

    /**
     * 返回全部世界的统计快照（可选能力）
     *
     * <p>默认返回 {@link PlatformResultCode#UNSUPPORTED}，表示当前平台不支持世界查询。
     * 支持多世界的平台覆盖本方法即可；无世界概念的平台（如代理端）保持默认实现。
     *
     * <p><b>返回内容</b>：列表不得为 null，元素不得为 null，每个世界的 {@code name} 必须唯一且非空；
     * 不支持的字段填充为 null 即可（见 {@link WorldModel}）。
     * 列表与元素应为快照副本，调用方可能跨线程读取或缓存。
     *
     * <p><b>线程与一致性</b>：本方法可能由状态查询线程/WebSocket 读线程调用；
     * 若平台 API 只能在主线程/Server thread/region thread 访问，平台实现需自行调度并遵守
     * {@link #getPlayerModel(Object)} 同等的弱一致快照约定；不得返回未填充实际状态的占位对象。
     *
     * @return 成功时 data 为世界统计列表；不支持或失败时返回对应失败结果
     */
    public PlatformResult<List<WorldModel>> getWorlds() {
        return PlatformResult.failure(
                PlatformResultCode.UNSUPPORTED, MESSAGE_WORLDS_UNSUPPORTED);
    }

    /**
     * 返回服务器性能快照（可选能力）
     *
     * <p>默认返回 {@link PlatformResultCode#UNSUPPORTED}，表示当前平台不支持性能采集。
     * 支持性能采集的平台覆盖本方法即可，采集结果会写入 {@code get_status} 的
     * {@code tps} / {@code mspt} 字段。
     *
     * <p><b>指标语义</b>：TPS 与 MSPT 是服务器级指标。Paper 可直接读取
     * 1 / 5 / 15 分钟 TPS 与平均 MSPT；Fabric / Forge / NeoForge 等平台可基于 tick 时间自行计算。
     * Folia 多 region 线程、Velocity 等没有单一全局 TPS 的平台应保持默认实现或返回
     * {@code null} 字段，不要伪造全局数值。
     *
     * <p><b>线程与一致性</b>：本方法可能由状态采集线程调用；若平台 API 只能在主线程 /
     * Server thread / region thread 访问，平台实现需自行调度并遵守弱一致快照约定。
     *
     * <p><b>返回值</b>：成功时 data 可为 {@code null} 或仅填充部分字段（见 {@link ServerPerformance}）；
     * 无法采集时返回 {@link PlatformResultCode#UNSUPPORTED} 或失败结果，Core 会将其视为
     * {@code tps = null} / {@code mspt = null}。
     *
     * @return 成功时 data 为性能快照；不支持或失败时返回对应失败结果
     */
    public PlatformResult<ServerPerformance> getServerPerformance() {
        return PlatformResult.failure(
                PlatformResultCode.UNSUPPORTED, MESSAGE_PERFORMANCE_UNSUPPORTED);
    }

    /**
     * 把当前动态命令定义全量同步到平台命令表（可选能力）
     *
     * <p>默认返回 {@link PlatformResultCode#UNSUPPORTED}，表示当前平台不支持动态注册命令。
     * 支持动态命令的平台覆盖本方法，把 {@code definitions} 挂载到 QueQiao 主命令
     * {@code /queqiao} 下，并处理增删与变更（全量快照语义：以本次列表为当前完整集合）。
     *
     * <p><b>执行语义</b>：动态命令节点只负责让命令存在（补全、描述、权限），执行时不做任何业务；
     * 玩家执行命令后仍由平台原有的 {@code player_command} 事件广播。平台不得为动态命令额外
     * 拦截或补发事件。
     *
     * <p><b>线程契约</b>：本方法可能由 WebSocket 线程调用；平台实现负责调度到自身主线程并
     * 等待同步完成后返回，不能异步提交后立即返回成功。返回值只表示命令表已按本次快照更新，
     * 不保证在线客户端补全树已立即刷新（平台应尽力刷新）。
     *
     * @param definitions 当前全部动态命令定义快照，不得为 null
     * @return 成功 / 失败结果
     */
    public PlatformResult<Void> syncDynamicCommands(List<DynamicCommandDefinition> definitions) {
        return PlatformResult.failure(
                PlatformResultCode.UNSUPPORTED, MESSAGE_DYNAMIC_COMMANDS_UNSUPPORTED);
    }

    /**
     * 带提交有效性检查的动态命令同步。
     *
     * <p>兼容旧适配器：默认在调用旧方法前检查。会切换线程的适配器应覆盖此重载，
     * 在实际修改命令表的线程、提交之前再次检查；返回失败后不得迟到提交。
     * 直接提交的平台也应将检查与实际写入置于同一串行边界。
     * 此检查无锁，不会等待 Core 的 Service 监视器。
     *
     * @param definitions 全量定义快照
     * @param canCommit 本次同步仍有效，false 时不得修改平台
     * @param isActive 在实际执行时检查绑定的定义仍有效（与原 Runtime 绑定，不可替换为当前全局 Runtime）
     * @return 实际提交结果
     */
    public PlatformResult<Void> syncDynamicCommands(
            List<DynamicCommandDefinition> definitions,
            BooleanSupplier canCommit,
            Predicate<DynamicCommandDefinition> isActive) {
        if (canCommit == null || !canCommit.getAsBoolean()) {
            return PlatformResult.failure(PlatformResultCode.FAILED, "动态命令同步已失效");
        }
        return syncDynamicCommands(definitions);
    }

    // ------------------------------------------------------------------
    // 翻译能力（归属平台：目录与原生解析方式由平台决定）
    // ------------------------------------------------------------------

    /**
     * 返回本平台的翻译服务。
     *
     * <p>基类负责创建，平台无需自己 new：同一个上下文实例始终返回同一个
     * {@link TranslationService}，目录取自 {@link #getDataDirectory()} 下的 {@code translate}。
     * 首次调用时才创建（线程安全的懒初始化），且创建过程不读磁盘 ——
     * 是否加载由 {@link TranslationService#reload(boolean)} 决定。
     *
     * @return 平台翻译服务，永不为 null
     */
    public final TranslationService getTranslationService() {
        TranslationService service = translationService;
        if (service == null) {
            synchronized (this) {
                service = translationService;
                if (service == null) {
                    service = new TranslationService(
                            getDataDirectory().resolve("translate"), LOGGER);
                    translationService = service;
                }
            }
        }
        return service;
    }

    protected final TranslateModel buildTranslateModel(
            String key,
            Object[] args,
            Function<Object, TranslateModel> parseArgument,
            String fallbackText
    ) {
        TranslateModel[] children = new TranslateModel[args.length];
        String[] formattedArgs = new String[args.length];

        for (int i = 0; i < args.length; i++) {
            TranslateModel child = parseArgument.apply(args[i]);
            children[i] = child;
            formattedArgs[i] = child.getText();
        }

        String text = getTranslationService().translate(key, formattedArgs);

        if (text == null || text.equals(key)) {
            text = fallbackText;
        }

        return new TranslateModel(key, children, text);
    }

    /**
     * 把平台原生消息组件解析为 {@link TranslateModel}（可选能力）。
     *
     * <p>默认返回 {@code null}，表示平台不提供结构化解析 —— 这是合法状态，Core 与 Runtime
     * 都不会因此失败。具备"翻译键 + 参数"结构的平台可覆盖本方法，把组件递归拆成
     * {@link TranslateModel}。
     *
     * <p>无法解析时，平台可以使用自己的原始显示文本作为
     * {@link TranslateModel#getText()} 的取值；但不要把渲染文本当作
     * {@link TranslateModel#getKey()} 或 {@link TranslateModel#getArgs()} 的结构化解析结果。
     *
     * @param component 平台组件
     * @return 解析结果；平台未提供结构化解析时返回 null
     */
    public TranslateModel parseTranslateModel(C component) {
        return null;
    }

    // ------------------------------------------------------------------
    // core 提供调用的方法
    // ------------------------------------------------------------------

    /**
     * 广播 JSON 组件给所有玩家
     *
     * @param json JSON 组件
     * @return 成功 / 失败结果
     */
    public final PlatformResult<Void> broadcast(JsonElement json) {
        return broadcast(jsonToComponent(json));
    }

    /**
     * 根据玩家名称或 UUID 查找在线玩家。
     *
     * <p>当同时提供名称和 UUID 时，优先使用 UUID 进行查找，名称不参与匹配。
     * 当未提供 UUID 时，才使用名称进行查找。
     *
     * <p>如果名称和 UUID 均未提供，或未找到匹配的在线玩家，则返回 {@code null}。
     *
     * @param name 玩家名称，可以为 {@code null} 或空字符串
     * @param uuid 玩家 UUID 字符串，可以为 {@code null} 或空字符串
     * @return 匹配的在线玩家，未找到时返回 {@code null}
     */
    public final P findPlayer(String name, String uuid) {
        boolean hasName = name != null && !name.isEmpty();
        boolean hasUuid = uuid != null && !uuid.isEmpty();

        if (!hasName && !hasUuid) {
            return null;
        }

        for (P player : getPlayers()) {
            if (hasUuid) {
                UUID playerUuid = getPlayerUUID(player);
                if (playerUuid != null && playerUuid.toString().equals(uuid)) {
                    return player;
                }
            } else {
                String playerName = getPlayerName(player);
                if (playerName != null && playerName.equals(name)) {
                    return player;
                }
            }
        }

        return null;
    }

    /**
     * 发送标题给所有玩家
     *
     * @param title    主标题，可为 null
     * @param subtitle 副标题，可为 null
     * @param fadeIn   淡入时间（ticks）
     * @param stay     停留时间（ticks）
     * @param fadeOut  淡出时间（ticks）
     * @return 成功 / 失败结果；平台不支持时返回 {@link PlatformResultCode#UNSUPPORTED}
     */
    public final PlatformResult<Void> sendTitle(JsonElement title, JsonElement subtitle,
                                                int fadeIn, int stay, int fadeOut) {
        C titleComponent = title == null ? null : jsonToComponent(title);
        C subtitleComponent = subtitle == null ? null : jsonToComponent(subtitle);
        return sendTitleComponent(titleComponent, subtitleComponent, fadeIn, stay, fadeOut);
    }

    /**
     * 发送 ActionBar 给所有玩家
     *
     * @param json ActionBar 内容，JSON 格式
     * @return 成功 / 失败结果；平台不支持时返回 {@link PlatformResultCode#UNSUPPORTED}
     */
    public final PlatformResult<Void> sendActionBar(JsonElement json) {
        return sendActionBarComponent(jsonToComponent(json));
    }

    /**
     * 查找玩家、发送私聊，并返回结果。
     *
     * @param nickname 目标玩家昵称，可为 null
     * @param uuid     目标玩家 UUID，可为 null
     * @param json     消息内容，JSON 格式
     * @return 未找到玩家时为 {@link PlatformResultCode#PLAYER_NOT_FOUND}；
     * 发送失败时透传发送结果码；成功时 data 为目标玩家的 {@link PlayerModel} 快照
     */
    public final PlatformResult<PlayerModel> sendPrivateMessage(String nickname, UUID uuid, JsonElement json) {
        P player = findPlayer(nickname, uuid == null ? null : uuid.toString());
        if (player == null) {
            return PlatformResult.failure(PlatformResultCode.PLAYER_NOT_FOUND, MESSAGE_PLAYER_NOT_FOUND);
        }

        PlatformResult<Void> sent = sendPrivateMessage(player, jsonToComponent(json));
        if (!sent.isSuccess()) {
            return PlatformResult.failure(sent.getCode(), sent.getMessage());
        }

        return PlatformResult.success(new PlayerModel(getPlayerName(player), getPlayerUUID(player)));
    }

    /**
     * 查找在线玩家并返回其 {@link PlayerModel} 快照。
     *
     * <p>查找规则完全委托给 {@link #findPlayer(String, String)}：同时提供名称与 UUID 时以 UUID 为准。
     * 该能力服务于 {@code get_player} 协议——之所以放在平台层而不是 Api 层，
     * 是因为玩家类型 {@code P} 只有平台侧认识，Api 无法对通配类型完成
     * "先查找、再取模型"的两步调用。
     *
     * <p><b>只能查到在线玩家</b>：数据源是 {@link #getPlayers()}，离线玩家一律视为不存在。
     *
     * <p><b>线程安全</b>：{@link #getPlayerModel(Object)} 读取的是实体当前状态
     * （血量、坐标等），若本方法在服务端主线程之外被调用（例如 WebSocket 读线程），
     * 返回的快照是<b>弱一致</b>的——数值可能取自不同 tick。需要强一致时应由调用方
     * 自行调度到主线程，本方法不做线程切换。
     *
     * @param name 玩家名称，可以为 {@code null} 或空字符串
     * @param uuid 玩家 UUID 字符串，可以为 {@code null} 或空字符串
     * @return 未找到时 {@link PlatformResultCode#PLAYER_NOT_FOUND}；
     * 成功时 data 为玩家快照
     */
    public final PlatformResult<PlayerModel> findPlayerModel(String name, String uuid) {
        P player = findPlayer(name, uuid);
        if (player == null) {
            return PlatformResult.failure(PlatformResultCode.PLAYER_NOT_FOUND, MESSAGE_PLAYER_NOT_FOUND);
        }
        return PlatformResult.success(getPlayerModel(player));
    }

    /**
     * 返回全部在线玩家的摘要快照。
     *
     * <p>服务于 {@code get_player_list} 协议。每个元素只含昵称与 UUID，
     * <b>不读取</b> {@link #getPlayerModel(Object)} 里的血量、坐标等实体状态——
     * 一方面列表会把读取次数乘以在线人数，另一方面那些字段需要更强的线程一致性保证。
     *
     * <p>返回的是<b>调用瞬间</b>的副本：之后玩家增减不会影响已返回的列表，
     * 但列表内部各元素仍可能来自不同时刻的遍历（{@link #getPlayers()} 本身的语义）。
     *
     * <p>列表顺序由 {@link #getPlayers()} 决定，Core 不排序、不去重。
     *
     * @return 在线玩家摘要列表；没有在线玩家时返回空列表，<b>不</b>返回 null
     */
    public final List<PlayerSummaryModel> getPlayerSummaries() {
        Collection<P> players = getPlayers();
        List<PlayerSummaryModel> summaries = new ArrayList<>(players.size());
        for (P player : players) {
            summaries.add(new PlayerSummaryModel(getPlayerName(player), getPlayerUUID(player)));
        }
        return summaries;
    }
}
