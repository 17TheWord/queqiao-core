# Changelog

本项目遵循 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，
版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

> 说明：本文件记录**面向使用者的行为变更**。内部重构若不影响公开行为则不在此列出。
> `[Unreleased]` 段落中的内容将在发布时改为对应版本号。

---

## [Unreleased]

### 新增

- WebSocket 每次成功建立连接后，向该连接发送 `server_capabilities` 声明，列出已注册 API、别名、平台支持情况及运行状态。
- 能力声明分别提供构建时的 `core_version` 和平台可选提供的 `queqiao_version`；不支持、关闭、暂不可用和未知均可区分，声明不替代实际 API 的权限检查及响应。
- 新增 `PlatformCapabilityProvider` 和 `QueQiaoVersionProvider` 可选平台接口，以及供对接端验证能力声明的 JSON Schema。

### 修复

- 动态命令注册、注销失败后恢复原注册表，并在后台自动同步最新完整快照，不再依赖下一次 API 请求触发恢复。
- 连接断开后，立即使该连接持有的命令定义失效；平台同步失败时退避重试，不恢复已断开的归属。
- 动态命令的重试归属 Runtime 生命周期；停服时取消重试、使旧提交失效并清理平台命令表，保留持久化文件。
- 请求失败后不再同步等待一次额外的回滚提交，保留原平台操作超时边界。
- 重载、断线及停服时清理旧 WebSocket 连接的能力声明任务，避免延迟任务发送到新连接。
- 改善 Runtime 配置重载和 RCON 连接关闭时的资源清理及失败恢复。

### 平台适配

- 新增兼容重载 `syncDynamicCommands(List, BooleanSupplier, Predicate)`，分别检查本次同步是否仍可提交、
  以及所绑定的定义在实际执行时是否仍有效。旧平台仍可覆盖原有方法；完整的迟到提交和执行
  防护需要适配器实现新重载。现有 `register_command` / `unregister_command` 响应码不变。
- `player_command` 仍是原有的命令监听事件，不新增执行成功事件；不能把它作为权限和执行结果的凭证。
- 动态命令采用 Brigadier 参数契约：小写命令路径区分大小写，WORD 和未加引号的 STRING 使用
  ASCII 字母、数字及 `_.+-`，中文和空格使用带引号的 STRING 或末位 GREEDY_STRING。
  静态补全候选表示参数值，STRING 按需加引号；仅提供拆分参数数组的平台无法恢复原始空白或
  多词未闭合引号的替换范围。Core 提供 `DynamicCommandArguments` 供平台复用校验和补全。

## [0.8.1] - 2026-12-28

### 新增

- **动态命令注册协议**：新增 `register_command` / `unregister_command` API，对接端可在运行期
  向 `/queqiao` 下注册 / 注销自定义命令（支持递归子命令与参数补全候选）。
- 动态命令支持三种生命周期：`connection`（连接断开自动注销，默认）、`session`（本次服务器
  启动内有效）与 `persistent`（落盘到 `custom-commands.json`，跨重启保留）。
- `AbstractPlatformContext#syncDynamicCommands(List)` 平台可选原语（默认 UNSUPPORTED），
  供平台把动态命令同步到自身命令表。
- 连接关闭回调：WebSocket 连接断开时自动清理该连接持有的 `connection` 生命周期动态命令。
- 动态命令执行时不做任何业务、不新增事件类型；玩家执行命令仍由现有 `player_command`
  事件广播，对接端自行解析处理。

## [0.8.0] - 2026-12-23

本段包含三批改造：WebSocket 生命周期（WS-A~WS-F）、协议分发、以及**配置系统重写**。
**其中「破坏性变更」一节请务必阅读**——协议状态码、部分响应字段、配置读取方式与配置类的公开 API 都发生了变化。

### ⚠️ 破坏性变更

#### 1. 协议响应状态码变化

状态码此前无法区分"调用方请求错误"与"服务端内部错误"，现已按语义重新划分：

| 场景 | 旧状态码 | 新状态码 |
| --- | --- | --- |
| 请求体不是合法 JSON | `500` | `400` |
| 请求体为字面量 `null` | `500` | `400` |
| 缺少 / 空白 `api` 字段 | `404`（提示"未知 API：null"） | `400` |
| `api` 未注册 | `404` | `404`（不变） |
| Rcon 未启用 / 未连接 | `400` | **`503`** |
| Rcon 命令已下发但执行失败 | `400` | **`500`** |
| Rcon 命令为空 | 未校验 | `400` |
| Title 的 `fade_in` / `stay` / `fade_out` 为负数 | 未校验 | `400` |
| Title 的时长超过 72000 ticks（1 小时） | 未校验 | `400` |
| `send_private_msg` 的 `nickname` 为纯空白 | 视为有效 | `400` |

**升级指引**：若你的客户端按状态码分支处理，请更新判断逻辑。
特别注意 Rcon 相关的 `400` 已拆分为 `503`（服务不可用，可重试）与 `500`（服务端错误）。

#### 2. 错误响应不再回传原始请求体

解析失败时，响应 `data` 中的 `rawJsonMessage` 字段**已移除**。

旧行为会把整个请求体原样塞回响应，既放大响应体积，也可能把敏感内容回显给调用方。
调试时请开启 `debug` 配置，日志中会输出**已脱敏并截断**的请求内容。

**升级指引**：若客户端依赖 `data.rawJsonMessage` 排查问题，请改用服务端 debug 日志。

#### 3. `get_status` 结果新增最长 2 秒缓存

`get_status` 会在连接读线程上同步执行一次 Minecraft Server List Ping（socket 超时 3 秒）。
为避免高频轮询反复占用读线程，现加入 **2 秒 TTL 快照缓存**。

**影响**：2 秒内的重复请求返回同一份快照，`timestamp` 最多滞后 2 秒。
**升级指引**：若需要"绝对实时"的状态，请把轮询间隔设为大于 2 秒，或接受该滞后。

#### 4. 构造器签名变更（源码级）

仅影响**直接构造**这些类的代码；通过 `QueQiaoRuntime.create(...)` 使用的平台实现不受影响。

| 类 | 变化 |
| --- | --- |
| `WsClient` | 新增 `ScheduledExecutorService` / `ReconnectPolicy` / `HandleProtocolMessage` 参数；移除 `gson`、`reconnectMaxTimes`、`reconnectInterval` |
| `WsServer` | 以 `HandleProtocolMessage` 替换 `gson` 参数 |
| `WebsocketManager` | 新增 `HandleProtocolMessage` 参数 |
| `ProtocolRouter` | 构造器改为 `(Logger, Collection<Api<?, ?>>)`；不再自行构造处理器 |

#### 5. 配置系统重写为「Schema 驱动」的单文件模型

配置只有一个文件：**`config.yml`**（**不再生成 `config.example.yml`**）。
配置项的路径、类型、默认值、取值范围与注释集中声明在代码内的 **Schema**（`ConfigKeys`）中，
读取 / 校验 / 生成 / 持久化分别由单一职责组件承担。

| 行为 | 旧 | 新 |
| --- | --- | --- |
| `config.yml` 缺失 / 为空 | 用内置模板生成 | **生成**一份带注释的完整 `config.yml`（保证首次启动可用） |
| `config.yml` 缺失字段 | **重写文件**补默认值（丢注释 / 顺序 / 格式） | 仅在**内存**补默认值，文件不动 |
| `config.yml` 含未知字段 | **删除**未知字段 | **保留** + 告警（列出字段路径） |
| YAML 语法错误 / 根节点不是 Map | 当作空配置 → **用默认值覆盖原文件** | 原文件**绝不被覆盖**，抛错并**终止启动** |
| 字段类型 / 取值范围错误 | 部分静默接受 | 抛错并**终止启动**（指明字段路径与取值范围） |
| 用户注释 | 每次同步即丢失 | **完整保留**（正常启动不写文件） |

