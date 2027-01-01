# 鹊桥工具包

一个用于 Minecraft 服务端（插件 / 模组）与外部应用之间进行实时通信与事件分发的轻量级工具库。

- WebSocket 正反向连接。
- 统一的 JSON 请求 / 响应协议（自定义轻量协议）。
- 游戏内事件实时推送（`聊天`、`加入`、`离开`、`死亡`、`命令`、`成就`/`进度` 等）。
- 消息发送能力（`广播`、`ActionBar`、`Title` & `Subtitle`、`私聊`）。
- `Rcon` 支持。

## 快速开始

1. 在服务端启动完成后阶段创建并启动 Runtime：
   ```java
   QueQiaoRuntime runtime = QueQiaoRuntime.create(
       /* configurer     */ null,                       // 可选：启动期 Schema 注册
       /* platformContext */ new YourPlatformContext(), // 平台唯一接入点
       /* apiConfigurer  */ null                        // null = 启用内置的完整 API 批次
   );
   runtime.start();
   // 只有 start() 成功后再保存引用：启动失败时 Runtime 已自行清理已启动的资源
   this.runtime = runtime;
   ```
   类型为 `io.github.theword.queqiao.core.runtime.QueQiaoRuntime`。
2. 接口实现：
    - `io.github.theword.queqiao.core.platform.AbstractPlatformContext`：**平台唯一接入点**，
      描述"平台运行环境与跨平台公共能力"。
      实现其中的原语（JSON → 平台组件、在线玩家、按玩家发送、广播），
      并声明平台类型（`getServerType()`）与服务端版本（`getServerVersion()`）。
      标题、ActionBar、控制台命令（`executeConsoleCommand`）、世界查询（`getWorlds`）与
      性能采集（`getServerPerformance`）有默认实现（表示"不支持"，返回 503），支持时覆盖即可。
      **不负责命令来源**——回执与权限判定属于 `CommandExecutionContext`（见下）。
    - `io.github.theword.queqiao.core.api.DefaultApis`：内置的协议 API 批次
      （`broadcast`/`send_msg`、`send_title`、`send_actionbar`、`send_private_msg`、
      `send_command`、`send_rcon_command`、`get_status`、`get_player`、`get_player_list`、
      `get_world_list`、`get_world`）。
      除 `send_command` 受 `command.enable` 配置控制（默认关闭）外均默认可用；
      想裁剪或追加自定义 API，在 `apiConfigurer` 里增删列表即可——
      **未注册的 api 一律返回 404**。
    - `io.github.theword.queqiao.core.command`：命令子系统。
      `CommandNode<NCS>` 是命令树节点（业务扩展点 `onExecute`），
      `CommandRouter<NCS>` 负责路径路由与 tab 补全，
      `CommandExecutionContext<NCS>` 表示**一次命令调用**。
      内置命令位于 `command.builtin`；第三方命令继承 `CommandNode` 并通过
      `CommandRouter.getRootCommand().addChild(...)` 注册（须在首次 dispatch 之前完成，
      之后命令树会被冻结）。
3. 在服务端关闭前调用：
   ```java
   runtime.shutdown();
   ```
4. 外部应用通过 WebSocket 发送 JSON 请求（含 `api`、`data`、可选 `echo`）。
5. 订阅所需事件：收到的事件是服务端主动推送。

> **迁移提示**：`GlobalContext` 已移除。原本通过它访问的能力改为从 Runtime 实例获取，
> 例如 `runtime.sendEvent(...)`、`runtime.getConfig()`、`runtime.getLogger()`；
> 命令层所需的依赖请从该 Runtime 显式取出后注入（`Config` / `Logger` /
> `WebsocketManager` / 重载动作），且命令树须在 `runtime.start()` 之后构建。
> 命令层**不再**需要 `AbstractPlatformContext`。

### Runtime 配置与恢复

生产环境修改配置文件后调用 `runtime.reload()`。正常重载保留 Config 实例，已创建的工具和路由会读到更新。
解析或校验失败保留旧值和文档。配置提交后，组件更新或端点恢复失败不会撤销已提交的值。
Runtime 在暂停失败时也会尝试恢复已有 Manager。若恢复同时失败，可通过原异常的 `getSuppressed()` 查看。
重载进度消息不保证连接已就绪。关闭后可通过 `getShutdownFailures()` 检查已观察到的清理失败。

`setConfig` 仅供受控工具和测试替换引用，请使用当前注册表并避免与生命周期操作并发调用。
它不会切换连接或更换注册表和文档。默认控制台 API、延迟命令树与新建路由读取当前引用，
Manager 在创建或重启时接收配置。即使在启动前调用 setter，RuntimeUtils 仍持有构造时的实例。
后续重载只更新替换后的实例，旧工具和已建路由仍持有各自的旧引用。

### 可选的平台能力声明

平台上下文可实现 `PlatformCapabilityProvider`，通过 `platformApiSupport()` 返回以默认 API 主名为键的本地声明。
例如 `Collections.singletonMap("send_title", Support.SUPPORTED)`。该方法应能并发读取，只返回已有信息，
不得执行实际命令、查询游戏状态、发起网络探测或等待主线程。旧平台无需改动。

