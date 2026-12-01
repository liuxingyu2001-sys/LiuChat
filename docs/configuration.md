## 群组服升级说明

当前跨服协议为 10。新版本可以读取协议 9，但协议 9 的服务端无法读取协议 10 的新消息，须先升级所有后端，再启用混合版本流量。

聊天交互在 `chat.yml`，正则快捷触发在 `shortcut.yml`，Paper Dialog 快捷操作在 `dialogs.yml`，QQ 官方机器人桥接在 `qq.yml`；`config.yml` 控制喇叭、AI、每日聊天记录与跨服（`cross-server.transport`：`proxy` 默认经代理转发，`redis` 改走 Redis pub/sub 直连、空服可收发、断连自动回落）。控制台 / 命令方块通过 `/msg`、`/tell`、`/horn` 发送时以 `config.yml` 的 `console.name`（默认 `控制台`）作为显示名。启动或 `/liuc reload` 自动补全缺失键，不覆盖现有值。物品展示 token 写在 `chat.yml` 的 `item` 段：`[i]` 主手、`[i1]`..`[i9]`/`[i1234]`/`[i1-9]` 快捷栏、`[盔甲]`（`[armor]`）盔甲 4 件、`[副手]`（`[offhand]`）1 件，全部不区分大小写，`item.slots`/`item.armor`/`item.offhand` 可分别关闭；`item.separator`、`item.multi-content`、`item.max-count` 控制多件展示的分隔、2 件以上的紧凑样式与上限。记录写到 `plugins/LiuChat/logs/YYYY-MM-DD.log`。`liuchat.color` 只允许玩家输入颜色/样式标签，不能注入点击指令。CE 表情以发送者权限调用其 CHAT 解析器，图片和悬浮内容会在跨服消息中随占位符快照传递；发送服需要安装 CraftEngine，客户端需加载对应资源包。本服公聊审核通过后会调用 CustomNameplates 的 `ChatManager.onChat` 触发聊天气泡（频道 `Global`）；气泡的显示仍受其 `bubble.yml` 的 `sender-requirements`、`viewer-requirements`、`blacklist-channels`、`max-lines` 等设置控制，不满足条件时正常聊天不受影响。

CustomNameplates API 支持：在 `chat.yml` 独立的玩家节点设置 `text: '&e${nick}'` 和 `image: {type: background, id: bedrock_1, left-margin: 1, right-margin: 1}`；也可用 `type: nameplate` 和对应的铭牌 ID。安装 CustomNameplates 并让客户端加载其资源包后生效；未安装或 ID 不存在时显示原文本。图片节点不能同时包含 `${message}` 或 `${head}`，头像可拆为另一个节点。跨服聊天由接收服使用相同 ID 生成图片，所有子服应安装并配置相同的图片资源。原有 `%nameplates_...%` 变量仍通过 PlaceholderAPI 在发送服预解析。

CMI 同名指令由 `commands.prefer-liuchat: true` 将 `/msg`、`/tell`、`/w`、`/whisper`、`/horn` 转到 `liuchat:` 命名空间；不自动修改服务器 `commands.yml`。`/pm` 不由 LiuChat 注册或重定向。


## 好友与邮件

好友/邮件数据写入 `storage`（SQLite 单服 / MySQL 跨服共享）。以下段落位于共享 `config.yml`，`/liuc reload` 生效：

```yaml
friends:
  enable: true
  max-friends: 100        # 0 = 不限制
  max-requests: 50
  request-expire-hours: 168 # 0 = 永不过期
  page-size: 45
  notify-on-join: true
  join-notify-cooldown-seconds: 300 # 跨服往返/重复上线的提醒冷却；读取共享 last_seen；0 = 每次都提醒

mail:
  enable: true
  expire-days: 30         # 0 = 永不过期
  max-per-player: 100     # 0 = 不限制
  page-size: 45
  max-subject-length: 64
  max-body-length: 2000
  max-attachments: 3
  max-attachment-bytes: 16384
  send-cooldown-seconds: 5
  notify-on-join: true
  allow-self: false
```

启动时自动创建 `friend_link`、`friend_request`、`player_identity`、`mail` 表；已有数据库无需手动迁移。
好友/邮件的物品附件使用 Paper 二进制 ItemStack 序列化，不通过 YAML 反序列化。详见
[好友系统](friends.md) 与 [邮件系统](mail.md)。

## 共享配置

在每台服务器本地的 `plugins/LiuChat/config.yml` 设置：

```yaml
settings:
  shared-config-path: '/mc/shared/liuchat-config'
  shared-skills-path: '' # 留空使用配置目录下的 skills/；也可单独指定共享路径
  auto-reload-config: false
```