**升级提示**：
- 配置目录**不会**再多出 `config.example.yml`（该文件已删除）。想了解当前版本支持哪些配置项、
  取值范围与说明，请查看发布说明，或直接看 `config.yml` 首次生成时的注释。
- 配置存在 **YAML 语法错误**或**字段类型 / 范围错误**时，程序**不再带默认值继续启动，而是直接启动失败**。
  这是有意为之：把错误配置静默换成默认值，会造成"服务看起来正常、实际配置没生效"，
  比启动失败更难排查。失败时原文件**保持不动**，修正后即可正常启动。
- 若你有依赖"程序自动删除未知字段"的用法，请注意该行为已取消（这是修复，不是回归）。

#### 6. 配置 API 变更（源码级）

配置状态现在只有一个来源：`Config`（配置运行时值存储）。
读取方式统一为 `runtime.getConfig().get(ConfigKeys.XXX)`。

| 移除 | 替代 |
| --- | --- |
| `CommonConfig` | `ConfigKeys`（Schema 声明）+ `ConfigLoader`（文档 → 运行时） |
| `ConfigFieldRules` | `ConfigKey` 上的 `validator`，如 `ConfigValidators.range(1, 65535)` |
| `ConfigSynchronizer`（旧版，模板合并 + 写盘） | `config.sync.ConfigChecker` / `ConfigSynchronizer`（**能力已保留，尚未接线**） |
| `WebSocketServerConfig` / `WebSocketClientConfig` / `SubscribeEventConfig` / `RconConfig` | `ConfigKeys.WebSocket.*` / `ConfigKeys.WebSocketClient.*` / `ConfigKeys.SubscribeEvent.*` / `ConfigKeys.Rcon.*` |
| `SyncReport` | `config.sync.ConfigSyncResult` / `ConfigCheckResult` |
| `Config.getWebsocketServer()` 等嵌套 getter | `Config.get(ConfigKeys.WebSocket.HOST)` 等 |
| `Config.isDebug()` 等标量 getter | `Config.get(ConfigKeys.DEBUG)` 等 |
| `Config.loadConfig(isModServer, logger, baseDirectory)` | 由 `QueQiaoRuntime.start()` 按固定顺序完成（先加载配置，再启动依赖配置的服务） |
| `Config.defaults(logger)` | `new Config(registry)`：未加载任何文档时 `get` 即返回 Schema 默认值 |

**升级提示**：`runtime.getConfig()` 的**返回类型名仍是 `Config`**，但语义已完全改变——
它不再是原来的 POJO 门面，而是"配置运行时值存储"。此前依赖 `config.getWebsocketServer().getHost()`
这类调用链的代码需要改写为 `config.get(ConfigKeys.WebSocket.HOST)`。

#### 7. 协议层改为「Api 注册制」，两个 handle 抽象类被移除

协议处理从"每个接口一个 Handler 类 + 平台实现一个胖接口"改为
"**Api 自描述 + 由使用方决定注册哪些**"。

| 移除 | 替代 |
| --- | --- |
| `handle.HandleApiService`（4 个方法的胖接口） | `platform.AbstractPlatformContext` 的 `broadcast` / `sendTitle` / `sendActionBar` / `sendPrivateMessage` |
| `handle.HandleCommandReturnMessageService` | `command.CommandExecutionContext` 的 `reply` / `hasPermission` |
| `protocol.AbstractProtocolHandler` 及全部 7 个 Handler | `api.Api<P, R>`，内置实现见 `api.DefaultApis` |
| `api.ApiRegistry`（此前未接线） | 直接向 `ProtocolRouter` 传入 Api 集合 |

**`QueQiaoRuntime.create` 收敛为 3 个参数**：

```java
QueQiaoRuntime.create(
    Consumer<ConfigRegistry> configurer,             // 可空：启动期 Schema 注册
    AbstractPlatformContext<?, ?, ?> platformContext,
    Consumer<List<Api<?, ?>>> apiConfigurer);        // 可空：null = 启用内置完整批次
```

- `modServer` / `serverType` / `serverVersion` 不再作为参数传入，改由
  `AbstractPlatformContext#isModServer()` / `getServerType()` / `getServerVersion()` 提供。
  后两者只要求 **`start()` 之后**可用，因此平台可以先 `create()`、等服务器就绪再 `start()`。
- `ProtocolRouter` 构造器改为 `(Logger, Collection<Api<?, ?>>)`；
  api 名重复会在**构造期**抛 `IllegalArgumentException`（取代此前的静默覆盖）。
- **未注册的 api 返回 404**——"自愿注册"直接复用既有的 404 分支，无需新逻辑。

**行为变化**：
- `send_private_msg` 的响应改由 core 构造：找不到玩家返回 `Target player not found.`；
  成功时 `target_player` 只填 `nickname` 与 `uuid`（不再由平台回填其它字段）。
- 平台未实现标题 / ActionBar 时，`send_title` / `send_actionbar` 返回 **503**（此前落到 500）。
- 命令来源能力**不在** `AbstractPlatformContext` 上：回执与权限判定已归属
  `command.CommandExecutionContext<NCS>`（见第 8 条）；平台上下文只负责平台公共能力，
  且类型参数已由 `<S, C, P, CS>` 收敛为 `<S, C, P>`。

#### 8. 命令子系统重构：`CommandSource` → `CommandExecutionContext<NCS>`

命令层从"轻量 `CommandSource`（只有 `reply` / `hasPermission`）+ 与 Runtime 生命周期
纠缠的回执通道"重构为"**携带平台原生命令来源的执行上下文 + 与 Runtime 完全解耦的命令子系统**"。

| 移除 | 替代 |
| --- | --- |
| `platform.CommandSource`（非泛型接口） | `command.CommandExecutionContext<NCS>`（abstract class） |
| `CommandSource.NONE` | 无——没有真实命令来源的调用不再创建上下文，直接调用业务方法 |
| `command.SubCommand` | `command.CommandNode<NCS>` |
| `command.CommandExecutorHelper` | `command.CommandRouter<NCS>` |
| 包 `command.subCommand`（含 `.client` / `.server`） | 包 `command.builtin` |

新的命令上下文（`NCS` = **Native Command Source**，平台原生命令来源）：

```java
public abstract class CommandExecutionContext<NCS> {

    public final NCS nativeSource;              // 一次 invocation 内不变，不得为 null

    public abstract void reply(String message);
    public abstract boolean hasPermission(String permission);
}
```

- **端到端泛型**：`CommandNode<NCS>` / `RootCommand<NCS>` / `CommandRouter<NCS>` / `builtin/*<NCS>`；
  `NCS` **只**存在于 `command` 包内——Runtime / WebsocketManager / `AbstractPlatformContext`
  都不再引用命令上下文。
- **平台适配层**继承 `CommandExecutionContext<平台原生命令来源>` 并实现两个抽象方法；
  第三方命令因此可以在**编译期**拿到强类型 `nativeSource`，无需强转。

**Runtime / WebSocket 与命令上下文解耦**（本次最重要的边界修正）：

| 旧签名 | 新签名 |
| --- | --- |
| `QueQiaoRuntime.reload(CommandSource)` | `QueQiaoRuntime.reload()` → `ReloadResult` |
| `WebsocketManager.start(CommandSource)` | `WebsocketManager.start()` → `List<String>` |
| `WebsocketManager.stop(int, String, CommandSource)` | `WebsocketManager.stop(int, String)` → `List<String>` |
| `WebsocketManager.restart(Config, CommandSource)` | `WebsocketManager.restart(Config)` → `List<String>` |

- Runtime 与 WebsocketManager **不再回执**：进度消息作为结果返回，由 `ReloadCommand` 统一发送
  （消息内容与顺序不变）。
- `WebsocketManager` 构造器不再接收 `AbstractPlatformContext`（此前它只用于回执）。
- 所有 `if (source != null)` 判断随之消失。