Core 内部按最终注册表收集操作信息。被裁剪的路由不出现，别名共享主名的结果。
未声明、读取声明失败及自定义实现（含同名替换）为 `UNKNOWN`。显式不支持为 `UNSUPPORTED`。
内置 `get_status` 和 `send_rcon_command` 由 Core 实现。配置关闭的命令为 `DISABLED`，保留独立的支持信息。
RCON 已配置启用但未持有已发布的连接时为 `TEMPORARILY_UNAVAILABLE`。
`SUPPORTED` 表示已知支持，不能保证下一次调用成功。WebSocket 总开关单独记录。

### 连接级能力通知

Runtime 在 WebSocket 总开关开启时，为每条新连接异步单播一次 `ServerCapabilitiesEvent`。
正向在 `WsServer.validateHandshake` 通过后提交，反向使用带 `x-self-name`、`x-client-origin` 及可选
`Authorization` 的升级请求，在 `WsClient.onOpen` 才提交。升级被拒绝时不发送。
Core 没有升级后的业务鉴权确认信号。如果对端先接受升级再检查凭据，Core 无法判断后续鉴权结果。
需要此保证的反向对端应在升级前校验，接入时须单独确认。

[ServerCapabilitiesEvent v1 的 JSON Schema](src/main/resources/META-INF/io.github.17theword.queqiao/core/server-capabilities-v1.schema.json)
使用 JSON Schema Draft 2020-12，也随 Core JAR 分发。下面用裁剪过的路由、示例候选版本和未提供本体版本的平台举例。

```json
{
  "event_name": "ServerCapabilitiesEvent",
  "post_type": "notice",
  "sub_type": "server_capabilities",
  "timestamp": 1798761600,
  "server_name": "TestServer",
  "server_type": "spigot",
  "server_version": "1.20.1",
  "schema_version": 1,
  "core_version": "0.8.2-candidate-0123456789abcdef0123456789abcdef01234567",
  "queqiao_version": null,
  "apis": [
    {"name": "broadcast", "aliases": ["send_msg"], "support": "supported", "state": "supported"},
    {"name": "get_world_list", "aliases": [], "support": "unsupported", "state": "unsupported"},
    {"name": "send_title", "aliases": [], "support": "unknown", "state": "unknown"},
    {"name": "send_command", "aliases": [], "support": "unknown", "state": "disabled"},
    {"name": "send_rcon_command", "aliases": [], "support": "supported", "state": "temporarily_unavailable"}
  ]
}
```

- v1 必填项为 `BaseNoticeEvent` 的七个字段、整数 `schema_version` 和数组 `apis`。`timestamp` 单位为秒。
  `server_name`、`server_type`、`server_version` 未知时可为 `null`。`server_version` 始终表示服务端版本。
- `schema_version` 由事件合同维护，只有不兼容变更才递增。软件发布、候选构建及增加可选字段均保持 `1`。
- `core_version` 和 `queqiao_version` 是可选的非空字符串，未知时本实现输出 `null`。旧 v1 事件可缺少任一字段，
  接收方应将缺失与 `null` 同等处理。三个软件版本各自独立，不互相回填。
- `core_version` 取自构建 Core 的 Gradle `projectVersion`，保留候选 SHA 等后缀。
  本体合并打包时请保留 `META-INF/io.github.17theword.queqiao/core/version.txt`，资源缺失或不可读时为未知，不读取外层 JAR Manifest。
- 平台上下文可独立实现 `QueQiaoVersionProvider.getQueQiaoVersion()`，返回当前鹊桥插件或模组版本。
  该方法应支持并发读取本地元数据。旧平台无需改动，未实现、返回空值或抛出运行时异常时 `queqiao_version` 为未知。
- `apis` 按实际注册的 API 主名分组。
  每项的 `name`、`aliases`、`support` 和 `state` 均必填。每个注册主名出现一次，别名无重复，无别名或无路由时使用空数组。顺序无语义。
- `support` 取 `supported`、`unsupported` 或 `unknown`。通常 `state` 与它一致，配置关闭时为 `disabled`，
  启用 RCON 但没有已发布连接时为 `temporarily_unavailable`。未注册的 API 不列出。声明不授予权限，不保证调用结果。
- 事件和 API 条目均允许新增可选字段，接收方应忽略未知字段与未知事件。Schema 校验生产者的枚举值，接收方遇到未知状态按未知处理。
  未识别版本或未收到通知时沿用原有调用流程。通知无需应答，不保证是第一帧，按 `echo` 关联响应。
- 同一物理连接至多尝试一次，失败或队列满时跳过，重连时重新采集。暂停、重载或关闭使旧任务失效，
  已交给发送队列的帧无法撤回。此通知不持续跟踪配置和 RCON 变化。

### 平台适配：实现一次命令调用的上下文

`CommandExecutionContext<NCS>` 的 `NCS` 是 **Native Command Source**（平台原生命令来源）。
平台适配层继承它并持有原生来源；Core 不认识任何平台类型：

