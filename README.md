# 鹊桥工具包

一个用于 Minecraft 服务端（插件 / 模组）与外部应用之间进行实时通信与事件分发的轻量级工具库。

- WebSocket 正反向连接。
- 统一的 JSON 请求 / 响应协议（自定义轻量协议）。
- 游戏内事件实时推送（`聊天`、`加入`、`离开`、`死亡`、`命令`、`成就`/`进度` 等）。
- 消息发送能力（`广播`、`ActionBar`、`Title` & `Subtitle`、`私聊`）。
- `Rcon` 支持。

## 构建与依赖

- Java 8 编译目标。完整 Runtime 仍使用 `io.github.17theword.queqiao:core`，Maven 会传递引入同版本的各个模块。
- 只使用配置功能时可依赖 `io.github.17theword.queqiao:core-config`。手动打包完整 Runtime 时，请按 `core` 的运行时依赖图收集 `core` 和全部 `core-*` 主 JAR，各一份。
- [Releases](https://github.com/17TheWord/queqiao-core/releases) · [历史更新记录](https://github.com/17TheWord/queqiao-core/blob/190ec5ccbc6d940b08aa066a9c47f5d7d0de358f/CHANGELOG.md) · [路线图](./ROADMAP.md)

## 文档

- [快速开发](https://queqiao-docs.pages.dev/development/quick-start/) · [依赖与本地构建](https://queqiao-docs.pages.dev/development/quick-start/init.html) · [开发中文档](https://github.com/17TheWord/queqiao-docs/tree/dev/docs)
- [配置文件](https://queqiao-docs.pages.dev/config/) · [对接指南](https://queqiao-docs.pages.dev/integration/connect.html) · [事件](https://queqiao-docs.pages.dev/events/v2/) · [API](https://queqiao-docs.pages.dev/api/v2/)
- [鹊桥](https://github.com/17TheWord/QueQiao) · [Discord](https://discord.gg/SBUkMYsyf2)

## 许可证

本项目使用 [MIT](./LICENSE) 许可证开源。