**命令树注册生命周期**：`CommandNode.addChild` 增加 5 条 fail-fast 不变量
（null / 空白名 / 同层重名 / 已有 parent / 成环），并新增 `freeze()`；
`CommandRouter` 首次 `execute` / `tabComplete` 时自动冻结，之后结构不可再修改。

**升级提示**：平台侧需为每个平台实现一个 `XxxCommandExecutionContext`，
并把 `extends AbstractPlatformContext<...>` 的第四个类型参数去掉。

#### 9. `get_status` Java 返回类型改为实体模型（源码级）

`GetStatusApi` 与 `ServerStatusCollector#collectStatusSnapshot()` 的返回类型由 `Map<String, Object>`
改为 `ServerStatusResponse`，协议 JSON 字段与嵌套结构保持不变。

| 旧用法 | 新用法 |
| --- | --- |
| `Map<String, Object> snapshot = collector.collectStatusSnapshot();` | `ServerStatusResponse snapshot = collector.collectStatusSnapshot();` |
| `snapshot.get("timestamp")` | `snapshot.getTimestamp()` |
| `snapshot.get("server_list_ping")` | `snapshot.getServerListPing()` |
| `snapshot.get("cpu_information")` | `snapshot.getCpuInformation()` |
| `snapshot.get("memory_information")` | `snapshot.getMemoryInformation()` |

已编译调用方因 JVM 方法描述符包含返回类型，需要重新编译；同一方法签名无法按返回类型重载，
因此不保留 Map 兼容方法。

### 新增

- **`get_player` 协议**：按 `nickname` 或 `uuid` 查询**在线**玩家的完整 `PlayerModel` 快照。
  - 校验规则与 `send_private_msg` 一致：两者至少提供一个，`nickname` 做 `trim()` 后判空；
    同时提供时以 UUID 为准，昵称不参与匹配。
  - 参数缺失 → `400`；玩家不在线 → **`404`**。基类默认把 `PLAYER_NOT_FOUND` 归为 `500`，
    本 Api 覆盖该映射，客户端据此可区分"查不到这个人"与"服务端出错"。
  - **只查在线玩家**：数据源是 `getPlayers()`，离线玩家一律 404，不能用来判断"是否注册过"。
  - 返回的是完整 `PlayerModel`（含 `address` / `is_op`），与事件推送的玩家快照同一套字段——
    事件推送本来就在给同一批客户端下发这些字段，单查不新增暴露面。
    列表协议（`get_player_list`）因此改用精简模型，**不要**复用到本接口的返回类型。
  - 快照是弱一致的：`getPlayerModel` 读取实体当前状态，而本 Api 运行在 WebSocket 读线程上，
    数值可能取自不同 tick。
  - 配套新增 `AbstractPlatformContext#findPlayerModel(String, String)`（查找 + 取快照，返回
    `PlatformResult`，避免 Api 层对通配玩家类型做两步调用）与 `ProtocolException.notFound(String)`。
- **`get_player_list` 协议**：返回全部**在线**玩家的摘要数组，无负载（与 `get_status` 一样忽略 `data`）。
  - 元素为新增的 `PlayerSummaryModel`，**只有 `nickname` 与 `uuid`**：
    不含 `address`（玩家 IP）、`is_op`、坐标与血量。列表会把数据量乘以在线人数，
    一次下发全部玩家的这些字段比单查与事件推送的风险高一个量级。
  - 需要某个玩家的完整信息时，客户端应对其再调用 `get_player`（返回与事件推送一致的完整 `PlayerModel`）。
  - **不要**用"复用 `PlayerModel` 并把敏感字段置 null"来实现精简列表：`GsonUtils` 开启了
    `serializeNulls()`，置 null 仍会输出 `"address": null`，必须使用独立类型。
  - 无分页：在线人数受槽位上限约束，元素本身很小。将来若需要分页，应作为新协议引入。
  - 配套新增 `AbstractPlatformContext#getPlayerSummaries()`（只读昵称与 UUID，
    不触发 `getPlayerModel` 的实体状态读取）。
  - `DefaultApis` 默认批次由 7 个增至 9 个（6 个 `PlatformApi` + 3 个普通 `Api`）。
- **`WebsocketManager#suspend()`**：临时停止所有 endpoint 但**保留**共享重连调度器，
  供 reload 在切换 RCON 期间暂停接入；幂等，且不设置永久销毁标记（那仍只属于 `stop()`）。
  停止是**有界**的：最多等待 selector 线程 1 秒，超时则中断该线程，绝不会无限等待；
  若仍未确认退出，会以进度消息与 WARN 日志明确告知，而不是假装已经停干净。
  此时**保留旧 Server 引用且不启动新 Server**（端口可能仍被占用），
  下一次 `restart()` / `stop()` 会再次尝试停止它，避免实例与端口永久失联。
- **`HandleProtocolMessage#closeDispatch()` / `openDispatch()`**：协议分发门控。
  暂停时先关门控再停连接，门控关闭后到达的报文不再进入协议 Handler（也不回执）；
  检查与"进入"在同一临界区内完成，但处理在锁外，因此关闭不会等待在途请求。
- **`WsServer#stopBounded(int, String)` / `WsServer#isTerminated()`**：
  把"有界停止 + 中断兜底"封装在服务端自身，并能如实回答"selector 线程是否已退出"
  （监听通道的释放与它绑定），不会在启动窗口或超时场景里误报"已终止"。
  背景：Java-WebSocket 1.5.3 的 `stop(timeout)` 内部是 `selectorthread.join(timeout)`
  （传 0 等于无限等待），而且它**不关闭** `ServerSocketChannel`——通道是在 selector
  线程退出时的 `doServerShutdown()` 里关闭的，线程卡住时端口会一直可连。
- **`rcon.host` 配置项**：指定 RCON 服务地址，默认 `127.0.0.1`。
  - 支持主机名、IPv4、IPv6 字面地址与域名，不做格式限制；空白值在校验阶段即被拒绝。
  - 默认值刻意使用 IPv4 回环地址而不是 `localhost`——部分操作系统会把 `localhost`
    优先解析为 `::1`，而 Minecraft 的 RCON 通常只监听 IPv4 回环地址，导致连接被拒绝。
  - 旧配置文件没有该字段时**自动使用默认值**，无需删除或手工迁移配置。
  - `RconClient` 新增 `(Logger, String host, int port, String password)` 构造器；
    原三参数构造器保留，等价于传入 `127.0.0.1`（源码与二进制兼容）。
- **Schema 驱动的配置系统**（单文件 `config.yml`）：
  - `ConfigKeys` —— 全部配置项的**唯一声明处**（路径 / 类型 / 默认值 / 取值范围 / 注释）；
  - `ConfigKey` / `ConfigRegistry` / `ConfigTree` / `ConfigNode` / `ConfigSectionNode` —— Schema 模型与节点树；
  - `Config` —— 配置运行时值存储（`get` / `set` / `reset` / `contains` / `isDefault` / `load` / `snapshot`）；
  - `ConfigCodec`（`Boolean` / `Integer` / `String` / `List`）、`ConfigValidator` / `ConfigValidators`、
    `ConfigValueSource`（`DEFAULT` / `USER`）、`ConfigSnapshot`、`ConfigValidationException`。
- `ConfigFileState`（`MISSING` / `EMPTY` / `VALID` / `INVALID` 四态）、`ConfigFileReader`（文件 + YAML 解析）、
  `ConfigDocument`（路径解析 + 未知字段保留）、`ConfigLoader`（文档 → 运行时，**原子提交**）、
  `ConfigWriteSnapshot` / `ConfigWriter`（Runtime → YAML）、`ConfigStore`（**原子写** + 5 份备份轮换）。
