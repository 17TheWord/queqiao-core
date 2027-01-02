# 鹊桥工具包

一个用于 Minecraft 服务端（插件 / 模组）与外部应用之间进行实时通信与事件分发的轻量级工具库。

- WebSocket 正反向连接。
- 统一的 JSON 请求 / 响应协议（自定义轻量协议）。
- 游戏内事件实时推送（`聊天`、`加入`、`离开`、`死亡`、`命令`、`成就`/`进度` 等）。
- 消息发送能力（`广播`、`ActionBar`、`Title` & `Subtitle`、`私聊`）。
- `Rcon` 支持。

## 构建与依赖

- 0.8.3 开发中，Java 8 目标。`io.github.17theword.queqiao:core` 传递提供 `core-common`、`core-addon-api`、`core-config`、`core-ws`，独立工具只需这五个同组制品及其第三方依赖。
- 只开放 RCON 协议时声明 `core` 与同版 `core-rcon`，无需 `core-defaults`。直接使用 `SendRconCommandApi` 也需编译依赖 `core-rcon`。原始客户端仍可单用 `core-rcon`，它公开传递 `core-addon-api` 和 Gson。
- 宿主要默认功能时同时声明同版 `core-defaults`，它公开依赖 `core`，运行期引入 `core-rcon`。加载器显式嵌包时核对全部七件及第三方依赖，契约和版本资源只保留一份。只需配置可直接依赖 `core-config`。
- [Releases](https://github.com/17TheWord/queqiao-core/releases) · [历史更新记录](https://github.com/17TheWord/queqiao-core/blob/190ec5ccbc6d940b08aa066a9c47f5d7d0de358f/CHANGELOG.md) · [路线图](./ROADMAP.md)

## Runtime 装配与附属

从 0.8.2 或上一候选迁移时重新编译，将 `QueQiaoRuntime.create/start` 改为 `io.github.theword.queqiao.core.defaults.Defaults.create/start`，仍选择全部默认服务。即使旧回调删除路由，对应服务也会启动。新 `builder(platform)` 默认只有配置与空路由，按需选择服务。以下 Java 8 片段分别用于不同宿主。

```java
// 本体在装配窗口发现扩展，显式选择完整默认行为。
Defaults selection = new Defaults().defaultsAll().translation().websocket();
QueQiaoRuntime host = selection.assemble(platform, logger).discover(discovery).build();
// 启动后，宿主可另行调用 DefaultCommands.createCommandRouter(host)。

// 独立项目可仅装自己的扩展，也可用 defaultsOnly 选择内置操作。
QueQiaoRuntime own = QueQiaoRuntime.builder(ownPlatform)
        .websocket().extension(blocks).build();

// 纯事件工具
RuntimeBuilder plan = QueQiaoRuntime.builder(eventPlatform).websocket();
Consumer<BaseEvent> publish = plan.events();
QueQiaoRuntime events = plan.build();
```

- 由各自宿主绑定上下文后调用 `start()`，退出时调用 `shutdown()`。实例分别使用独立平台上下文、目录和端点。网络和 RCON 仍受配置开关约束。
- `Defaults` 是每个 Runtime 独享的一次性选择器。`defaultsOnly(DefaultApis.Operation.GET_STATUS)` 仅开启状态 API 和采集器。`DYNAMIC_COMMANDS` 成对注册和注销。`defaultsNone()` 清空内置选择，保留显式服务，如 `rcon()`。选择路由不会自行开启 WS。
- 附属用 `compileOnly("io.github.17theword.queqiao:core-addon-api:$version")` 或 Maven provided，契约由宿主提供。宿主将 `plan.setting(key)` 返回的只读 Supplier、`plan.events()` 和业务依赖注入附属。通过 `service(instance)` 交给 Runtime 管理，先登记依赖，逆序释放。启动前注册，普通 reload 不重新装配，不支持在线卸载。
- 管理命令由 `io.github.theword.queqiao.core.command.DefaultCommands` 提供，延迟树使用 `createDeferredCommandTree(logger, supplier)`。原 Runtime 的状态采集器、动态命令服务和 RCON 访问方法移到 `selection`。仅装配自定义 API 或发布事件无需默认模块。[回环及内存方块示例](defaults/src/test/java/example/blocks/AddonAssemblyTest.java)

## 文档

- [快速开发](https://queqiao-docs.pages.dev/development/quick-start/) · [依赖与本地构建](https://queqiao-docs.pages.dev/development/quick-start/init.html) · [开发中文档](https://github.com/17TheWord/queqiao-docs/tree/dev/docs)
- [配置文件](https://queqiao-docs.pages.dev/config/) · [对接指南](https://queqiao-docs.pages.dev/integration/connect.html) · [事件](https://queqiao-docs.pages.dev/events/v2/) · [API](https://queqiao-docs.pages.dev/api/v2/)
- [鹊桥](https://github.com/17TheWord/QueQiao) · [Discord](https://discord.gg/SBUkMYsyf2)

## 许可证

本项目使用 [MIT](./LICENSE) 许可证开源。

## 日志与旧配置迁移

宿主在 `QueQiaoRuntime.builder(platform).logger(logger)` 注入
`io.github.theword.queqiao.core.logging.Logger`，附属用 `context.getLogger()`。
原先接收 SLF4J 的构造器改收该接口，移除了构建后的 `setLogger`，平台和附属需重新编译。
独立配置工具可传 `Logger.jdk("MyTool")`。宿主管理等级，JDK 默认实现将 DEBUG 映射为 FINE。
新配置不生成 `debug`。旧键作为未知项保留并忽略，可手动删除。日志不回显协议正文或完整命令。
Java-WebSocket 自身仍需要 SLF4J API，加载器打包时须单独处理它的依赖。

## V2 API 响应

先读整数 `code` 和大写 `status`。失败时可再读字符串 `error_code`。旧版本可能缺少此字段，空值也表示无标识。未知标识按 `code` 处理，忽略新增字段，不解析 `message`。已解析的请求仍原样回传 `api`（含别名）和字符串 `echo`。WS 握手鉴权失败仍关闭连接。

| code | status | 含义与常见 error_code |
|---|---|---|
| 200 | SUCCESS | 请求已处理，`data` 维持原业务含义。控制台命令表示平台已接受提交，不保证游戏内效果 |
| 400 | FAILED | INVALID_ARGUMENT，消息或请求数据不合法 |
| 403 | FAILED | PERMISSION_DENIED，调用者无权执行 |
| 404 | FAILED | API_NOT_FOUND 表示未注册路由。目标缺失用 PLAYER_NOT_FOUND、WORLD_NOT_FOUND、COMMAND_NOT_FOUND 或 RESOURCE_NOT_FOUND |
| 409 | FAILED | CONFLICT，名称保留、归属冲突等 |
| 500 | FAILED | INTERNAL_ERROR，通用提示，不返回异常或详情 |
| 503 | FAILED | API_DISABLED 需启用功能，PLATFORM_UNSUPPORTED 需平台支持，SERVICE_UNAVAILABLE 表示暂不可用 |

`send_private_msg` 保留 V2 的特殊结果，玩家未找到时仍为 200，检查 `data.target_player` 是否为空。失败 `data` 仅用于明确允许公开的详情。解析和 RCON 错误不回显原始数据或命令。附属可用 `throw ProtocolException.custom(ProtocolError.CONFLICT, "building:CELL_BUSY", "区域繁忙", null);`。标识以小写项目名和冒号开头，后接大写业务名。不要传入原始请求或异常文本。
