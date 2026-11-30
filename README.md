# LiuChat

[![Maven CI](https://github.com/liuxingyu2001/LiuChat/actions/workflows/maven.yml/badge.svg)](https://github.com/liuxingyu2001/LiuChat/actions/workflows/maven.yml)

Paper / Leaf / Folia 1.21+ 聊天插件（Java 21）。好友/邮件界面内置 [Sparrow UI](https://github.com/Catnies/sparrow-ui)（Apache-2.0，已 relocate）。当前使用 Paper 1.21.11 API 编译；1.21 早期小版本尚未验证，部分功能可能需要较新版本。

> **前置插件**：必须安装 **LiuLib 1.0.5+**。LiuChat 的物品字节编解码、文本与调度器复用 LiuLib 的共享实现；缺少 LiuLib 时服务端会按 `depend` 拒绝加载本插件。LiuChat 仍保留自己的 JDBC/Redis 实现以兼容现有数据与跨服协议。
>
> 聊天物品展示与邮件附件的物品直接来自玩家手持物品，经 LiuLib `ItemCodec` 完整序列化/反序列化（CE/NBT/PDC 全保真），不读取配置里的物品字符串，因此没有 `lib:` 物品库引用入口，也未声明 `liuitemlib` 软依赖。

- **平台**：完整物品悬浮及 Dialogs 使用 Paper API；好友/邮件使用 Sparrow UI 的箱子窗口与铁砧输入；内置调度器兼容层，同一份 jar 在 Paper / Leaf 与 Folia 上均可运行（`folia-supported: true`）
- **存储**：SQLite（单服）/ MySQL（跨服共享），驱动经 plugin.yml `libraries` 由 Paper 自动下载；数据库层与 Redis 协议保持 LiuChat 自有实现，升级 LiuLib 不会改变已有表结构
- **跨服**：BungeeCord plugin messaging（BungeeCord / Velocity 均原生支持，当前协议 10）；可选 `cross-server.transport: redis` 改走 Redis pub/sub（手写 RESP 零依赖，空服可收发，失败自动回落代理）
- **必装依赖**：LiuLib 1.0.5+
- **可选依赖**：PlaceholderAPI、CustomNameplates、CraftEngine、SoulSpace、Citizens、DialogMenu、ArcMenu 4.0.x；未安装时基础聊天可用

## 功能一览

聊天格式化（hover/click 节点）、物品与头像快照（`[i]` 与多件展示 `[i12]`/`[i1-9]`/`[盔甲]`/`[副手]`、潜影盒/收纳袋预览）、灵魂空间戒指只读预览、公屏 AI 聊天、@ 提及、全服喇叭（控制台可用）、快捷触发、屏蔽与昵称、跨服聊天与跨服私聊（回执式送达确认，控制台可用）、定向私密投递 API、禁言与 MySQL 跨服共享禁言、聊天冷却、重复检测、颜色权限、PAPI 变量（含菜单用的屏蔽数/最近私聊/喇叭余额/冷却）、AI 聊天审核与多助手问答、每日聊天日志、聊天菜单界面（`/liuc menu`：DialogMenu 内置菜单，或 ArcMenu 聊天菜单 `liuchat:chat`，均为软依赖）、QQ 官方机器人 WebSocket 双向聊天桥接（群聊/私聊/频道，断线重连与被动回复）、好友系统与离线邮件系统（Sparrow UI 主界面直接展示好友与离线好友最近在线时间、好友左键直接传送（也可 `/friend tp <好友名>`，跨服经 HuskHomes）、发件箱/回复/阅读时间/撤回/独立删除、铁砧输入、物品附件、跨服共享与公开 API/事件）。

详见 [docs/features.md](docs/features.md)。

## 文档

| 文档 | 内容 |
|---|---|
| [频道与外部 API](docs/channels.md) | 频道范围、权限、命令、PAPI 与 Java API/事件 |
| [功能一览](docs/features.md) | 全部功能的详细说明 |
| [命令](docs/commands.md) | 命令列表、权限、部署提示 |
| [配置要点](docs/configuration.md) | 各配置文件、聊天颜色、私聊格式 |
| [AI 功能](docs/ai.md) | 聊天审核、AI 助手、会话与省 token |
| [好友系统](docs/friends.md) | 双向好友、最近在线、请求/上限、上线通知与 API |
| [邮件系统](docs/mail.md) | 离线邮件、物品附件、领取/过期与 API |
| [QQ 官方机器人](docs/qq.md) | WebSocket 双向聊天桥接、intents、目标 ID 与排查 |
| [跨服](docs/cross-server.md) | 跨服私聊链路、Velocity 兼容性、部署清单 |
| [插件 API](docs/api.md) | 公告/私密投递、`FriendApi`、`MailApi` |
| [架构](docs/architecture.md) | 包结构与关键设计 |
| [ArcMenu 接入](docs/arcmenu.md) | 4 页聊天菜单的注册/区域/输入框约定、Phase 0 实测结论与限制 |
| [路线图](docs/roadmap.md) | 开发计划 |
| [端到端验收](docs/e2e-acceptance.md) | 实际代理、双后端、客户端验收矩阵与发布门禁 |

## 构建

```bash
mvn clean package
# 产物: target/Liu-LiuChat-<项目版本>.jar（含单元测试）
```

CI（`.github/workflows/maven.yml`）在 push / pull request 时以 Java 21 执行 `mvn -B clean verify`（编译、单元测试、打包）。

公共仓库取不到的构建期依赖（LiuLib、ArcMenu-api、SoulSpace-api）已连同 jar/pom 按 Maven 目录结构提交在 `libs/repo`，并在 `pom.xml` 里注册为本地 file 仓库。因此**不需要先手动安装 LiuLib**，干净环境与 CI 直接 `mvn clean package` 就能解析；升级这些依赖的版本时，记得把对应 artifact 一起 vendor 进 `libs/repo`。

## 开源协议

LiuChat 使用 [MIT License](LICENSE) 发布。你可以自由使用、复制、修改和分发本项目，但必须保留版权声明和许可证文本。Paper、Leaf、Adventure、SQLite JDBC、MySQL Connector/J、PlaceholderAPI 以及服务器中安装的其他可选插件均按各自项目的许可证提供，不因 LiuChat 使用 MIT License 而改变其许可证。