- `config.sync` 包：`ConfigChecker` / `ConfigSynchronizer` / `ConfigSyncPlan` / `ConfigSyncResult` /
  `ConfigSchemaIndex` / `ConfigPaths` / `ConfigIssue`——配置查漏补缺（**只算计划、不写盘**）。
  作为**保留能力**提供（与运行时解耦、可独立测试），当前启动路径不调用。
- `addons` 扩展命名空间：供 Addon 存放自己的配置。Core 只校验 `addons` 本身是 Mapping，
  内部结构不校验、不删除、不告警；`addons` 下的未知字段与核心未知字段**分开记录**。
- **`Tool.format(String template, Object... args)`**：支持 `{}` 占位符的格式化工具。
  项目内的共享消息常量（`WebsocketConstantMessage`、`CommandConstant`）统一使用 `{}`（与 SLF4J 一致），
  但同一常量往往还要用于非日志场景（关闭原因、命令输出），而 `String.format` 需要 `%s`——
  把 `{}` 常量交给它会导致**占位符原样输出且参数被静默忽略**（见「修复」第一条）。
  约定：**本项目自己的消息一律用 `Tool.format`**；
  **来自 Minecraft 语言文件的翻译模板必须继续用 `String.format`**（它使用 `%1$s` 位置参数，`Tool.format` 不支持）。
- `protocol.RconCommandExecutor`：RCON 命令执行器函数式接口。协议层通过它请求执行 RCON，
  不再直接依赖 `GlobalContext` 或 Rcon 实现细节。
- `ProtocolConstants.Status.SUCCESS`（`200`）。
- `BaseEvent.fillServerContext(serverName, serverVersion, serverType)`：发布前填充服务器上下文。
- `WebsocketConstantMessage.SHUTDOWN`：整体关闭时使用的关闭原因（纯文本）。
- `ReconnectPolicy`：重连退避策略纯组件，无网络与线程依赖，可独立测试。
- **命令子系统**：`command.CommandExecutionContext<NCS>`（一次命令调用的执行上下文）、
  `command.CommandNode<NCS>`（命令树节点，业务扩展点 `onExecute`）、
  `command.CommandRouter<NCS>`（路径路由 + tab 补全）、`command.RootCommand<NCS>`、
  `command.builtin.*`（内置命令）。命令树支持 `freeze()` 以明确"注册阶段 → 分发阶段"。
- `runtime.ReloadResult`：重载进度消息的载体——Runtime 只返回结果，不回执。
- `platform.PlatformResult<T>` / `platform.PlatformResultCode`：平台操作的统一结果表达
  （`SUCCESS` / `PLAYER_NOT_FOUND` / `INVALID_ARGUMENT` / `UNSUPPORTED` / `FAILED`），
  把"平台侧发生了什么"与"协议状态码"彻底分开。
- `ReconnectReason`：重连原因枚举（`REMOTE_CLOSE` / `MANUAL`）。
- `WebSocketUrlNormalizer`：WebSocket URL 归一化（trim / 去空 / 去重 / `ws://` `wss://` scheme 校验）与日志脱敏。
- `LogSanitizer`：日志脱敏工具，按字段名递归遮蔽 `access_token` / `authorization` / `token` / `password` / `passwd` / `secret` / `api_key` / `apikey`，并按 1 KB 截断。
- `ProtocolConstants.Status.SERVICE_UNAVAILABLE`（`503`）。
- `ProtocolException.internalError(String, Object)` / `ProtocolException.serviceUnavailable(String, Object)`。
- `RconException.Kind`（`DISABLED` / `DISCONNECTED` / `COMMAND_FAILED`），用于区分 Rcon 失败性质。
- `Tool.isDebugEnabled()` 由 private 改为 public，便于调用方在构造昂贵的日志参数前先行判断。
- `WsClient#isReconnectInProgress()` / `getReconnectAttempts()` / `isStopped()`：重连状态诊断接口。
- **最小 Extension SPI**（`0.7.0-beta.3` 起）：`extension.QueQiaoExtension` +
  `extension.QueQiaoExtensionContext`。外部附属模块（Addon）可以挂载到**已经存在的**
  QueQiao Runtime，通过 `QueQiaoExtensionContext.registerApi(Api)` 注册新的协议 API。
  - Extension 由**平台宿主**负责发现并创建，再交给
    `QueQiaoRuntime.create(configurer, platformContext, apiConfigurer, extensions)`；
    Core 不含任何平台发现机制（不感知 Bukkit / Fabric / Forge / NeoForge / Velocity 的加载器）。
  - Extension API 与内置 API 进入**同一份** API 集合，因此复用现有的 `ProtocolRouter`、
    `Response`、`echo` 与 WebSocket 传输——**不存在第二套路由或第二套 WebSocket**。
  - 注册只发生在启动装配阶段；装配结束后 `QueQiaoExtensionContext` 会被 seal，
    再调用 `registerApi` 抛 `IllegalStateException`。当前**不支持**运行期动态注册或卸载。
  - 扩展不持有 Runtime，也拿不到 `WebsocketManager` / `ProtocolRouter` / 平台上下文；
    它只能"贡献能力"，不能读取或改写其它 API。
  - 扩展注册失败或 `extensions` 含 null 元素时，Runtime 构造**整体失败**，不会留下部分可用的 Runtime。
  - 原 `QueQiaoRuntime.create(configurer, platformContext, apiConfigurer)` 保持可用，
    等价于传入空扩展集合。
- **命令节点展示与参数元数据**：`CommandNode` 新增可覆盖的 `isListed()` / `isSilent()` /
  `requiresPermission()` / `getArguments()`。默认行为保持不变（列出、带分隔线、需要权限、无参数）。
  - 新增 `ArgumentSpec` 与 `ArgumentType`（`WORD` / `STRING` / `GREEDY_STRING`），描述参数名、类型、
    必填与静态补全候选；参数声明经 `CommandNode` 构造器注入并校验（必填不得位于可选之后、
    贪婪参数必须最后、不得含 `null`），`getUsage()` 默认按声明拼出 `<token>` / `[reason]` 等用法片段。
  - `HelpCommand` 输出的命令树跳过未列出节点及其子树，并按当前调用者的权限过滤（非根起始节点同样过滤）；
    `CommandRouter#tabComplete` 过滤未列出节点、放行 `requiresPermission() == false` 的公开节点，
    且在路径经过未列出或无权限的中间节点时直接返回空结果。
  - `CommandNode#execute` 对公开节点跳过权限校验；对静默节点抑制所有自动回执
    （权限不足、分隔线、异常通用提示），异常仍写日志并返回失败信号。
- **点击回调能力**：新增隐藏命令 `/queqiao callback <token>` 与 `PlayerCallbackEvent`
  （`notice` / `player_callback`，字段 `token` + `player`）。
  - 命令隐藏、静默、公开，只接受一个 1~256 字符的非空白可见 ASCII token；
    参数个数或 token 格式不合法、来源不是玩家时静默忽略且不发布事件。
  - 事件发布通过 `RootCommand` / `CommandRouter` 的新重载注入；
    `QueQiaoRuntime#createCommandRouter()` 与 `QueQiaoRuntime.createDeferredCommandTree(...)`
    自动接到 `Runtime#sendEvent`（由 Runtime/WebSocketManager 的生命周期门控决定是否分发，
    未启动或已停止时丢弃）。旧 4 参构造器仍可用，但使用空发布器。
  - `CommandExecutionContext#getPlayerModel()` 新增默认返回 `null` 的玩家快照入口；
    平台适配层需在真实玩家来源时覆盖它，否则 callback 命令不会发布事件。
  - QueQiao 只透传 token 与玩家快照，不校验 token 业务语义；绑定、TTL、一次性消费由对接端负责。
