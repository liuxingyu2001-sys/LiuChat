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
- **可选依赖**：PlaceholderAPI、CustomNameplates、CraftEngine、SoulSpace、Citizens、DialogMenu；未安装时基础聊天可用

## 功能一览

聊天格式化（hover/click 节点）、物品与头像快照（`[i]` 与多件展示 `[i12]`/`[i1-9]`/`[盔甲]`/`[副手]`、潜影盒/收纳袋预览）、灵魂空间戒指只读预览、公屏 AI 聊天、@ 提及、全服喇叭（控制台可用）、快捷触发、屏蔽与昵称、跨服聊天与跨服私聊（回执式送达确认，控制台可用）、定向私密投递 API、禁言与 MySQL 跨服共享禁言、聊天冷却、重复检测、颜色权限、PAPI 变量（含菜单用的屏蔽数/最近私聊/喇叭余额/冷却）、AI 聊天审核与多助手问答、每日聊天日志、DialogMenu 聊天菜单（`/liuc menu`）、QQ 官方机器人 WebSocket 双向聊天桥接（群聊/私聊/频道，断线重连与被动回复）、好友系统与离线邮件系统（Sparrow UI 主界面直接展示好友与离线好友最近在线时间、好友左键直接传送（也可 `/friend tp <好友名>`，跨服经 HuskHomes）、发件箱/回复/阅读时间/撤回/独立删除、铁砧输入、物品附件、跨服共享与公开 API/事件）。

默认点击公屏正文、私聊正文或私聊对方名字，聊天框会预填 `/liuc tell 玩家 `（末尾有空格），直接输入消息即可。点击公屏名字仍执行 `/tpa 玩家`。详见[点击私聊](docs/configuration.md#点击私聊)和[功能一览](docs/features.md)。

## 公屏图片验证（可选）

默认关闭。在 `config.yml` 设置 `chat-verification.enable: true`，然后执行 `/liuc reload`。请先在测试子服试用。

- 未验证的玩家可照常进服、游玩、私聊；公开频道（全服、本服、世界、附近及对应 API）与玩家喇叭在发送前拦截，限制接收权限的频道和成员频道不受影响，验证前不消耗喇叭次数。控制台公告不变。
- `/liuc verify` 显示临时原版地图，`/liuc verify <五位数字>` 提交，`/liuc verify refresh` 换图。地图不需要资源包，不覆盖玩家物品；副手和快捷栏都满时请腾出一个空位。答对后请自己重发原消息。
- 管理员（权限 `liuchat.verify.reset`，默认 OP）运行 `/liuc verify reset <玩家名或UUID>` 可清除单人的验证状态，控制台也可执行。当前子服立即清除；同一 MySQL 的其他子服通常在一个 10 秒同步周期内更新。免验证权限不变。Tab 会补全 `refresh`、有权限时的 `reset` 及在线玩家名，不补全验证码。
- 图片码 90 秒过期，累计错 5 次暂缓 30 秒；换图不清空错误次数。服务器只通过地图下发像素，不将答案写进提示、地图名称或物品描述。玩家提交指令的记录仍取决于代理、服务端和日志插件的设置。
- 验证结果按 UUID 存入现有 SQLite/MySQL；子服使用同一 MySQL 与一致的玩家 UUID 时可共享结果，无需改跨服协议。数据库不可用时仅本次连接生效。管理员默认有 `liuchat.verify.bypass`，用普通玩家测试。
- 安装支持代码注册菜单的 ArcMenu Premium（已核对 4.0.5 API）时，`chat-verification.arcmenu: true` 优先打开数字键盘。Touch 不需要资源包：准星对准按钮后，左键或右键都能操作；已启用 Mouse 的玩家可用光标。图样和按钮同屏，不发背包地图。数字键顺序每道题打乱，只有确认才提交；换题不重置尝试次数。菜单不可用时回退原版地图与提交指令。
- 面板默认比例为 `chat-verification.arcmenu-pixels-per-block: 50`，有效范围 44–100。数值越小面板越大，例如 `46` 更大、`56` 更小。修改后执行 `/liuc reload`，不用重新打包。
- ArcMenu 路径只接当前玩家当前题目的左键或右键回调，不通过隐藏玩家命令传数字；屏幕上的题图由原版字形拼成，不下发整串答案文本。但客户端仍能分析图形，随机键位不保证挡住识图脚本。CE 不需要新增资源包内容。可在现有主菜单加 `player: liuc verify` 入口，不需要替换原菜单。
- 测试服验收：用非 OP 玩家拒绝资源包进入，从首次公屏的提示打开键盘，检查图案和按键是否清晰；再试退格、确认、换题、关闭后重开及超时。最后关闭 ArcMenu，确认地图回退不会覆盖满背包中的物品。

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
| [路线图](docs/roadmap.md) | 开发计划 |
| [端到端验收](docs/e2e-acceptance.md) | 实际代理、双后端、客户端验收矩阵与发布门禁 |

## 构建

```bash
mvn clean package
# 产物: target/Liu-LiuChat-<项目版本>.jar（含单元测试）
```

CI（`.github/workflows/maven.yml`）在 push / pull request 时以 Java 21 执行 `mvn -B clean verify`（编译、单元测试、打包）。

公共仓库取不到的构建期依赖（LiuLib、SoulSpace-api）已连同 jar/pom 按 Maven 目录结构提交在 `libs/repo`，并在 `pom.xml` 里注册为本地 file 仓库。因此**不需要先手动安装 LiuLib**，干净环境与 CI 直接 `mvn clean package` 就能解析；升级这些依赖的版本时，记得把对应 artifact 一起 vendor 进 `libs/repo`。

## 开源协议

LiuChat 使用 [MIT License](LICENSE) 发布。你可以自由使用、复制、修改和分发本项目，但必须保留版权声明和许可证文本。Paper、Leaf、Adventure、SQLite JDBC、MySQL Connector/J、PlaceholderAPI 以及服务器中安装的其他可选插件均按各自项目的许可证提供，不因 LiuChat 使用 MIT License 而改变其许可证。