目录选择优先级为显式路径、已存在的 `/mc/shared/liuchat-config`、插件本地目录。显式路径不存在时尝试创建，失败会记录警告并回退本地；未指定路径时不会主动创建默认共享目录。路径修改需要重启。共享目录为空时仅复制缺失的内置默认文件，不会迁移或覆盖本地自定义配置，请将需要保留的配置预先放入共享目录。

共享文件包括 `config.yml`、`messages.yml`、`shortcut.yml`、`dialogs.yml`、`reminders.yml` 和 `skills/`。聊天本地屏蔽词属于全服策略，放在共享 `config.yml` 的 `chat-filter` 段。以下文件始终从各子服本地 `plugins/LiuChat/` 读取，不共享，共享目录里的同名文件不会读取、覆盖本地文件或触发重载：`chat.yml`（聊天格式）、`ai.yml`（AI 键/模型/助手/审核/公屏 AI）、`npc-assistants.yml`（Citizens NPC 绑定，NPC ID 每服不同）、`qq.yml`（QQ 官方机器人凭证与桥接目标）。开启自动重载时仍监听这些本地文件。`settings.shared-config-path` 与 `settings.shared-skills-path` 从本地配置读取，修改需重启；`server` 也始终保留本地值，各子服必须使用不同标识。单独指定的 skills 目录同样参与自动监听。

共享配置目录中的 `reminders.yml` 用于定时消息提醒。提醒可使用 `interval-seconds` 或 `times`（二选一），`times` 为指定时刻，`timezone` 控制时区，`days` 使用数字 `1` 到 `7` 分别表示周一到周日，空列表表示每天。共享配置下各子服按同一计划各自本地投递一次，不通过代理转发，因此不会重复；`servers` 可限制子服。

数据库、AI 会话持久化文件仍留在本地。升级到本版首次启动时，旧 `config.yml` 的 `ai` 段会自动迁移：AI 端点/助手/审核等复制到本地 `ai.yml` 并标记 `migrated: true`；屏蔽词、联系方式、IP/域名开关改迁到共享 `chat-filter`（仅当 `config.yml` 还没有 `chat-filter` 段时执行，不覆盖新配置）。之后 AI 配置只从 `ai.yml` 读取、屏蔽词只从 `chat-filter` 读取，`config.yml` 里旧的 `ai` 段不再生效，可自行删除。聊天记录可通过 `chat-log.shared-path` 指向共享目录，插件会按子服标识隔离到 `servers/server-<编码>/`，避免多台服务器并发追加同一个文件；AI 审核默认读取各子服自己的历史，避免重复审核。共享目录需对插件可写，历史本地文件不会自动迁移。共享日志按接收子服保存，跨服聊天可能在不同子服文件中各有一份，汇总时应注意重复记录。

**自动重载默认关闭。** 关闭时修改配置后需在各子服执行 `/liuc reload`。启用时，将实际配置目录中的 `settings.auto-reload-config` 改为 `true` 并执行 `/liuc reload`，之后每 10 秒异步检查上述文件的路径、修改时间和大小，变化后在主线程执行与手动命令相同的重载流程。手动重载会重新记录基线，停用插件时取消监听。开启后也能监听 `skills/` 的新增、修改和删除；YAML 语法错误会在刷新组件前拒绝重载。存储连接和数据库同步间隔仍需重启生效，已有 AI 定时任务每次执行读取当前配置，无需重复创建。

## 定时提醒

在实际配置目录的 `reminders.yml` 设置，例如：

```yaml
enable: true
timezone: 'Asia/Shanghai'
reminders:
  evening:
    enable: true
    times: ['20:00', '22:30']
    days: [1, 2, 3, 4, 5] # 周一至周五；空列表 = 每天
    servers: [] # 所有子服
    permission: '' # 所有玩家
    console: false # true 时控制台也输出提醒
    messages:
      - '&6[提醒] &f记得适当休息！'
```

间隔模式将 `times` 替换为 `interval-seconds: 600`，按 Unix 时间基准每 600 秒触发，所有子服使用同一时间槽，而非从各自启动时刻计时。每个计划的 `messages` 列表按顺序全部发送，支持颜色、渐变、`${server}`、时间变量和按接收玩家解析的 PlaceholderAPI。`days` 只接受整数 `1` 到 `7`。配置修改执行 `/liuc reload`，不重置已有计划的发送进度；首次启动不补发历史提醒，延迟执行最多发送最近一次，不积压刷屏。指定时刻支持 `HH:mm` 或 `HH:mm:ss`；夏令时不存在的时刻跳过，重复的时刻仅发送一次。服务端卡顿可能导致延迟，群组服应同步系统时间并使用相同配置。无需代理或在线玩家承载跨服消息，每台安装本插件的服务器都能独立投递。