- **`send_command` 控制台命令接口**：由占位实现（固定 503）改为真正可用，受新增配置项
  `command.enable` 控制，**默认关闭**；关闭时返回 503。
  - 与 `send_rcon_command` 一致，不额外检查监听地址或 `access_token`：监听与令牌配置由使用者自行负责
    （默认仅监听回环地址；非回环且无 token 时 WebSocket Server 启动阶段会告警）。
  - 启用后先校验命令非空（400），再去除首尾空白与前导 `/`，交给
    `AbstractPlatformContext#executeConsoleCommand(String)`（默认 UNSUPPORTED → 503）。
  - 成功只表示“已提交执行且未抛出异常”，不返回命令输出，也不保证命令业务成功；
    需要输出/结果时继续使用 `send_rcon_command`。
  - 新增可选平台原语 `executeConsoleCommand`，要求平台在自身线程约束下执行并在真正提交后
    才能返回成功；详细线程/完成语义见方法 Javadoc。
  - `DefaultApis` 新增带 `Config` / `Supplier<Config>` 的 `all(...)` 重载
    （`send_command` 每次请求实时读取当前配置）；旧四参重载保持兼容，但 `send_command` 视为未启用。
    `QueQiaoRuntime` 使用 `Supplier` 重载，确保 `setConfig` 替换配置实例后仍读取最新配置。
  - 日志只在 INFO 记录命令长度，完整命令内容仅在 debug 级别输出。
  - 配置项总数由 25 增至 26（新增 `command.enable` 与 `command` 区块）。
- **世界查询与玩家世界字段**：`PlayerModel` 增加可空 `world` 字段（与 `WorldModel.name` 对应，
  可用于定位玩家所在世界，配合外部传送/多世界命令）。
  - 新增 `WorldModel`：`name`（平台唯一世界标识，必填）、`dimension`（原版维度 key，可空）、
    `time`、`day_time`、`raining`、`thundering`、`difficulty`、`player_count`（均可空）。
  - 新增 `get_world_list`（无负载，返回世界数组，空列表正常）与 `get_world`（按 `name` 原始
    字符串精确查询，空/Unicode 空白名称 400、不存在 404），均依赖平台上下文。
  - 迁移提示：若既有 `apiConfigurer` 或扩展已注册同名 `get_world` / `get_world_list`，
    `ProtocolRouter` 会因重名在构造期失败；升级时需重命名或移除自定义实现。
  - 新增可选平台原语 `AbstractPlatformContext#getWorlds()`，默认 UNSUPPORTED → 503；
    支持多世界的平台覆盖即可，无世界概念的代理端保持默认实现。
  - `DefaultApis` 默认批次由 9 个增至 11 个（9 个 `PlatformApi` + 2 个普通 `Api`）。
- **`get_status` 响应类型化**：返回数据由 `Map<String, Object>` 改为实体模型，
  协议 JSON 字段名与嵌套结构保持不变。
  - 新增 `ServerStatusResponse`（`timestamp` / `server_type` / `server_version` /
    `server_list_ping` / `cpu_information` / `memory_information`）。
  - 新增 `CpuInformation` 与 `MemoryInformation`（含 `PhysicalMemory` / `JvmMemory`，
    物理内存不输出 `max` 字段，保持原有 JSON 形状）。
  - `ServerListPingResult` 改为带固定字段访问器的模型，并通过自定义 Gson 序列化器
    把 `available / host / port / reason / error` 与动态 ping 响应字段扁平合并，形状不变。
  - `ServerStatusCollector#collectStatusSnapshot()` 与 `GetStatusApi` 的返回类型同步改为
    `ServerStatusResponse`。
- **TPS / MSPT 性能字段**：`get_status` 响应新增可空 `tps` 与 `mspt` 字段。
  - `tps` 为对象 `{ "1m", "5m", "15m" }`（对应 `TpsInformation`，窗口不可用时字段可为 `null`）；
    `mspt` 为平均每 tick 毫秒数（可空）。
  - 新增 `ServerPerformance` 与 `TpsInformation` 模型，以及可选平台原语
    `AbstractPlatformContext#getServerPerformance()`（默认 UNSUPPORTED，不要求平台实现）。
  - `ServerStatusCollector` 新增带性能提供者的构造重载；`QueQiaoRuntime` 自动接入平台原语，
    平台不支持或返回 null 时响应中 `tps` / `mspt` 为 `null`（`serializeNulls` 开启时输出 null）。
  - TPS/MSPT 为服务器级指标；Folia 多 region、代理端等没有单一全局值的平台保持不支持即可。

### 变更

- **`SendCommandApi` 构造函数变化**：占位实现时期的单参构造 `SendCommandApi(Logger)` 已移除，
  改为 `(Logger, AbstractPlatformContext, Config)` 与 `(Logger, AbstractPlatformContext, Supplier<Config>)`。
- **RCON 的"启用状态"与"客户端"改为原子切换**：`sendRconCommand()` 只读取一次不可变状态快照，
  因此不会出现"新配置 + 旧客户端"的混合状态；切换窗口内命令一律返回 503（`DISCONNECTED`）。
- **`HandleProtocolMessage#handleWebsocketJson` / `#handleHttpJson` 可能返回 `null`**：
  分发门控关闭期间返回 `null`（表示"不回执"）。直接调用这两个入口的代码需要判空，
  不要把它当成合法 JSON 继续解析。
- **`RconClient` 的关闭语义改为"快速中止"**：`stop()` 不再等待在途命令结束，且停止后的实例
  视为已废弃——不再接受 `connect()` 与 `sendCommand()`，需要重新连接时由 `QueQiaoRuntime`
  创建新实例。这样既消除了死锁，也避免"同一实例在停止与重连之间来回切换"引入新的竞态。
  `stop()` 现在**可重试**：底层 `abort()` 失败时保留连接引用，重复调用会再次尝试清理，
  只有确认释放后才清除引用；`isConnected()` 反映"是否仍持有连接引用"，
  因此中止失败后仍可能返回 `true`，但命令已经一律失败。
- **正常启动不再写 `config.yml`**：只有文件**缺失或为空**时才会生成一份带注释的完整配置；
  文件正常时**只读不写**——缺失字段在**内存**中取 Schema 默认值，用户文件一个字都不动。
  真正需要覆盖用户文件的场景（未来的配置迁移、显式"同步配置"命令）由
  `ConfigChecker` + `ConfigSynchronizer` + `ConfigWriter` 承担，且必须走"备份 + 原子写"。
- **未知配置字段一律保留**：不再因为"Schema 里没有"就删除。用户可能在参考其它版本文档、
  使用第三方扩展、或提前写好未来配置；自动删除会让用户以为"程序吃掉了自己的配置"。
  未知字段会记录 WARN 并列出**具体字段路径**，但不参与运行时配置；
  `addons` 下的未知字段按"扩展配置"处理（INFO 级），与核心未知字段区分。
- **`addons` 扩展命名空间**：Core 只校验 `addons` 本身是 Mapping；其内部结构完全交给 Addon，
  既不校验也不告警。`addons` 本身不是 Mapping 时会被显式识别为结构不合法并报错。
- **字段类型 / 范围错误改为"明确报错"**：取值范围集中声明在 Schema 上
  （`websocket_server.port` / `rcon.port` 1~65535；`reconnect_interval` 1~3600；
  `reconnect_max_times` 0~1000）。错误信息包含**字段完整路径**与**允许范围**，
  不再只给"共 N 项"这类无法定位的汇总。
- **用户配置错误与程序缺陷严格区分**：只有显式识别的配置错误（`ConfigValidationException`）
  才会按"配置问题"处理；其它 `RuntimeException` 一律**原样上抛**（带堆栈），
  绝不静默转换成默认配置——否则真实缺陷会被伪装成"配置问题"而永远查不出来。
- **传输层不再依赖全局状态**：`WebsocketManager` 通过构造器接收
  `HandleProtocolMessage`、`Config` 与 `RuntimeUtils`；reload 时通过
  `restart(Config)` 替换配置快照，不再读取全局配置。
