# QueQiao 0.8.x 联合路线图

**当前目标是让本体追上 Core 0.8.1，再用 0.8.2 修复跨平台验证暴露的问题。** 0.8.2–0.8.9 是计划窗口，后半段可按实测结果调序或合并。完成末尾的验收清单后再决定是否发布 0.9.0。

这份文档由 Core 与本体共同维护。每次更新记录 Core 标签、本体提交、实际验证过的目标和未通过项。下文的「已接入」只表示源码存在调用路径。构建目录、工作流配置、发版记录、真实服务器验证分别记录，不能相互替代。下方原始盘点保留为历史基线，后续实际构建与游戏服结果记入候选验收记录。

## 0.8.2 候选验收记录

2026-12-31，Core 与两条本体线的最新候选工作流全部通过。候选分支已推送，等待作者决定合并及发布。
下方原始静态盘点保留为历史基线，本节记录之后的实现与实际验证。

| 仓库 | 最终候选提交 / 分支 | 当前候选证据 |
| --- | --- | --- |
| Core | [b7e131a8](https://github.com/17TheWord/queqiao-core/tree/b7e131a818f00f2105450f093d1b8125e24a18a9) | [候选 CI](https://github.com/17TheWord/queqiao-core/actions/runs/52866732539) check、compile、Javadoc、候选 Maven Local 制品全部通过 |
| 26 线 | [10d92b2](https://github.com/17TheWord/QueQiao/tree/10d92b211f97c32c5a959fc4a7c7b56ccfcce355) | [最终兼容性与 E2E](https://github.com/17TheWord/QueQiao/actions/runs/52866803318) 8/8 目标通过 |
| 旧线 | [38ead76](https://github.com/17TheWord/QueQiao/tree/38ead7650fda46dc711870bad35f0145358cc9bd) | [最终兼容性与 E2E](https://github.com/17TheWord/QueQiao/actions/runs/52866807183) 27/27 目标通过 |
| 文档 | [docs/core-0.8.2-candidate](https://github.com/17TheWord/queqiao-docs/tree/docs/core-0.8.2-candidate) | 动态命令协议、错误码、参数、权限与原始命令事件说明；相对链接检查通过，站点构建待发布阶段验证 |

两条本体都固定使用 `0.8.2-candidate-b7e131a818f00f2105450f093d1b8125e24a18a9`，
在构建候选 Core 时检查完整提交，并打印 JAR 校验值。26 线 Fabric 26.1 与旧线 Fabric 1.21.11
实际下载的主 JAR SHA-256 均为
`ff505a4110f54de582228f0125401cd300a8fbe5dde0ee6479e2ade24027c78c`。
这一值只对应当前制品，正式版本需重新核对。

### 修复及验证结果

| 场景 | 运行证据 |
| --- | --- |
| Core 权限归属、部分应用回滚、延迟重试及关闭锁约束 | [Core CI](https://github.com/17TheWord/queqiao-core/actions/runs/52866732539)；新增停止后断线回调不能等待在途注册锁的确定性断言 |
| Fabric 注册、注销与断连同步超时，WORD/STRING/字面量解析 | [Fabric 26.1、26.3](https://github.com/17TheWord/QueQiao/actions/runs/52866803318)，[Fabric 1.21.11](https://github.com/17TheWord/QueQiao/actions/runs/52866807183) |
| 持久化注册、注销写盘失败及正常重试 | Fabric 26.1、26.3、1.21.11 和 Paper 26.3 真实服 |
| 平台部分应用失败后自动恢复 | Fabric 26.1、1.21.11 真服 JDWP 在已有节点被移除且首个替换节点已经插入后，令第二次 Brigadier 插入失败，检查两个旧命令恢复及失败命令不可执行 |
| Runtime 关闭时存在在途提交 | Fabric 26.1、1.21.11 真服 JDWP 在提交入口调用 Runtime 关闭，确认 STOPPED、无报告的资源关闭失败，RCON 验证旧节点与在途节点不可执行 |
| GTNH、Cleanroom 引号补全和 OP 权限 | 1.7.10 FML 登录、1.12.2 登录、非 OP 不补全、OP 引号开始与引号结束后补全、未闭合多词及 deop 验证通过 |
| Forge/NeoForge 原始输入 | Forge 26.1 的实际 E2E 35/35；NeoForge 26.1、Forge 1.20.1、NeoForge 1.21.1 的命令事件 E2E 通过 |

本轮真实故障验证发现并修复了三项缺陷，均已进入最终候选：

1. Brigadier 部分插入失败时可能遗漏节点归属，导致后台恢复把已插入节点误判为静态命令。两条线的 Fabric、Forge、NeoForge 将记录写入提前到每个节点的实际插入前。[修复前真实服失败](https://github.com/17TheWord/QueQiao/actions/runs/52863458927)，[修复后定向通过](https://github.com/17TheWord/QueQiao/actions/runs/52863947121)。
2. Runtime 关闭时，补发断线回调可能等待动态命令服务锁，而持有服务锁的 WebSocket 工作线程又等待平台提交锁。停止后的回调在获取服务锁前直接返回，同时保留锁内状态复查。[旧版真实服线程栈](https://github.com/17TheWord/QueQiao/actions/runs/52866190111) 显示两个线程互锁，最终旧线及 26 线真实关闭探针均通过。
3. GTNH 根命令 OP 权限在直接请求动态补全时未充分执行。GTNH、Cleanroom 补全入口显式检查原有根权限。[修复前 GTNH 实测失败](https://github.com/17TheWord/QueQiao/actions/runs/52864492278)，[定向 GTNH 通过](https://github.com/17TheWord/QueQiao/actions/runs/52866190111)。最终旧线两端均通过。测试客户端使用 GTNH 自身广播的 FML 模组列表，不改变游戏服生产协议或权限。

### 合同与仍需记录的限制

- `player_command` 是平台命令输入监听事件，不能作为授权或执行成功凭证。Forge/NeoForge 的 Brigadier 路径保留 reader 原文；旧服分词型 API 可能重组空白。NoneBot Minecraft Adapter 现有 `PlayerCommandEvent` 已接收 `raw_message`、`command`，新增动态命令的类型化接口留待后续适配器工作。
- 动态命令使用小写名称、ASCII WORD、可带引号的 STRING、末项 GREEDY_STRING。候选值只用于补全。旧平台根命令权限保持原有约束。分词型平台未闭合的跨分词引号参数无法安全替换时不提供补全。
- 8/8、27/27 指兼容性矩阵中每个目标按工作流执行的检查通过，其中只有指定平台执行对应真实服 E2E。未在每个目标测试故障注入、真实玩家客户端或权限插件组合。Paper 持久化探针与 Fabric 的主线程等待模型不同，代理、Vanilla 以及较老的平台仍需按路线图扩展相应验证。
- JDWP 在明确的真实提交边界提供故障注入，RCON 重复采样观测执行结果。采样不能证明其他时间点没有瞬时投影变化。持久化失败回滚与 Paper 26.1.1 的真实重启恢复已经验过，更多平台的完整命令生命周期仍可补充。

### 后续本地真实服验证（2026-12-31）

在独立临时目录使用 Paper 26.1.1（build 29，Java 25）完成两次真实启动、两次正常停服。
插件从最终本体候选 `10d92b211f97c32c5a959fc4a7c7b56ccfcce355` 的测试分支
[GitHub Actions 制品](https://github.com/17TheWord/QueQiao/actions/runs/52872143134) 取得，
使用 Core `b7e131a818f00f2105450f093d1b8125e24a18a9`。
下载插件主 JAR SHA-256 为 `1ab1e19f7dc80d85c5e3ca40aa33d1f9f6c318b003879000d930e609afd52567`。
[可重复执行的探针](https://github.com/17TheWord/QueQiao/blob/689dde4b861ddb02df26bd959fe313be3e7cf13d/tests/e2e/paper-lifecycle-local.py)
运行退出码为 0，全部检查通过。

- Paper 实际响应 `get_status`、`get_world_list`（包含 world）及 `get_player_list`（空服）。
- 两个 WebSocket 连接同时注册时，其他连接更新或注销归属命令均返回 409，相同 origin 的另一个连接也不能取得原归属。RCON 验证原命令仍能实际执行。
- 跨连接更新 session 和 persistent 定义允许且成功。原连接断开只清理它自己的 connection 定义，其他连接和共享生命周期的命令仍可执行。另一个连接随后能注册同名命令并获得独立归属。
- 正常停服后以同一测试数据目录启动新 Paper 进程，connection 与 session 命令不可执行（注销返回 404），persistent 命令从磁盘恢复且实际可执行。再次注销持久化命令，确认命令失效且存储文件为空。

该结果补齐了 Paper 26.1.1 的真实跨进程恢复和多连接归属验证。Spigot、Velocity、Folia 等其他目标仍需各自的运行证据；本探针未使用实际玩家客户端，不覆盖这些目标的运行权限插件组合。

### 发布前

- [x] 更新 Core、两个本体候选与协议文档，固定候选 SHA。
- [x] 两条线最终兼容性矩阵及所选真实服 E2E 通过，关键 P0 故障复现、修复与回归有日志。
- [ ] 作者确认发布。Core 发布后本体切换为正式版本依赖并再执行兼容性回归，发布对应本体及文档。

## 1. 当前基线

| 仓库与分支 | 盘点提交 | Core 依赖 | 已有进度 |
| --- | --- | --- | --- |
| Core `main` | [v0.8.1](https://github.com/17TheWord/queqiao-core/tree/286cbc27) | — | 0.8.0 增加控制台执行、回调、世界与性能，0.8.1 增加动态命令 |
| 本体 `main` / `dev` | [75b86bf](https://github.com/17TheWord/QueQiao/tree/75b86bf) / `d5bb89d` | 0.7.1 | 两分支文件相同，10 类平台，27 个目标目录 |
| 本体 `26` / `26-dev` | [20d1533](https://github.com/17TheWord/QueQiao/tree/20d1533) / `552130b` | 0.8.0 | 两分支文件相同，6 类平台，7 个目标目录 |
| 本体 `feature/26-dynamic-commands` | [42827af](https://github.com/17TheWord/QueQiao/tree/42827af) | 0.8.1 | 六端均有同步入口，新增动态命令 E2E，尚未进入上述两条主线 |
| 本体 `feature/paper-26.3` | [2de5ce7](https://github.com/17TheWord/QueQiao/tree/2de5ce7) | 0.8.0 | 单独新增 Paper 26.3，需与动态命令组合验证 |

本体这些快照的 `version.txt` 都是 `0.6.1-beta.1`。判断实际依赖看各分支的 `tool_version.txt` 和构建脚本。目标数量按各平台非 `origin` 的 Gradle 目标目录统计，具体兼容范围另看 `support_version.txt`。Fabric 构建还标注 Quilt 发布目标，没有独立的 Quilt 平台实现或本次实测结论。

## 2. Core 提供了什么

按 [默认 API 装配](https://github.com/17TheWord/queqiao-core/blob/286cbc27/src/main/java/io/github/theword/queqiao/core/api/DefaultApis.java)、[平台接口](https://github.com/17TheWord/queqiao-core/blob/286cbc27/src/main/java/io/github/theword/queqiao/core/platform/AbstractPlatformContext.java) 和 [版本差异](https://github.com/17TheWord/queqiao-core/compare/v0.7.1...v0.8.1) 核对。0.8.1 标准 Runtime 共 13 个 API，另有一个别名。自定义装配可裁剪，动态命令两个 API 依赖动态命令服务。

| 协议 | 当前行为与适配边界 |
| --- | --- |
| `broadcast`（别名 `send_msg`）、`send_private_msg` | 平台负责组件转换、前缀和发送。响应成功与目标玩家收到消息分开验证 |
| `send_title`、`send_actionbar` | 平台负责渲染及标题时序。检查空副标题、颜色、翻译和客户端实际显示 |
| `get_player`、`get_player_list` | 已在 0.7.1 装配。前者按昵称或 UUID 取在线快照，后者仅返回摘要。0.8.0 的可空 `world` 属于完整快照 |
| `get_status` | Core 提供类型化状态、系统信息和缓存。平台补充 TPS/MSPT，缺样本或不支持时允许缺值，保留基础状态 |
| `get_world_list`、`get_world` | 依赖 `getWorlds()`，按返回的世界名查询。区分空列表、未找到与不支持 |
| `send_command` | 0.7.1 是 503 占位。0.8.0 起受 `command.enable` 控制，默认关闭，走本地控制台。成功响应不含控制台输出 |
| `send_rcon_command` | Core 管理独立的 RCON 连接和结果。单独验证配置、断线、执行失败及重载，不能用它证明平台控制台已接入 |
| `register_command`、`unregister_command` | 0.8.1 新增，依赖 `syncDynamicCommands`。已装配但平台不支持时注册返回 503，未注册的 API 走 404 |

**7 种玩家事件。** 消息类为 `player_chat`、`player_command`，通知类为 `player_join`、`player_quit`、`player_death`、`player_achievement`、`player_callback`。下文「六事件」指前六种。回调由内置 `/queqiao callback <token>` 触发，依赖命令来源提供真实玩家快照，令牌有效期与一次性消费由对接端处理。

**公共运行时。** 正反向 WebSocket、鉴权与重连、协议路由与 `echo`、配置读写和重载、日志、RCON、状态采集、翻译服务、扩展 SPI、内置帮助与连接管理命令由 Core 提供。平台负责启动与关闭时机、数据目录、原生组件与翻译、玩家和世界快照、权限、命令树和线程调度。旧线已有 `CommandExecutionContext`，升级应对照标签差异补齐玩家来源等新增方法，避免照搬整个历史变更日志。

## 3. 本体逐平台盘点

### 26 线

六端均有广播、私聊、标题、动作栏、玩家读取、控制台命令和回调玩家来源。前五端可见六事件，Velocity 可见聊天、命令、加入、退出。动态命令列仅指功能分支。所有目标的运行结果待记录。

| 平台与目标 | 0.8.0 世界与性能 | 0.8.1 实现及缺口 | 首个验收场景 |
| --- | --- | --- | --- |
| Fabric 26.1、26.3 | 维度标识作世界名，tick 样本估算 TPS/MSPT | Brigadier 桥接。输入事件早于命令解析 | 26.1 验证缺参、拒权、注销及在线补全刷新，26.3 单列验证 |
| Forge 26.1 | 同 Fabric | 同类桥接，命令注册走加载器事件 | 重建 dispatcher 后旧命令可用且无重复节点 |
| NeoForge 26.1 | 同 Fabric | 同类桥接，测试工作目录为 `runs/server` | 用实际配置目录启动、重启恢复持久命令 |
| Paper 26.1.1，26.3 在独立分支 | Bukkit 世界名，环境映射维度，原生三档 TPS 与 MSPT | Kotlin 执行器查定义和权限，需补齐子路径与参数校验 | 正确、缺参、额外参数逐例对照 Fabric，合并验证 26.3 |
| Spigot 26.1 | 有世界查询和玩家世界，未覆盖性能采集 | Java 执行器与补全，需检查参数及权限差异 | 单独起服，基础状态在无性能值时可用，验证回调与补全 |
| Velocity 4.1.1 | 无后端世界、玩家世界及后端 TPS/MSPT | 代理命令与补全，控制台作用于代理 | 代理加后端验证权限、转服、命令路由与事件去重 |

- 模组端把近期有效 tick 耗时平均值换算为 TPS，上限 20，只填 `1m`。样本未按一分钟窗口聚合。Paper 读取 1/5/15 分钟值并限制上限。对接端暂不应把两者当作同一窗口比较。
- Paper 与 Spigot 用世界名查询，标准环境映射原版维度，自定义环境可缺维度。同一维度可有多个世界，不能以 `dimension` 代替 `name`。Velocity 不用代理节点名冒充世界。
- [26 线 E2E 工作流](https://github.com/17TheWord/QueQiao/blob/42827af/.github/workflows/e2e.yml) 的 PR 路径只选择一个 Fabric 目标。定时矩阵列出 Fabric、Forge、NeoForge、Paper。工作流对 26.3 的排除随分支和触发路径不同，Paper 分支显式排除两个 26.3 目标。检查实际展开的矩阵，Spigot、Velocity 需要单独验证。

### main / dev 线

这条线共同缺少 0.8.x 的本地命令执行、回调玩家来源、世界查询与玩家世界、性能采集、动态命令同步。先在 `dev` 用候选 Core 编译所有目标，按平台选择支持范围。只改依赖版本不会自动获得这些能力。以下按 [main 构建目录](https://github.com/17TheWord/QueQiao/tree/75b86bf) 与 `origin/src/main` 模板汇总，条件编译后的具体版本仍需逐项确认。

| 平台 | 构建目标 | 已有基础 | 迁移重点 |
| --- | --- | --- | --- |
| Fabric | 1.16.5、1.18.2、1.19.2、1.20.1、1.20.4、1.21、1.21.1、1.21.4、1.21.5、1.21.6、1.21.9、1.21.11 | 六事件、原生命令 | 先跑最低和最高目标，分段处理命令注册、映射、世界标识与 tick 接口 |
| Forge | 1.16.5、1.18.2、1.19.2、1.20.1、1.21 | 六事件，命令来源用 Object 适配不同版本 | 分版本提取玩家，单独解决 1.21 启服验证 |
| NeoForge | 1.21.1 | 六事件、原生命令 | 对照 26 线核对注册时序和主线程调度 |
| Paper | 1.17.1 | 六事件、Java 执行器 | 对照 26 线 Kotlin 行为移植，确认最低 API 的性能和命令接口 |
| Spigot | 1.12.2、1.13 | 六事件、组件消息 | 核对旧组件格式、维度和补全，性能无法读取时保留空值 |
| Folia | 1.21.4 | 六事件、独立平台实现 | 优先验证区域、实体和全局调度，防止跨区域同步等待。不能直接复用 Paper 的主线程假设 |
| Velocity | 3.3.0、3.4.0 | 聊天、命令、加入、退出 | 对照 4.1.1 验证代理范围、命令来源与重连，不承诺后端事件 |
| Cleanroom | 1.12.2 | 六事件、ICommandSender | 先验证命令来源、控制台与世界快照，评估旧命令系统能否安全更新和撤销 |
| GTNH | 1.7.10 | 六事件、ICommandSender | 单测旧服权限、文本和命令生命周期，记录无法提供的补全能力 |
| Vanilla | vanilla-minecraft | 日志事件有聊天、加入、退出。广播、标题、动作栏走 RCON | 当前玩家集合为空，私聊明确不支持。核对空列表语义、RCON 断线与文本降级，原生命令树和世界能力暂不承诺 |

除 Vanilla 外，九类模板均有玩家读取和四类消息发送入口。事件、组件和权限要在生成后的目标上验证。[旧线 E2E](https://github.com/17TheWord/QueQiao/blob/75b86bf/.github/workflows/e2e.yml) 的 PR 只选 Fabric，完整矩阵列出 Fabric、Forge、Cleanroom、GTNH、NeoForge、Paper，排除 Forge 1.21。Folia、Spigot、Velocity、Vanilla 另建验证记录。修改共享模板时检查预处理分支和目标依赖，避免只改生成目录。

## 4. 先完成 0.8.1 的本体接入

以下均为待办，已有分支可复用。先把能复现的问题记录下来，再决定改 Core 还是平台。

- [ ] 在本体集成分支组合 `26-dev`、动态命令和 Paper 26.3。检查最终 Core 依赖、Paper 构建目标和 CI 排除项。保留 26.1 作为回归基准。
- [ ] 用 Fabric 26.1 和 Paper 26.1.1 分别跑通注册、补全、合法执行、拒权、缺参、注销。对比同一份带子命令、必填参数和候选值的定义。
- [ ] 分开断言 API 返回、输入广播、服务端执行结果。现有 [e2e.js](https://github.com/17TheWord/QueQiao/blob/42827af/tests/e2e/e2e.js#L330) 只检查输入事件和注册/注销响应。[Fabric 注入点](https://github.com/17TheWord/QueQiao/blob/42827af/fabric/origin/src/main/java/com/github/theword/queqiao/mixin/PlayerManagerMixin.java#L20) 在处理入口。用服务端执行器的结果或测试探针证明成功，注销后相同输入应无法命中。不要依赖客户端无报错来判定。
- [ ] Forge、NeoForge 复查 dispatcher 重建，Spigot 实测补全与权限，Velocity 验证代理命令不会误发给后端。26.3 若受假玩家协议限制，记录真人客户端结果或明确标为待验证。
- [ ] 旧线并行建立依赖升级分支，先记录全部目标的编译差异。选择 Fabric 1.16.5、Paper 1.17.1、Folia、GTNH、Vanilla 做边界验证，尽早把无法落地的设计反馈给 Core。

## 5. 0.8.x 版本计划

下表是建议范围。每行先用候选依赖同步开发本体，再决定正式版内容。某项平台能力无法落地时，要在该轮调整接口、缩小范围或明确不支持，并记录原因。

| 版本 | Core 交付 | 本体同步与完成条件 |
| --- | --- | --- |
| 0.8.2 | 修复动态命令归属、异常回滚和断线清理，明确执行与补全规则。校正提前标为 `@since 0.9.0` 的注释 | 六端核对下方命令清单。旧线完成依赖升级试编译和不兼容项登记，优先解决会影响接口设计的阻塞 |
| 0.8.3 | 连接初始化与能力声明。区分已实现、配置关闭和暂不可用，验证旧客户端对未知事件的行为 | 正反向连接通过鉴权后仅向新连接发送，重连重新声明。用 Fabric、Spigot、Velocity、Vanilla 核对差异，旧线落实控制台与回调来源 |
| 0.8.4 | 统一响应语义，保留 `code/message/data/echo`，评估可选机器错误标识 | 同一请求覆盖 200、400、404、409、500、503。对比本地命令与 RCON，区分已下发、执行失败和实际送达。适配器能处理旧响应 |
| 0.8.5 | 统一玩家、世界、性能字段的来源、空值和采样窗口 | 旧线逐平台补查询。验证同维度多世界、玩家切换世界、冷启动、无样本、代理无世界。模组端实现真实时间窗或另标估算值 |
| 0.8.6 | 以消息和回调一致性为主，按实测决定是否新增协议字段 | 校验前缀一次、翻译、富文本、私聊目标、标题时序和回调玩家快照。覆盖旧 Spigot、Folia 调度、Vanilla 文本降级 |
| 0.8.7 | 按事件来源统一过滤、字段和重复投递约定，处理前期确认的命令事件需求 | 对照七种事件补齐目标端用例。记录 Velocity 与后端同时部署时的范围，完成旧线动态命令支持或降级清单 |
| 0.8.8 | 集中修复启动、reload、重连、关闭和持久化恢复问题。有回归保护后再拆分 Runtime | 验证热重载后命令重建、旧连接清理、RCON 与主线程等待。仅提取已验证一致的 Brigadier 或 Bukkit 共用逻辑 |
| 0.8.9 | 冻结候选协议，汇总兼容差异、迁移说明和遗留问题 | 两条线逐目标回归，补齐真实客户端、代理和原版桥接记录。同步适配器、文档与示例，评估 0.9.0 准入条件 |

### 0.8.2 的关键验收

1. **归属。** [注册表](https://github.com/17TheWord/queqiao-core/blob/286cbc27/src/main/java/io/github/theword/queqiao/core/command/dynamic/DynamicCommandRegistry.java#L96) 检查覆盖者，[注销入口](https://github.com/17TheWord/queqiao-core/blob/286cbc27/src/main/java/io/github/theword/queqiao/core/command/dynamic/DynamicCommandService.java#L127) 直接按名称移除。建议 B 更新或注销 A 的 `connection` 命令均返回 409，A 的命令仍可执行。保留 `session`、`persistent` 的跨连接接管规则。
2. **生命周期。** A 断线只移除 A 的连接级命令。同一地址重连后旧关闭回调不能误删新连接命令。`session` 跨断线保留、进程重启消失，`persistent` 从 `custom-commands.json` 恢复。单条坏记录、写盘失败及平台未就绪分别验证。
3. **同步与回滚。** [模组桥接](https://github.com/17TheWord/QueQiao/blob/42827af/fabric/origin/src/main/java/com/github/theword/queqiao/command/DynamicCommandBridge.java#L95) 先删旧节点再构建新节点。先构建候选树再替换，覆盖返回失败、抛异常、部分应用、主线程超时后迟到和写盘失败。检查 Core、平台与磁盘各自应保留的状态，断线清理失败要能重新同步。
4. **执行规则。** 核对 `WORD`、`STRING`、`GREEDY_STRING`、嵌套路径、必填参数、权限和 `listed=false`。模组端中间节点也能返回成功，插件端存在只匹配根名称的路径。隐藏补全与禁止执行分别验证，候选值是否限制输入须写清。
5. **待决策。** 0.8.1 约定只广播原始 `player_command`，对接端不能据此认定授权或执行成功。先验证各端能否在成功执行点取得参数和玩家，再决定是否新增独立结构化事件、如何投递及避免重复消费。保留原事件含义。

## 6. 每轮如何发布

1. Core 与本体建立对应分支，先记录支持目标、允许缺失的字段、失败语义和兼容影响。用本地制品或候选版本联调，检查本体实际解析的依赖。
2. 常规能力先验证 Fabric 和 Paper。涉及代理、区域线程、旧命令系统或 RCON 时，同轮加入相应平台。平台验证发现契约有误，回到 Core 修改候选版。
3. 扩展到受影响目标，分别记录编译、起服、协议、客户端行为。缺环境填「待验证」，不适用注明原因。高风险路径没有运行证据时不声明支持。
4. 发布 Core 后，本体切换到正式依赖重验，再发布对应本体。更新 `queqiao-docs` 的请求、响应、错误和平台差异，检查 `nonebot-adapter-minecraft` 的事件解析、类型和重连行为。保持已有 API、事件与字段兼容，破坏性调整另列迁移方案。

每个版本复制一份记录，引用可复查的 PR、CI、日志或手工步骤。

| Core 版本或提交 | 本体分支与提交 | 平台 / MC / Java | 编译与起服 | 协议与客户端证据 | 限制、跟进项与文档 |
| --- | --- | --- | --- | --- | --- |
| 待填 | 待填 | 每个目标一行 | 待验证 | 待验证 | 待填 |

### 进入 0.9.0 前

- [ ] 两条本体线的维护范围已确认，每个目标明确已支持、部分支持、不适用或延期及原因，声明支持的能力有相应证据。
- [ ] 动态命令的归属、超时、回滚、断线与重启可重复验证。平台能力声明与实际行为一致。
- [ ] 旧对接端能继续使用原有消息、事件和 API。新增事件、状态字段与错误语义有兼容示例。
- [ ] Core、本体、适配器和文档列出可搭配的版本、迁移步骤与已知限制。未解决的阻塞项继续在 0.8.x 处理。