共享记录配置示例（实际 `config.yml`）：

```yaml
chat-log:
  shared-path: '/mc/shared/liuchat-records'
```

文件位于 `servers/server-<子服标识UTF-8十六进制>/logs/` 和 `audit-history/`。修改路径后 `/liuc reload` 生效，仅影响后续记录；私聊审核历史可能含敏感信息，请限制共享目录访问权限。审核报告仍保存在各子服本地。

命令格式：`/horn <消息>`，别名 `/lb`；喇叭余额使用 `/lb balance`，管理员发放为 `/horn give <玩家> <数量>`。`horn.message-format`、`horn.title-message-format` 和 `horn.actionbar-message-format` 分别控制聊天、Title 内容、ActionBar 文本，BossBar 使用 Title 内容；控制台跟随聊天格式。三个模板均支持 `${server}`、`${player}`、`${message}` 与时间变量。旧 `horn.format` 只作为缺少专用格式时的兼容回退。禁言及跨服超长消息检查在扣费前执行。

## 时间变量

聊天格式（`chat.yml`）、私聊格式、喇叭模板、定时提醒消息和聊天记录 `chat-log.format` 都可以直接使用时间变量，无需安装 PlaceholderAPI：

| 变量 | 默认输出 | 说明 |
|---|---|---|
| `${time}` | `HH:mm:ss` | 可写 `${time:HH:mm}`、`${time:HH时mm分}` 等自定义 pattern |
| `${date}` | `yyyy-MM-dd` | 可写 `${date:yyyy年MM月dd日}` |
| `${datetime}` | `yyyy-MM-dd HH:mm:ss` | 可自定义 pattern |
| `${year}` `${month}` `${day}` | `2025` `03` `04` | 月/日补零 |
| `${hour}` `${minute}` `${second}` | `13` `05` `09` | 24 小时制，补零 |
| `${weekday}` | `周二` | 周一至周日 |

自定义格式写在冒号后，遵循 `DateTimeFormatter` 模式；无法解析的 pattern 输出为空串，不影响整条消息。提醒使用该计划的 `timezone`，其余场景使用服务器时区。变量在玩家可控文本（昵称、消息正文、跨服占位符）插入之前替换，玩家无法借此注入时间变量。

## 聊天颜色

聊天颜色通过 `/liuc dialog chatcolor` 打开，支持单色和渐变色。单色模式使用第一组红、绿、蓝滑块；渐变模式另外使用结束色的红、绿、蓝三组滑块。红 R、绿 G、蓝 B 分别代表组成颜色的三种原色通道，数值范围都是 0-255。保存后会写入聊天资料，并支持 `<gradient:#1afff0:#2ea4ff>` 格式。也可以用 `/liuc chatcolor <&a|&#RRGGBB|off>` 直接设置，与 Dialog 同一存储格式；输入只允许颜色码（`&a`、`&#RRGGBB`、`&x` 形式、`<gradient:...>` 等），含正文或其他 MiniMessage 标签会被判为格式无效并拒绝，`off` 清除颜色。

## DialogMenu 菜单