- **协议层改为 API 集合注入**：`ProtocolRouter` 构造器接收
  `Collection<Api<?, ?>>`，`HandleProtocolMessage` 负责持有并调用路由器。
  内置 API 由 `DefaultApis` 组装，RCON 能力通过 `RconCommandExecutor`
  注入 `SendRconCommandApi`。
- **事件的服务器上下文改为"发布时填充"**：`BaseEvent` 的 `server_name` / `server_version` / `server_type`
  不再在字段初始化器中读取全局状态，而由 `QueQiaoRuntime.sendEvent(...)` 在序列化前调用
  `fillServerContext(...)` 填充。
  **升级提示**：若代码自行构造事件后**不经发布路径**直接序列化，
  这三个字段将由"构造时的全局值"变为 `null`。
- **构造器签名变更**：
  `ProtocolRouter(Logger, Collection<Api<?, ?>>)`；
  `HandleProtocolMessage(Logger, Gson, Collection<Api<?, ?>>, RuntimeUtils)`；
  `WebsocketManager(Logger, Gson, HandleProtocolMessage, Config, RuntimeUtils)`。
  仅影响**直接构造**这些类的代码；通过 `QueQiaoRuntime.create(...)` 使用的平台实现不受影响。
- `MinecraftPingClient` 改用 `GsonUtils.getGson()`，不再经 `GlobalContext`。
- **`Authorization` 仍支持通过 URL query 传递，并已在 javadoc 中说明其安全代价**：
  浏览器的 WebSocket API **无法设置自定义请求头**（`new WebSocket(url)` 不接受 headers 选项），
  去掉 query 支持会让浏览器客户端完全无法接入，因此保留。
  但 URL 会进入反向代理日志、监控 / APM、浏览器历史与抓包工具，
  **能设置请求头的客户端应优先使用请求头**；仅浏览器等无法设置请求头的场景使用 query。
  失败日志（debug 级）会指出凭据来源，便于运维发现 token 被放进 URL 的情况。
- **握手字段的解码策略改为按字段显式决定**（不再共用一套解析）：
  `x-self-name` 两个来源都解码一次（客户端约定对该字段编码）；
  `x-client-origin` 与 `Authorization` 的请求头值按原样、query 值解码一次
  （请求头由客户端原样发送，若也解码会破坏 token 中合法的 `%` / `+`；
  query 值在 URL 中必然被编码，例如空格会变成 `+`）。
- **未配置 `access_token` 却绑定非回环地址时输出告警**：
  该组合意味着任何能访问该端口的人都可发送消息并执行 Rcon 命令。
  仅告警不拒绝——"置于反向代理 / 私有网络之后由外层鉴权"是合法部署。
  `config.yml` 相应位置也补充了说明。
- **凭据校验使用常量时间比较**（`MessageDigest.isEqual`）替代 `String.equals`。
- **未携带凭据与凭据错误现在有不同的日志与关闭原因**：
  此前两者共用一条日志（`Authorization Header is wrong`），排查时无法区分；
  现在未携带凭据的关闭原因为 `Authorization is required`。
- **`client reconnect` 的结束提示改为"已安排重连，实际结果请查看日志"**：
  该命令只是把重连任务**投递到调度器**，并不保证连接成功，此前提示"已重新连接"会误导执行者。
  同时起始提示由陈述句"存在未处于打开状态的 Websocket Client..."改为动作描述"正在重连未打开的 Websocket Client..."。
- **`server info` 对无法获取远端地址的连接输出"来自未知地址的连接"**，不再抛 NPE；
  远端地址改用 `getHostString()` / `getPort()` 获取（与 `WsServer` 保持一致）。
- **`server info` 的连接集合、`client list` 的配置 URL 列表均只读取一次**：
  此前 `getConnections()` 被调用三次、`getConfig().getWebsocketClient().getUrlList()` 在循环条件里每轮调用两次，
  期间集合/列表可能变化，会出现"显示 N 个却列出 M 条"的自相矛盾输出。
- **`WsServer` 的连接丢失检测周期显式设为 60 秒**，不再依赖 Java-WebSocket 的默认值
  （该检测会 ping 客户端，超时未收到 pong 时关闭连接）。
- **`WsServer` 构造器把 `serverName` / `accessToken` 的 `null` 归一化为空串**。
  `accessToken` 为空表示不鉴权——即传 `null` 与传 `""` 现在等价，不会再因 NPE 进入异常路径。
- **明确协议只支持文本帧**：二进制帧由 Java-WebSocket 的空实现静默忽略，本项目有意不覆写
  （覆写只能多打一条日志、不改变行为，反而会在客户端持续发送二进制帧时刷屏）。
  若排查"客户端称已发送但服务端无响应"，这是需要确认的方向之一。
- **生命周期由状态机约束**：`QueQiaoRuntime` 以 `NEW → STARTING → RUNNING → STOPPING → STOPPED`
  （失败为 `FAILED`）表达生命周期；重复 `start()` 会**明确失败**，而不是静默覆盖运行时引用——
  后者会让旧实例持有的 WebSocket 连接、共享重连调度器、Rcon 连接与线程变成无法关闭的孤儿对象。
- **未启动 / 已关闭状态下调用是安全的**：`shutdown()` 与 `sendEvent(...)` 在该状态下为**安全空操作**
  （`sendEvent` 只记一条 debug 日志后返回）；`getLogger()` 恒返回非 null 的日志实现。
  依赖"未初始化时调用会抛 NPE"来探测状态的代码需调整。
  **`getConfig()` 在 `start()` 之前也不为 null**：Runtime 构造时即创建唯一的配置状态，
  初始包含 Schema 默认值；`start()` 时的配置加载会**更新**这份状态，而不是替换成新的。
- **重连机制统一**：自动重连与手动重连共用同一套 pipeline（`requestReconnect`），
  引入代际号（generation）与 `reconnectInProgress` 非阻塞互斥，保证同一 Client 任意时刻
  最多一个待执行、最多一个正在执行的重连。
- **共享重连调度器**：由 `WebsocketManager` 持有单个调度器（corePoolSize = 2、daemon、命名线程），
  取代"每个 Client 一条调度线程"。调度器仅在 Manager 永久销毁时关闭。
- **连接成功时清理**：`onOpen` 会取消待执行的重连任务、推进代际号并重置连续失败计数，
  避免"迟到的重连任务"把刚建立的健康连接拆掉。
- **重连判据**：不再依赖 Java-WebSocket 的 `remote` 参数（连接失败时它也是 `false`），
  改用 `stopped` 表达"是否仍需要维持连接"。
- **`connectionLostTimeout` 显式设置**为 60 秒，不再依赖库默认值。
- **协议层不再依赖全局状态**：`ProtocolRouter` 与各 handler 的日志实现改为构造器注入，
  协议分发可脱离全局状态独立测试。
- **`sendEvent` 分发**：先取接收方快照再序列化；无任何接收方时跳过序列化。
  （序列化与分发仍在调用线程同步完成——实测单次约 1~2.3 µs，未引入异步队列。）
- **日志级别调整**：`get_status` 请求日志由 `INFO` 降为 `DEBUG`（该接口可能被高频轮询）。
- **Rcon 命令日志脱敏**：`INFO` 级别只记录命令长度，完整命令内容仅在 `debug` 级别输出。
- **Rcon 日志来源修正**：错误日志按实际来源输出 `http` / `websocket`，不再固定写 `webSocket`。
- **URL 归一化**：配置中的 URL 会 trim、去空、去重，并校验 scheme；
  非 `ws://` / `wss://` 的地址在加载阶段即被拒绝并告警（不再拖到连接阶段才报错）。
- **`EmptyPayload` 的 `data` 字段保持容忍**：对无负载的 api（如 `get_status`），
  `data` 会被忽略而不校验——客户端习惯性发送 `"data": {}` 或 `"data": null`，拒绝只会造成无谓的兼容性破坏。