```java
public final class XxxCommandExecutionContext
        extends CommandExecutionContext<NativeCommandSource> {

    public XxxCommandExecutionContext(NativeCommandSource nativeSource) {
        super(nativeSource);
    }

    @Override
    public void reply(String message) {
        // 用平台自己的 API 把文本发给 nativeSource
    }

    @Override
    public boolean hasPermission(String permission) {
        // 平台自己的权限判定
    }
}
```

`nativeSource` 是 `public final` 字段，在整次 invocation 内保持不变且不可为 null；
它既是平台适配层的工作对象，也是第三方命令访问平台特有能力时的入口。

## Extension SPI

从 `0.7.0-beta.3` 起，外部附属模块（Addon）可以挂载到**已经存在的** QueQiao Runtime，
并向现有协议系统注册新的 API —— 不需要、也不应该创建第二个 Runtime 或第二套 WebSocket。

扩展只做一件事：贡献 API。

```java
public final class ExampleExtension implements QueQiaoExtension {

    @Override
    public void register(QueQiaoExtensionContext context) {
        context.registerApi(new ExamplePingApi(/* ... */));
    }
}
```

平台宿主负责发现扩展实例，再交给 Runtime 装配：

```java
QueQiaoRuntime runtime = QueQiaoRuntime.create(
        configurer,
        platformContext,
        apiConfigurer,
        discoveredExtensions   // Collection<? extends QueQiaoExtension>
);
```

要点：

- 扩展注册的 API 与内置 API 进入**同一份** API 集合，因此自动复用现有的
  `ProtocolRouter`、`Response`、`echo` 与 WebSocket 传输。
- 注册只发生在启动装配阶段。装配结束后 `QueQiaoExtensionContext` 会被 seal，
  再调用 `registerApi` 抛 `IllegalStateException`。
- 当前仅支持启动装配阶段注册，**不支持**运行期动态注册与卸载。
- 扩展拿不到 `WebsocketManager` / `ProtocolRouter` / 平台上下文——它只能贡献 API，
  不能读取或改写其它 API。
- 不传扩展时使用原来的三参 `create(...)` 即可，行为不变。

> 独立示例项目将在后续提供。

## 接口说明

- `V2` 完整协议：[`ApiFox`](https://queqiao.apifox.cn/)：适用于 鹊桥 `0.3.0` 及以上版本
- `V1` 协议：[`ApiFox`](https://rxylncffzr.apifox.cn)：适用于 鹊桥 `0.2.7` 及以下版本
- `V1` 事件：[`QueQiao GitHub Wiki`](https://github.com/17TheWord/QueQiao/wiki/4.-%E5%9F%BA%E6%9C%AC%E4%BA%8B%E4%BB%B6%E7%B1%BB%E5%9E%8B)适用于 鹊桥 `0.2.7` 及以下版本

## 配置文件说明

文件：[`src/main/resources/config.yml`](./src/main/resources/config.yml)

## Rcon 支持

> Minecraft 原生的远程控制协议，允许通过网络发送命令到 Minecraft 服务器并获取响应。

- 依赖 `org.glavo:rcon-java:3.0`
- 为节约端口资源，直接将 `Rcon` 功能集成在本工具包中。
- 连接地址由 `rcon.host` 指定，默认 `127.0.0.1`（IPv4 回环地址）；支持主机名、IPv4、
  IPv6 字面地址与域名。默认值不使用 `localhost`，因为部分系统会把它优先解析为 `::1`，
  而 Minecraft 的 RCON 通常只监听 IPv4。
- 开放 `send_rcon_command` 接口供外部应用调用。

## 开发与测试

1. 克隆项目

    ```shell
    git clone https://github.com/17TheWord/queqiao-core.git
    ```

2. `JDK`：为支持 `1.7.10` - `1.16.5`（Java 8），项目编译目标为 **Java 8**。
   构建脚本显式设置了 `options.release = 8`，因此误用 `List.of()` 等 Java 9+ API
   会在编译期直接失败，而不会拖到 Java 8 运行时才 `NoSuchMethodError`。

3. 使用 `IDE` 打开项目（推荐 `IntelliJ IDEA`），或使用 `gradlew`。

    ```bash
    ./gradlew.bat test
    ./gradlew.bat build
    ```

## 构建与依赖

- 前往 `Release` 查看版本与构建产物。
- 新版本计划发布到 Maven Central，坐标为 `io.github.17theword.queqiao:core`；首个 Central 版本发布后可直接从 `mavenCentral()` 获取。
- 旧版本仍可使用 GitHub Packages 坐标 `com.github.theword.queqiao:queqiao-tool`，对应仓库凭证配置见 [GitHub Packages 文档](https://docs.github.com/zh/packages)。

Gradle (Kotlin DSL)：

```kotlin
repositories {
    mavenCentral()
}

dependencies {
    implementation("io.github.17theword.queqiao:core:<version>")
}
```

## 社群

- [`Discord`](https://discord.gg/SBUkMYsyf2)

## 许可证

本项目使用 [MIT](./LICENSE) 许可证开源。
