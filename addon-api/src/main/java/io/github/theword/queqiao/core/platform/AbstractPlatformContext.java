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
 * Core 的平台能力边界。平台实现原生类型 S/C/P 的操作，结果以 PlatformResult 表达，由 API 层映射协议状态。Core 不负责线程调度；
 * 平台需遵守服务端线程约束，异步操作不得提前报告完成。元数据与目录须在 Runtime.start 前可用。
 *
 * @param <S> 服务端实例类型
 * @param <C> 消息组件类型
 * @param <P> 玩家类型
 */
public abstract class AbstractPlatformContext<S, C, P> implements PlatformMetadata, Messaging,
        PlayerQueries, WorldQueries, ConsoleCommands, ServerMetrics, DynamicCommandSync {

    /** 目标玩家不存在时返回给调用方的说明文本。 */
    private static final String MESSAGE_PLAYER_NOT_FOUND = "Target player not found.";

    /** 平台未实现标题功能时返回的说明文本。 */
    private static final String MESSAGE_TITLE_UNSUPPORTED = "当前平台未实现标题功能";

    /** 平台未实现 ActionBar 功能的说明 */
    private static final String MESSAGE_ACTIONBAR_UNSUPPORTED = "当前平台未实现 ActionBar 功能";

    /** 平台未实现控制台命令执行的说明 */
    private static final String MESSAGE_COMMAND_UNSUPPORTED = "当前平台未实现控制台命令执行";

    /** 平台未实现世界查询的说明 */
    private static final String MESSAGE_WORLDS_UNSUPPORTED = "当前平台未实现世界查询";

    /** 平台未实现性能采集的说明 */
    private static final String MESSAGE_PERFORMANCE_UNSUPPORTED = "当前平台未实现服务器性能采集";

    /** 平台未实现动态命令同步的说明 */
    private static final String MESSAGE_DYNAMIC_COMMANDS_UNSUPPORTED = "当前平台未实现动态命令注册";

    /** 基类自建组件使用的日志实现，logger 名取 {@link BaseConstant#MODULE_NAME}。 */
    private static final Logger LOGGER = LoggerFactory.getLogger(BaseConstant.MODULE_NAME);

    /** 服务端实例，构造时给出。 */
    public final S server;

    /** 平台翻译服务，首次 {@link #getTranslationService()} 时创建；volatile + 双重检查。 */
    private volatile TranslationService translationService;

    public AbstractPlatformContext(S server) {
        this.server = server;
    }

    // 平台元数据

    /**
     * 返回 ServerTypeConstant 定义的规范平台类型。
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
     * 返回稳定的数据目录，默认按服务端类型使用相对 config/ 或 plugins/ 路径；特殊平台可覆盖并返回绝对路径。
     *
     * @return 数据目录
     */
    public Path getDataDirectory() {
        return ServerTypeConstant.isModType(getServerType())
                ? Paths.get("config", BaseConstant.MODULE_NAME)
                : Paths.get("plugins", BaseConstant.MODULE_NAME);
    }

    // 平台必须实现的原语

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

    // 可选原语：默认表示"平台不支持"，平台按需覆盖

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
     * 可选的控制台命令能力，默认 UNSUPPORTED。成功仅表示已交给命令系统且未抛异常，不保证业务成功或返回输出。平台负责线程调度，不得提前返回成功。命令由 Core 预先规范化。
     *
     * @param command 已规范化的命令文本（无前导 {@code /}）
     * @return 成功 / 不支持 / 失败结果
     */
    public PlatformResult<Void> executeConsoleCommand(String command) {
        return PlatformResult.failure(
                PlatformResultCode.UNSUPPORTED, MESSAGE_COMMAND_UNSUPPORTED);
    }

    /**
     * 可选的世界统计能力，默认 UNSUPPORTED。成功列表及元素非空引用，name 唯一且非空；未知字段为 null。平台负责线程安全的快照采集。
     *
     * @return 成功时 data 为世界统计列表；不支持或失败时返回对应失败结果
     */
    public PlatformResult<List<WorldModel>> getWorlds() {
        return PlatformResult.failure(
                PlatformResultCode.UNSUPPORTED, MESSAGE_WORLDS_UNSUPPORTED);
    }

    /**
     * 可选的服务器级 TPS/MSPT 采集，默认 UNSUPPORTED。无全局指标时不伪造；成功可返回部分或 null 数据。线程调度由平台负责。
     *
     * @return 成功时 data 为性能快照；不支持或失败时返回对应失败结果
     */
    public PlatformResult<ServerPerformance> getServerPerformance() {
        return PlatformResult.failure(
                PlatformResultCode.UNSUPPORTED, MESSAGE_PERFORMANCE_UNSUPPORTED);
    }

    /**
     * 全量同步 /queqiao 下的动态命令，支持增删更新，默认 UNSUPPORTED。平台负责线程调度并等待命令表提交后返回，客户端补全刷新尽力完成；业务由对接端处理。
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

    /**
     * 线程安全地懒创建当前平台的翻译服务，目录为数据目录下 translate。构造不读磁盘，加载由 reload 控制。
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
     * 可选的原生组件结构解析。默认 null；平台可提供翻译键、参数与文本，只有显示文本时仅填 text。
     *
     * @param component 平台组件
     * @return 解析结果；平台未提供结构化解析时返回 null
     */
    public TranslateModel parseTranslateModel(C component) {
        return null;
    }

    // core 提供调用的方法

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
     * 按 UUID 优先、昵称其次查找在线玩家；未提供有效条件或未找到时返回 null。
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
     * 查找在线玩家并返回快照，UUID 优先。未找到返回 PLAYER_NOT_FOUND。平台负责安全取样，Core 不切换线程；不同字段可能来自不同 tick。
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
     * 获取在线玩家昵称和 UUID 的列表副本，顺序由平台决定，不排序、不去重；遍历可能弱一致。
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