- **`nickname` 判空改为 `trim()` 后判断**，纯空白字符串视为未提供；
  `nickname` 与 `uuid` 同时提供时的优先级仍由平台实现决定。

### 修复

- **Reload 期间 RCON 切换与 WebSocket 请求交错**：`reload()` 现在按
  "暂停 WebSocket 接入 → 加载配置 → **切换 RCON** → 更新其它组件 → 按新配置恢复"执行，
  切换过程中不会再有新请求进入 Runtime（暂停时先关闭分发门控，关闭握手期间到达的报文
  也不会进入协议 Handler）；旧 RCON 的关闭也不需要等待在途命令。
  RCON 切换紧跟配置加载，保证 WebSocket 恢复时使用的客户端已与当前配置一致。
  **切换窗口内 `send_rcon_command` 返回 503**：旧客户端会先被摘除并停止，
  命令不会打到旧主机；新连接失败时保持不可用，不会回退到旧客户端。
  Endpoint 的恢复位于 `finally`：配置非法、RCON 连不上或其它步骤失败都不会让
  WebSocket 永久停服，恢复本身的异常会与原始异常一并保留（作为 suppressed）。
- **WebSocket Server 停止可能无限等待**：停止路径改用有界等待 + 中断兜底，
  不再使用 `stop(0, ...)`。selector 线程若卡在缓冲区等待（解码线程被同步回调占满时会发生）
  或其它阻塞点，最多等待 1 秒后会被中断，从而走到 `doServerShutdown()` 关闭监听通道；
  仍未退出时会明确记录"未能确认停止"，不假装已经停干净。
  服务端级异常回调（`onError(null, ...)`）**不再提前清空实例引用**：该回调不代表 selector
  线程已退出、也不代表端口已释放，提前清引用会让后续 restart 在端口仍被占用时重复 bind，
  既没有服务又丢失了对旧实例的跟踪。引用只在确认终止后清理。
  **升级提示（Reload 行为）**：
  - Reload 期间 WebSocket 会**暂停接入**（Client 与 Server 都停止），完成后按新配置恢复；
    已建立的连接会被正常关闭，由客户端按既有重连策略重连。
  - RCON 连接的建立是**同步网络操作**，耗时取决于目标地址解析、TCP 连接与认证，
    因此 Reload 的总耗时可能明显长于"只读一遍配置"，没有固定的时间上限承诺。
  - 旧 RCON 连接上的**在途请求可能因连接被中止而失败**（`COMMAND_FAILED` / HTTP 500）。
  - 这些失败的命令**不会自动重放**——RCON 命令可能有副作用，客户端无法判断服务器是否已执行。
- **启动时 WebSocket 先于 RCON 就绪**：`doStart()` 改为先初始化 RCON 再开放 WebSocket，
  消除"WebSocket 已经在接收请求、而 RCON 还没连上"的启动窗口。
  RCON 连接失败仍然不会阻断启动，相关请求得到明确的不可用响应。
- **Reload / 关闭时在途 RCON 请求会阻塞连接销毁，导致服务器主线程死锁**（严重）：
  `RconClient` 此前用同一个对象监视器串行化 `connect` / `sendCommand` / `stop`，
  于是当命令线程正阻塞在"等待服务器返回响应"上时，`stop()` 只能排队等它结束；
  而 RCON 命令往往要等 Minecraft 主线程处理完才返回，主线程又在执行 reload / shutdown，
  双方互相等待即形成死锁。现在拆成两把锁：
  - `lifecycleLock` 只做状态判断与连接引用发布，**绝不**承载网络 IO；
  - `commandLock` 只保证同一条连接上的命令串行；
  - `stop()` **不获取 `commandLock`**，只做"摘引用 + 关闭底层 Socket"，并在锁外执行。

  在途命令会因 Socket 被关闭而失败（映射为 `COMMAND_FAILED` / HTTP 500），这是预期行为，
  **不会自动重放**——RCON 命令可能有副作用，客户端无法判断服务器是否已经执行。
- **关闭连接与命令执行并发时资源无法及时释放**：新增 `Connection#abort()`，
  直接关闭底层 Socket 而**不**调用 `org.glavo.rcon.Rcon#close()` / `disconnect()`——
  后两者会先获取 RCON 库内部的 `ReentrantLock`，而在途命令正持有同一把锁。
  命令失败时的清理改为 identity 检查 + 中止：只清除仍然指向失败连接的引用，
  迟到的异常不会清掉已经替换上来的新连接；连接建立与 `stop()` 竞争时，
  迟到的连接不会发布到已停止的实例上，而是被立即中止。
- **配置文件语法错误会导致整份配置被默认值覆盖**（严重）：此前 YAML 解析失败时被当作"空配置"，
  于是所有字段都被视为缺失、进而用默认值重写整个文件——用户少一个缩进就会丢掉全部配置。
  现在严格区分 `EMPTY` 与 `INVALID`：**解析失败时原文件绝不被覆盖**，
  并明确报错、终止启动（不再用默认值静默顶替）。
- **未知字段被自动删除**：此前同步逻辑会删掉所有不在模板中的键，破坏 Addon 生态与用户自定义字段。现改为保留 + 告警。
- **配置重写丢失用户注释**：此前每次判定"有变化"就用 snakeyaml 重新 dump 整个文件，
  注释、空行、字段顺序全部丢失。现在正常启动不重写文件。
- **数值范围无校验**：`port: -1`、`reconnect_interval: 0`（会导致立即重连风暴）等此前会被直接接受，
  现在会识别为非法并报错，错误信息中给出**字段路径与允许范围**。
- **`RconClient.connect()` 在已连接状态下仍继续建立新连接**（A#29）：
  "已连接"分支缺少 `return`，会执行 `new Rcon(...)` 覆盖 `client` 字段，
  旧连接的 socket 不被关闭 → **socket 泄漏**，且日志自相矛盾（说"无需重复连接"却重新连接）。
  现已补 `return`。
- **关闭帧的原因里带着字面 `{}`**：`WebsocketManager` 用 `String.format` 处理一个使用 `{}` 占位符的
  消息常量，而该字符串不含 `%s`，`String.format` 会**原样返回并忽略参数**，
  于是客户端收到的关闭原因是 `连接至：{} 的 WebSocket Client 正在关闭，Code {}，Reason：{}。`。
  现已统一改用 `Tool.format`。
  **升级提示**：关闭原因文本发生变化，若客户端按关闭原因做字符串匹配需适配。
- **`client list` 的编号从 0 开始**：同一条命令的两个分支编号规则不一致
  （"未启用"分支从 1 起、"已启用"分支从 0 起）。现统一为**从 1 开始**。
- **平台实现为 null 时创建阶段即报错**：`QueQiaoRuntime.create(...)` 会校验平台上下文，
  为 null 时**立即抛出并指明参数名**。
  此前会拖到"第一条协议请求"执行时才抛 NPE，定位成本很高。
- **`WebsocketManager` 的必填依赖改为构造期校验**：`handleCommandReturnMessageService` 为 null 时，
  此前会在 `stop()` 中途抛 NPE——此时客户端已全部停止、而**共享调度器尚未关闭**，
  导致调度器与线程泄漏，且 `QueQiaoRuntime.shutdown()` 后续的 Rcon 关闭与日志都不执行。
  现在接线错误在构造阶段即暴露。
- **`x-self-name` 通过 URL query 传递时被解码两次**：解析函数此前对 query 值解码、对请求头值不解码，
  而调用方又统一解码一次，导致 query 来源被解码两次——
  服务器名含 `%` 时第二次解码会因非法转义抛异常，连接被以"解码失败"拒绝。
  现已改为每个字段在使用处显式决定解码策略，且**恰好解码一次**。