安装 [DialogMenu](https://github.com/Usasi103/DialogMenu) 后，LiuChat 会自动把内置菜单写到 `plugins/DialogMenu/menus/liuchat.yml`（首次启用、`/liuc reload` 或 `/liuc menu` 时补齐，**已存在的菜单不会被覆盖**），用 `/liuc menu [页面]` 或 `/dmenu open liuchat` 打开。菜单含两页：`chat`（昵称/冷却/屏蔽数状态、聊天颜色、屏蔽列表、AI 提问、命令帮助按钮）与 `help`（常用命令速查、喇叭余额、最近私聊对象）。

按钮动作只是执行 LiuChat 已有命令（`liuchat dialog chatcolor`、`liuc ignorelist`、`liuchat dialog ai`、`liuc` 等），业务权限仍由 LiuChat 校验；因此未安装 DialogMenu 时只会提示 `menu.unavailable`，其余功能不受影响。状态文字用 `%liuchat_...%` 占位符，需安装 PlaceholderAPI，未装时 DialogMenu 把空值或未解析 token 显示为“未接入”——所以 `%liuchat_recent_contact%`、`%liuchat_horn_balance%` 在没有数据时返回 `-` 而不是空串。

菜单需要 DialogMenu 的配套资源包才能看到完整控件样式；菜单文件可以自由编辑，删掉后会自动重新补一份默认的。相关变量见 [功能一览](features.md) 的 PAPI 变量行。

## ArcMenu 聊天菜单

未装 DialogMenu 时，`/liuc menu [页面]` 会打开 ArcMenu 菜单 `liuchat:chat`。菜单由 LiuChat 启动时
通过 ArcMenu 的 `REGISTERED_MENUS` API 注册（不往 `plugins/ArcMenu/menus/` 写文件，也不会覆盖服主皮肤），
共四页：**状态**（昵称、频道、禁言、冷却、喇叭余额、屏蔽数、最近私聊、AI 开关）、**屏蔽列表**
（最多 8 行，点击条目即取消屏蔽）、**最近联系人**（显示最近私聊对象，可直接回复）、**说明**（命令速查）。
底部固定四个动作：回复 / 忽略 / 频道 / AI，点击后弹出 ArcMenu 输入框，确认后分别执行
`/r`、`/ignore`、`/liuc channel`、`/liuc ask`；好友、邮件按钮执行 `/friend`、`/mail`。
`/liuc menu` 的页面参数支持 `status|ignored|recent|info`（及其中文别名）。

启用条件：**装了 ArcMenu 4.0.x（API 提供 `REGISTERED_MENUS`）**。ArcMenu 4.0.5 起自带
`folia-supported: true` 且不再依赖 ProtocolLib，因此 Paper / Leaf / Folia 都可用。
运行期未安装 ArcMenu 时不会加载任何相关类（`ArcMenuBridge` 不含 API 类型引用，实现类延迟加载），
启动日志会打印未启用的原因。此时聊天里点击玩家名（`chat.yml` 的 `click: '/liuc chat <玩家>'`）
会自动降级成把 `/liuc tell <玩家> ` 填进聊天框，点一下就能直接打字回复；手敲 `/liuc chat <玩家>`
则提示可照抄的私聊命令（`menu.chat-fallback`）。

界面文本全部走 PAPI 变量（`%liuchat_*%`），需要 PlaceholderAPI。首次启用时会把内置菜单写到
`plugins/LiuChat/arcmenu/liuchat-chat.yml`（**已存在不覆盖**，四页以 `---` 分隔），改颜色/尺寸/文案改这个文件即可，
改完 `/liuc reload` 会重建菜单；新定义校验不通过时自动回退到上一次可用的定义，不会把菜单弄丢。
菜单 id 固定为 `liuchat:chat`、`liuchat:chat-ignored`、`liuchat:chat-recent`、`liuchat:chat-info`，
页面里的 `backend` 区域 id（`tab-*`、`act-*`、`ignore-1..8`）由 LiuChat 接管，改名需同步改代码。
业务规则不复制：所有动作都调 LiuChat 已有命令，权限、审核、跨服链路保持原样；
不新增存储，屏蔽/最近联系人来自本服会话状态，切换子服后重新打开菜单即可。

编译期依赖 `com.fentai:arcmenu-api`（从 ArcMenu 4.0.5 提取，jar 与 pom 随仓库提交在 `libs/repo`，
与 SoulSpace-api 同一做法）；升级 ArcMenu 时先核对 `hook/ArcMenuChatMenu.java` 与内置
`arcmenu/liuchat-chat.yml` 的契约测试（`ArcMenuMenuTest`）。

## 私聊格式

私聊独立格式配置在 `chat.yml` 的 `private.to.format`（发送者回显）和 `private.from.format`（接收者显示），每个节点与公共聊天一样支持 `text`、`hover`、`click`、`clickSuggest`、`url` 和图片。`${player}`/`${nick}` 表示发送者，`${target}` 表示接收者，`${message}` 为正文；`private.enable: false` 恢复 `messages.yml` 的旧文本样式。跨服私聊发送者的昵称、UUID、世界与占位符快照随消息发送，接收服无需发送者在线。跨服在线名单在加入、退出时同步，并每分钟刷新；失联子服的名单约 150 秒后过期，供 `/tell`、`/msg` 等命令补全。**当前跨服协议为 10，所有子服须一起更新**。新版本可以接收协议 9，但旧版无法接收协议 10。新协议携带签名覆盖的唯一消息 ID，Redis 应答丢失后代理回落产生的重复包在接收端去重（最多 8192 条、有效期 2 分钟）；连续发送相同内容不会误判。私聊重复请求仅补发回执，不再次显示或记日志。缓存过期、容量淘汰或重启后不保证去重，断线期间的 Pub/Sub 消息不补发。