- **握手异常导致鉴权旁路**（严重，安全）：Java-WebSocket 的 `WebSocketImpl.open()` 会
  **吞掉 `onOpen` 抛出的 `RuntimeException` 并让连接保持 `OPEN`**（只上报、不关闭、不重抛）。
  因此一旦 `onOpen` 内部抛异常，未通过鉴权的连接会被保留、后续消息仍被正常处理。
  现已改为：`onOpen` 内部兜底，**任何异常都主动关闭连接**，绝不让异常逃出。
  （该库行为已用一次性实验实证：客户端未被关闭、服务端仍持有该未鉴权连接。）
- **服务端级错误时日志抛 NPE**：库在 selector 等致命错误时会以 `onError(null, e)` 回调，
  此前 `getClientAddress` 直接对 null 取远端地址会抛 `NullPointerException`。
  现已做空值防护，并分别返回 `<server>`（无具体客户端）与 `<unknown>`（无法获取远端地址）占位符。
  同时地址获取改用 `InetSocketAddress#getHostString()` / `getPort()`，
  不再依赖 `InetSocketAddress.toString()` 的格式做字符串清理。
- **`onError` 日志出现无意义的 `null`**：异常 `getMessage()` 为 null 时现回退为异常类名。
- **忽略命令列表可能为 null**：该字段此前无初始值，
  一旦配置加载中途失败便会保持 null，导致 `Tool.isIgnoredCommand` 抛 `NullPointerException`。
  现在 `ConfigKeys.IGNORED_COMMANDS` 的默认值为空列表（可变类型每次取用都是独立副本），
  且注册 / 登录命令作为**强制项**由 `ConfigKeys.effectiveIgnoredCommands(...)` 与用户配置取并集，
  用户无法通过配置放开它们。
- **重连退避溢出**（严重）：原实现 `reconnectInterval * (1L << reconnectTimes)` 在
  `reconnectTimes >= 63` 时移位溢出为负数，负数延迟被调度器当作"立即执行"，
  会形成**无间隔重连风暴**。现改为无位移的封顶翻倍算法，并保证延迟恒在合法区间。
- **连接失败后不自动重连**（严重）：原 `onClose` 中的 `if (remote && !stopped)` 判定
  对"服务端未监听"这类最常见的失败恒为 `false`，自动重连完全依赖 `onError` 兜底。
  现已修正为以 `stopped` 为唯一判据。
- **一次故障被安排两次重连**：`onError` 与 `onClose` 此前各自调度重连，导致重试计数被双倍消耗、
  退避曲线失真。现 `onError` 只记录错误，`onClose` 作为自动重连唯一入口。
- **停止后仍会重连**：`stopWithoutReconnect` 与待执行任务之间存在竞态，现已通过
  代际号失效 + 取消任务 + 停止标志三者共同保证。
- **每个 WsClient 泄漏一条非 daemon 线程**：`Executors.newSingleThreadScheduledExecutor()`
  为每实例创建且从不命名、异常路径不回收，非 daemon 还会阻止 JVM 退出。已改为共享 daemon 调度器。
- **`init()` 重复调用泄漏**：`WebsocketManager.start()` 此前不幂等，重复调用会追加重复 Client；
  现 `start()` / `stop()` 均幂等。
- **单个 endpoint 失败会阻断其余 endpoint**：`startClients` 此前只捕获 `URISyntaxException`，
  其它异常会中断整个循环；现每个 endpoint 独立隔离，失败实例会被回收。
- **业务异常打断连接**：`WsClient.onMessage` 此前无异常防护，
  业务层抛出的 `RuntimeException` 会穿透到 Java-WebSocket 读循环，
  被其捕获后执行 `closeConnection(ABNORMAL_CLOSE)`——**一条异常消息即可打断连接**。
  现已在 callback 内隔离，异常只记日志、不上抛。
- **认证失败日志泄漏 token**：`WsServer` 此前会把客户端提交的 `Authorization` 值原样写入日志。
  现已移除该值，只记录来源地址（`Authorization` 字段名仍保留以便定位问题）。
- **`Tool.debugLog` 空指针**：运行时尚未启动（配置状态为 null）时 `debugLog` 会抛
  `NullPointerException`。已加空值防护。
- **解析失败被误判为服务端错误**：见「破坏性变更」第 1 条。

### 移除

- **删除 `GlobalContext` 全局上下文**：原本通过它访问的能力改为从 `QueQiaoRuntime` 实例获取
  （`runtime.sendEvent(...)` / `getConfig()` / `getLogger()`），协议层与传输层的依赖改由构造器显式注入。
  这也是本节其它条目中"不再依赖 `GlobalContext`"的由来。
- 移除 `WsServer.broadcast(String)` 的**纯透传覆写**（方法体只有 `super.broadcast(text)`，无任何附加逻辑）。
- 删除两个无有效断言的测试类：`WsClientTest`、`WsServerTest`。
  前者只断言 JDK 的 `URLEncoder` 行为（对 `WsClient` 零覆盖），
  后者同样只断言 `URLEncoder` / `URLDecoder`，且其 `testOnOpen` 仅在固定端口 25565
  启动服务端后断言非空、从不关闭。已由真实 socket 集成测试取代。
- 删除旧配置体系的全部类（见「破坏性变更」第 6 条）：`CommonConfig`、`ConfigFieldRules`、
  旧 `ConfigSynchronizer`、`SyncReport`、旧 `ConfigValidationException`、旧 `ConfigWriter`，
  以及 4 个配置 POJO（`WebSocketServerConfig` / `WebSocketClientConfig` /
  `SubscribeEventConfig` / `RconConfig`）与其对应测试。
- 删除随包资源 `config.example.yml`：配置项的唯一来源改为代码中的 Schema（`ConfigKeys`），
  不再维护一份可能与代码漂移的 YAML 副本。
- 删除 `platform.CommandSource` 与 `CommandSource.NONE`：命令来源抽象已由
  `command.CommandExecutionContext<NCS>` 取代，且不再需要空上下文。
- 删除 `command.SubCommand`、`command.CommandExecutorHelper` 及包 `command.subCommand`。
- 从 `ProtocolConstants.Message` 删除 `TITLE_UNSUPPORTED` / `ACTIONBAR_UNSUPPORTED`：
  这两条描述的是"平台能力缺失"，文案已归属平台层，不再由协议层拥有。

### 测试

- **测试与工作目录彻底解耦**：
  - 构建层：`tasks.test` 的工作目录重定向到 `build/test-workdir`，测试不再触碰项目根目录下的
    `plugins/queqiao/config.yml`；
  - 用例层：配置相关用例通过 `@TempDir` 逐用例隔离，或直接构造 `new Config(registry)`
    （完全不触碰文件系统）。
- 配置测试覆盖：Schema 声明与路径（`ConfigKeyTest` / `ConfigRegistryTest`）、
  编解码与校验（`ConfigCodecTest` / `ConfigValidatorsTest`）、运行时值存储不变量（`ConfigTest`）、
  四态加载与未知字段（`ConfigLoaderTest`）、写出与闭环（`ConfigWriterTest` / `ConfigWriterRoundTripTest`）、
  原子写与备份轮换（`ConfigStoreTest`）、查漏补缺（`ConfigCheckerTest` / `ConfigSynchronizerTest`）、
  旧配置兼容性回归（`LegacyConfigCompatibilityTest`）、
  全链路与首次生成（`ConfigIntegrationTest` / `GeneratedConfigIntegrationTest`）。
- 新增 `RconClientTest`（A#29 回归）。

- 测试用例数由 68 增至 **267**（44 个测试类），项目整体行覆盖率由 37.7% 提升至 **71.5%**（分支 60.1%）。
- 新增真实 socket 集成测试（随机端口 + `CountDownLatch`，不使用 `Thread.sleep` 做断言）：
  重连回归、停止隔离、多客户端共享调度器、线程数上界与 daemon 校验、握手认证矩阵。
- 新增协议分发矩阵测试与日志脱敏测试。
