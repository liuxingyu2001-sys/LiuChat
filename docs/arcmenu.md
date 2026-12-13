# LiuChat × ArcMenu 接入记录

> **已归档**：本文仅记录旧版实现。当前版本已移除 ArcMenu 接入及 `/liuc chat` 命令。现行用法见 [DialogMenu 菜单](configuration.md#dialogmenu-菜单) 和 [点击私聊](configuration.md#点击私聊)。

- 时间跨度：2026-11-28 23:08 → 2026-11-30 21:20
- 涉及服务端：`/mc/99`（Leaf 26.2）、`/mc/redstone`（Folia 26.3）
- 涉及插件：ArcMenu 4.0.3 / 4.0.5、LiuChat 0.9.7 → 0.9.8、LiuLib 1.0.5
- 仓库：`git@github.com:liuxingyu2001-sys/LiuChat.git`，分支 `main`
- 最终提交：`f28cfac feat: ArcMenu 聊天界面改为 4 页菜单注册（0.9.8）`

> 本文是 0.9.8 接入 ArcMenu 的完整过程记录：排查、方案、Phase 0 实测结论、实现与验证，
> 以及踩坑与限制。日常使用请看 [configuration.md](configuration.md) 的「ArcMenu 聊天菜单」一节。

---

## 0. 摘要

| # | 事件 | 状态 |
|---|---|---|
| 1 | `/mc/99` ArcMenu `reload all` 报 `Tooltip skin background does not exist: /ce/topaz_background.png` | 已修复并验证（menus=31） |
| 2 | `/mc/redstone` ArcMenu 动画校验失败（shop 菜单缺失 / main.yml 改过节点） | 已修复并验证（menus=30, bindings=663） |
| 3 | LiuChat 接入 ArcMenu 的完整方案确认 | 已确认（7 项决策，第 5 项待定） |
| 4 | Phase 0：ArcMenu 4.0.5 API 黑盒验证 | 完成（注册/点击/输入/reload 语义全部确认） |
| 5 | LiuChat 0.9.8 实现（4 页菜单 + 区域处理器 + 输入框 + PAPI） | 已完成、362 单测通过 |
| 6 | 提交并 push | 已推送 `f28cfac` → `origin/main` |
| 7 | 生产部署（用户重启 redstone） | 21:15 注册成功，待游戏内验收 |

---

## 1. `/mc/99`：ArcMenu 资源包构建失败

### 现象

```
[23:08:14 INFO]: ArcMenu>> Reloading...
[23:08:14 INFO]: ArcMenu>> Resource-pack build failed: Tooltip skin background does not exist: /ce/topaz_background.png. Existing resources and menus were kept.
```

### 诊断

- `plugins/ArcMenu/tooltip.yml` 的 `mouse.skin` / `touch.skin` 引用 `/ce/topaz_background.png`（即 `plugins/ArcMenu/images/ce/topaz_background.png`）。
- `plugins/ArcMenu/images/` **目录为空**，但 jar 内自带这些默认图。
- 同时 `menus/`、`dialogs/`、`animations/`、`effects/` 默认资源也缺失，导致日志里还有：
  `menus: Exactly one menu must have main-menu: true; found none`

### 处理

从 `plugins/ArcMenu-4.0.3.jar` 补齐缺失默认资源，使用 `cp -n`（不覆盖已有自定义文件）：

- `images/ce/topaz_background.png`、`images/ce/topaz_frame.png`
- `images/mouse/{mouse,choose}.png`、`images/arc/{logo.png,arcmenu.gif}`
- `menus/default/**`、`dialogs/default/**`、`animations/**` + `animations.yml`、`effects/rtp-*`

保留自定义：`config.yml`、`tooltip.yml`、`offset.yml`、`menus/painting-palette.yml`、`effects/painting-tutorial*`、`languages/*`。

### 验证（RCON 执行 `arcmenu reload all`）

```
ArcMenu>> Loaded 30 menus and 663 animation bindings ...
ArcMenu>> Menus: collection, ... main, ... shop, teleport, painting-palette
ArcMenu>> Dialogs: codex, codex-2, feedback, main, notice, notice-2, prefs, quick, rules, rules-2, stats, welcome
ArcMenu>> M6 | menus=31 animation bindings=669 images=6 templates=0 ...
generated/arcmenu-resourcepack.zip 生成，CraftEngine 注册成功
```

### 经验

- 默认资源没有被解压出来时，`/arcmenu reload all` 会整包失败（连菜单一起保留旧目录）。
- 自写了一个 Python RCON 客户端，第一次失败原因是**忘记写长度前缀**：
  正确帧 = `int32 length` + `int32 requestId` + `int32 type` + payload + `\0\0`，
  其中 `length = 4 + 4 + len(payload) + 2`。

---

## 2. `/mc/redstone`：ArcMenu 动画校验失败

### 现象（两次，逐层暴露）

```
ArcMenu>> animations.yml validation failed. Existing menus, animations, and sessions were kept.
ArcMenu>> /mc/redstone/plugins/ArcMenu/animations/shop.yml: Package animation references a nonexistent menu /mc/redstone/plugins/ArcMenu/menus/default/main.yml
```

补齐 shop 菜单后再次 reload 暴露真正问题：

```
ArcMenu>> animations/main.yml.menus.main.tracks: Target t-shop-frame of track h-main-t-shop-frame is not in menu main
```

### 诊断

1. `menus/default/shop/`（22 个商店菜单）在运行期被删掉，而 `animations/shop.yml`（与 jar 默认完全一致）仍绑定它们。
2. `menus/default/main.yml` 已被用户改过（21882 字节 vs 默认 24559，`shop` 按钮换成了 `help`），但 `animations/main.yml` 仍是默认版，仍给 `t-shop-*` 节点绑动画。

### 处理

1. 从 `ArcMenu-4.0.5.jar` 补回 `menus/default/shop/**`（`cp -n`，不覆盖已有）。
2. 修改 `animations/main.yml`：从 `menus.main.tracks` 移除 6 条已不存在节点的绑定
   （`h-main-t-shop-frame/face/bar/title/icon`、`in-main-shop`），轨道定义保留，便于以后加回商店按钮。
   备份：`animations/main.yml.bak-20261129-135329`。
3. 通过 `screen -S rs -X stuff $'arcmenu reload\n'` 注入控制台执行（注入前先 `hardcopy` 确认处于空提示符）。

### 验证

```
ArcMenu>> Loaded 30 menus and 663 animation bindings; old menus, tracks, and previews were closed.
ArcMenu>> Loaded 3 Effect projects.
ArcMenu>> Loaded 12 dialogs.
ArcMenu>> M6 | menus=30 animation bindings=663 images=6 ...
```

> 说明：该服务器后续被用户重构成 `rs-nav-*` 自定义菜单体系，上述默认补回文件已被新的工作覆盖，本次记录仅保留诊断与处理方法。

---

## 3. LiuChat 接入 ArcMenu：方案确认

### 3.1 现状核查（改造前）

| 位置 | 现状 |
|---|---|
| `hook/ArcMenuBridge.java` | 门槛：`ArcMenu` **且** `ProtocolLib` 存在、且非 Folia |
| `hook/ArcMenuWorkspace.java` | Application API 注册 `liuchat:chat`（`registerApplication`） |
| `hook/ChatWorkspaceSession.java` | 每行一个 `TextDisplay`，滚轮/右键，3 页 |
| `MenuCommand` | 优先级 DialogMenu → ArcMenu 工作区 → `menu.unavailable` |
| 文档 | 仍写「需要 ProtocolLib」「非 Folia」「`open-app: liuchat:chat`」 |

### 3.2 ArcMenu 4.0.5 的实际能力（jar 实测）

- `plugin.yml`：`folia-supported: true`，`softdepend` 中**没有 ProtocolLib**，jar 内无 `com/comphenix` 引用。
- API 能力（`ArcMenuCapability`）：`REGISTERED_MENUS`、`INLINE_TEXT_INPUT`、`APPLICATION_SESSIONS`、`POINTER_ATTACHMENTS`、`GUI_SCALE_CANVAS` 等。
- 菜单 YAML 支持：`%papi%`（文本/条件/`command:`）、`{meta:...}`、`type: Arcitx` 原生输入框、动作动词
  `animate / stop-animation / sound / set-meta / remove-meta / dialog / command / open / console / tell / effect / delay`。
- **没有 `open-app`**：旧文档里「YAML 反向跳进 Application」在 4.0.5 上不成立。

### 3.3 目标环境

`/mc/redstone` = Folia 26.3 + ArcMenu 4.0.5 + LiuChat 0.9.7，**无 ProtocolLib、无 DialogMenu**
→ 旧逻辑下 `/liuc menu` 必然走 `menu.unavailable`。

### 3.4 方案对比

| 维度 | 现有 Application | 方案 A：ArcMenu 菜单 | 方案 B：纯 YAML+PAPI | 方案 C：升级 Application |
|---|---|---|---|---|
| Folia | 代码硬禁用 | 可用（ArcMenu 在 Folia 上已验证） | 可用 | 未验证 |
| ProtocolLib | 需要 | 不需要 | 不需要 | 需要 |
| 输入模式 | 仅鼠标 | touch/mouse/vision | touch/mouse/vision | 仅鼠标 |
| 皮肤 | 硬编码 | 可编辑 YAML | 可编辑 YAML | 硬编码 |
| 输入框 | 无 | `Arcitx` / `TextInput` | 无 | 无 |

**选定：方案 A**（ArcMenu 菜单负责渲染/输入，LiuChat 负责数据与动作）。

### 3.5 用户确认的 7 项决策

| # | 决策 | 结果 |
|---|---|---|
| 1 | 范围 | 只做 `/mc/redstone` |
| 2 | id 与风格 | `liuchat:chat` + 沿用 `rs-nav-*` 夜间风 |
| 3 | 旧 Application | 直接删除 |
| 4 | 功能范围 | 状态 / 屏蔽 / 最近 + 好友 / 邮件 / 频道切换 / AI 入口 |
| 5 | 最近联系人 | **未定**（维持 1 条 or 扩到 8 条）→ 本次维持 1 条 |
| 6 | 菜单落地 | LiuChat 内置注册 |
| 7 | 入口 | 只 `/liuc menu` |

---

## 4. Phase 0：ArcMenu 4.0.5 API 黑盒验证

### 4.1 手段

- 在 `/tmp/amspike` 用 `/mc/99/leaf-26.2-123.jar` + `libraries` 软链起一个隔离临时服（端口 25598 / RCON 25599）。
- 只放 `ArcMenu-4.0.5.jar` + 一个自写探针插件 `ArcMenuSpike`（`javac --release 21` 编译，classpath 为服务器 `libraries` + ArcMenu jar）。
- 探针遍历各种 `register` 参数组合、注册区域处理器、调用 `state()/textInput()/sessions()`、触发 `reload()` 并打印结果。
- 生产/其他子服未参与（唯一一次误连生产共享配置详见 §9）。

### 4.2 结论

| 问题 | 实测结论 |
|---|---|
| 注册签名 | `api.menus().register(plugin, "namespace:path", yamlText)` ✅（4 参重载的第 3 个参数不是 YAML，不用） |
| 菜单 id | 注册 id 必须 `namespace:path`，否则 `IllegalArgumentException: Registered menus must use namespace:path, such as myaddon:shop` |
| YAML `id:` | 只能小写字母/数字/下划线/连字符（`liuchat:chat` 会被拒：`Use lowercase letters, digits, underscores, or hyphens`） |
| 元素唯一性 | 前端节点与后端区域 id 必须全局唯一（`Duplicate element ID`） |
| 输入框 | `type: Arcitx` 的 `text:` 必须指向**前端 text 节点**；meta 键为 `input-<区域id>` |
| 区域处理器 | `registerRegionHandler(plugin, menuId, regionId, handler)` ✅；重复注册抛 `A business handler is already registered for menu/region`；区域 id 会转小写 |
| 子 API | `state()/textInput()/sessions()/availability()` 均为真实实现 |
| `apiVersion()` | 返回 **1**（日志里的 `v12` 是编辑器协议）→ 用 `capabilities().contains(REGISTERED_MENUS)` 判断 |
| reload | `api.menus().reload()` 后**第三方注册仍在**（`isRegistered=true`）；用探针复验：`liuchat:chat is already registered by LiuChat` |
| 重复注册 | 抛 `Menu liuchat:chat is already registered by <插件>`；需先 `unregister()` |
| `update(id, x, bool)` | 各种参数组合都报 `Must be a YAML object`，语义不明 → **不使用** |
| `open` | 需要非空 `Player`，返回 `ArcMenuOpenRequest`，可 `isAccepted()`/`cancel()` |

---

## 5. 实现（LiuChat 0.9.8）

### 5.1 文件级改动

**删除**

- `hook/ArcMenuWorkspace.java`
- `hook/ChatWorkspaceSession.java`
- `hook/WorkspaceModel.java`
- `test/.../hook/WorkspaceModelTest.java`

**新增**

- `hook/ArcMenuChatMenu.java`：注册 4 页菜单 + 区域处理器 + 输入框 + 刷新 + 兜底重注册
- `resources/arcmenu/liuchat-chat.yml`：4 页菜单（以 `---` 分隔）
- `test/.../hook/ArcMenuMenuTest.java`：菜单契约测试
- `libs/repo/com/fentai/arcmenu-api/4.0.5/`：从 ArcMenu 4.0.5 提取的 API（jar + pom + sha1）

**修改**

- `hook/ArcMenuBridge.java`：门槛改为「ArcMenu 已启用 + 具备 `REGISTERED_MENUS`」，去掉 ProtocolLib / Folia 限制，新增 `unavailableReason()` 供启动日志
- `hook/ChatWorkspace.java`：`Deps` 新增 `notify()` / `rawMessage()`；新增 `default void reload()`
- `hook/LiuChatWorkspaceDeps.java`：接入 `MessageManager`
- `hook/LiuChatExpansion.java`：新增 `%liuchat_ignore_1%` ~ `%liuchat_ignore_8%`（空位 `-`）
- `command/MenuCommand.java`：tab 补全增加 `status|ignored|recent|info`；更新注释
- `LiuChat.java`：注册流程改用新桥；`/liuc reload` 时重建菜单
- `resources/messages.yml`：新增 `menu.no-recent`、`menu.input-*`、`menu.input-unavailable`，更新 `menu.unavailable/failed`
- `resources/plugin.yml`：`softdepend` 去掉 `ProtocolLib`
- `pom.xml`：`arcmenu-api` 0.1.0-SNAPSHOT → **4.0.5**；版本 0.9.7 → **0.9.8**
- 文档：`README.md`、`docs/{architecture,commands,configuration,features}.md`

### 5.2 运行时机制

**菜单**

- 4 个 id：`liuchat:chat`（状态）、`liuchat:chat-ignored`（屏蔽）、`liuchat:chat-recent`（最近）、`liuchat:chat-info`（说明）。
- 画布 272×153，夜间风配色 `#0B1017 / #121820 / #0E131A / #22303F / #E8EEF5 / #8FA0B3`，字体 `minecraft:default`。
- 左侧 4 个页签、内容区、底部固定按钮（回复/忽略/频道/AI）+ 好友/邮件。

**数据与动作**

| 区域 id | 行为 |
|---|---|
| `tab-status` / `tab-ignored` / `tab-recent` / `tab-info` | 先 `api.menus().open(...)` 切页；被拒绝则返回 `CONTINUE_YAML`，交给 YAML 的 `open:` |
| `ignore-1..8` | 按索引取 `Deps.ignored()` 的名字 → 取消屏蔽 → `api.refresh(player)` |
| `act-reply` | ArcMenu 输入框 → `player.performCommand("r <文本>")` |
| `act-ignore` | 输入框 → `/ignore <玩家>` |
| `act-channel` | 输入框 → `/liuc channel <频道>` |
| `act-ai` | 输入框 → `/liuc ask <问题>` |
| `friend` / `mail` | YAML `command: friend` / `command: mail` |
| `close` | YAML `close` |

输入框用 `ArcMenuTextInput.request(plugin, player, new ArcMenuTextInputOptions(title, "", max, null), listener)`；
回调可能不在玩家区域线程，统一 `Schedulers.runFor(plugin, player, ...)` 切回；只有 `SUBMITTED` 才执行。
客户端不支持 `INLINE_TEXT_INPUT` 时提示改用命令，不静默失败。

**菜单文件**

- 首次启用把内置资源写到 `plugins/LiuChat/arcmenu/liuchat-chat.yml`（已存在不覆盖）。
- `/liuc reload` → 重新读取该文件 → 重新注册；新定义校验失败自动回退到上一次可用定义。
- 监听 `ArcMenuCatalogChangedEvent`：若注册丢失则按登记 YAML 补回（4.0.5 实测不会丢，属兜底）。

---

## 6. 验证

### 6.1 单测

```
mvn test
Tests run: 362, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

新增 `ArcMenuMenuTest` 覆盖：4 页 id、每页元素 id 唯一（前端节点 + 后端区域）、`ignore-1..8` 齐全、
页面跳转目标合法、菜单里用到的 `%liuchat_*%` 必须在白名单内。

> 该测试曾抓到一个真实问题：屏蔽页前端文本节点与后端区域同名 `ignore-N`，ArcMenu 直接报
> `Duplicate element ID`，已改名为 `ig-txt-N`。

### 6.2 临时服（隔离配置）

| 场景 | 结果 |
|---|---|
| LiuChat 启用 | `已安装默认 ArcMenu 聊天菜单: plugins/LiuChat/arcmenu/liuchat-chat.yml` + `已注册 ArcMenu 聊天菜单 4 页（入口 liuchat:chat）` |
| 4 份 YAML 注册 | `VERIFY ok liuchat:chat / -ignored / -recent / -info` |
| 区域处理器注册 | 19 个区域 × 4 页全部注册成功，无冲突 |
| `/liuc reload` | 日志再次出现「已注册 ArcMenu 聊天菜单 4 页」，无异常 |
| `/arcmenu reload all` | 探针：`liuchat:chat still registered -> Menu liuchat:chat is already registered by LiuChat` |

### 6.3 生产（/mc/redstone，用户 21:15 重启）

```
[21:15:32] [LiuChat] 已安装默认 ArcMenu 聊天菜单: plugins/LiuChat/arcmenu/liuchat-chat.yml（可编辑，改完 /liuc reload 生效）
[21:15:32] [LiuChat] 已注册 ArcMenu 聊天菜单 4 页（入口 liuchat:chat）
[21:15:32] [PlaceholderAPI] Successfully registered internal expansion: liuchat [0.9.8]
[21:15:35] ArcMenu>> Registered ArcMenu resource pack ...（CraftEngine 校验通过）
[21:15:35] ArcMenu>> Shader check passed
```

- 21:16:12 / 21:20:08 玩家 `Rosesunfading` 执行 `/liuchat menu`，日志无异常。
- 待用户确认的只剩**游戏内观感与交互**（页签、输入框、取消屏蔽等，见测试说明清单）。

---

## 7. 交付物与部署

```
/mc/redstone/plugins/update/
├── Liu-LiuChat-0.9.8.jar          # 已由用户移动到 plugins/（21:15 重启生效）
├── LiuChat-0.9.8-arcmenu.diff     # a47c815..f28cfac 完整补丁
├── LiuChat-0.9.8-测试说明.md       # 日志预期 / 11 条测试清单 / 回滚
└── LiuChat-0.9.8-会话记录.md       # 本文
```

部署：把 jar 放到 `plugins/` 替换旧版 → 重启。**不需要**额外执行 `/arcmenu reload`（LiuChat 启用时自行注册）。

回滚：停服 → 换回 `Liu-LiuChat-0.9.7.jar` →（可选）删 `plugins/LiuChat/arcmenu/liuchat-chat.yml` → 启动。

### Git

```
f28cfac  feat: ArcMenu 聊天界面改为 4 页菜单注册（0.9.8）
a47c815  build: 私有依赖随仓库 vendor，修复 CI 依赖解析失败
-> origin/main (a47c815..f28cfac)
```

---

## 8. 已知限制与待办

- **最近联系人仍只有 1 条**（决策 #5 未定）。如需 8 条：改 `TellService` 的内存结构（不动数据库）并新增
  `%liuchat_recent_1..8%`，再在 `liuchat-chat-recent.yml` 加行即可。
- 屏蔽页固定 8 行，超过 8 人只显示前 8 个（`/liuc ignorelist` 可看全部）。
- 菜单 id 固定 `liuchat:chat*`；若其他插件占用同名 id，启动日志会报 `already registered by ...`。
- 菜单 `backend` 区域 id（`tab-*`、`act-*`、`ignore-1..8`）由 Java 接管，改名需同步改 `ArcMenuChatMenu`；
  只改颜色/尺寸/文案不需要改代码。
- `%liuchat_*%` 显示为原样 → 检查 PlaceholderAPI 是否安装、`liuchat` expansion 是否注册成功。

---

## 9. 事故与副作用记录

1. **误重启三个生产子服**：在本地临时服收尾时执行 `pkill -f "leaf-26.2-123.jar"`，该命令行同时匹配
   `/mc/99`、`/mc/fb`、`/mc/zy`，三个服的 `2.sh` 循环在约 10 秒内自动拉起。
   已核对：端口恢复监听、日志正常、`/mc/redstone`（Folia）未受影响；玩家有一次瞬断。
   后续统一改为「按 `/proc/<pid>/cwd` 精确定位临时服进程」再 kill。
2. **临时服误用生产共享配置**：第一次临时服测试自动检测到 `/mc/shared/liuchat-config`，
   把本次新增的 6 个 `menu.*` 语言项**合并**进了该目录的 `messages.yml`（`ConfigDefaults.merge` 只补缺失键、
   不覆盖已有值）。这些键是 0.9.8 必需的，0.9.7 读到多余键无影响。之后改为在临时服
   `plugins/LiuChat/config.yml` 里把 `settings.shared-config-path` 指到 `/tmp/...` 隔离。
3. **Phase 0 探针抢占 id**：探针插件先于 LiuChat 注册 `liuchat:chat`，导致 LiuChat 注册失败并打印堆栈；
   这验证了「id 冲突时 LiuChat 会优雅降级」的行为（聊天本体不受影响，`/liuc menu` 回退提示）。

---

## 附录 A：常用命令

```bash
# RCON（注意长度前缀）
python3 /tmp/rcon2.py 25599 <password> "arcmenu reload all" "arcmenu list"

# 往 screen 会话注入控制台命令（先确认在空提示符）
screen -S rs -X hardcopy /tmp/s.txt && tail -3 /tmp/s.txt
screen -S rs -X stuff $'arcmenu reload\n'

# 精确定位临时服进程（不要再用 pkill -f <jar>）
for p in $(pgrep java); do [ "$(readlink /proc/$p/cwd)" = "/tmp/amspike" ] && echo $p; done

# 编译探针插件（classpath 用服务器 libraries + ArcMenu jar）
APIS=$(find /mc/99/libraries -name "*.jar" | tr '\n' ':')
javac --release 21 -cp "$APIS/mc/redstone/plugins/ArcMenu-4.0.5.jar" -d classes src/spike/SpikePlugin.java
```

## 附录 B：ArcMenu 菜单 YAML 关键约束（4.0.5 实测）

```yaml
schema-version: 1
id: chat                 # 小写/数字/下划线/连字符，不能带冒号
canvas: {width: 272, height: 153, pixels-per-block: 42.7, distance: 3,
         depth-mode: layered, rectangle-sizing: exact}
permission: ''
frontend:
  some-text: {type: text, content: '%liuchat_nick%', size: 4.0, alignment: center,
              line-width: 188.0, offset: {x: 0.0, y: 0.0, z: 2}}
backend:
  some-region:
    x: 0.0
    y: 0.0
    width: 100.0
    height: 12.0
    tooltip: ['&#E8EEF5标题']
    actions: ['open: liuchat:chat-info']   # 或 command: / close / sound: / dialog:
```

- 前端节点 id 与后端区域 id **全局唯一**。
- PAPI 变量可用于 `content`、`tooltip`、`condition`、`command:`。
- 注册的菜单不会出现在 `/arcmenu list`（那里只列文件菜单），但 `open` 可正常打开。

---

## 10. 0.9.9：点聊天消息直接进 ArcMenu 房间（沉浸聊天）

### 10.1 目标

点游戏里的聊天消息（公屏或私聊）→ 立刻打开 ArcMenu → **在菜单里**看历史、输入、发送，
不需要回到原版聊天框。原来的做法是 `clickSuggest: /tell <玩家> `（只把命令填进聊天框），
0.9.9 起改成 `click: /liuc chat <玩家>`。

### 10.2 实现

| 层 | 改动 |
|---|---|
| chat.yml | `chat.default.format.msg` 与 `private.{to,from}.format.*` 的 `click` 改成 `/liuc chat <对象>` |
| 新命令 | `/liuc chat [玩家\|world]` → `ChatWorkspace.openRoom`，不填参数就是公共世界频道 |
| 房间页 | `liuchat:chat-room`（第 5 页）：9 行历史 + 底部 Arcitx 原生输入框 + 发送 + 返回 |
| 历史 | `ChatHistory`（内存环形缓冲，每房间 300 条）：公共聊天在 `ChatService.broadcast` 记，私聊在 `TellService.privateMessage` 双方各记一条 |
| 排版 | `ChatRooms` 把每行按等宽补空格推到固定宽度：别人的靠左、自己的靠右（ArcMenu 4.0.5 的 `alignment: left` 实测不生效，只能靠补空格模拟） |
| 变量 | `%liuchat_room_peer%`、`%liuchat_room_1..9%` |
| 刷新 | 每秒比对房间版本号，有新消息就对打开着房间页的玩家 `api.refresh(player)` |

### 10.3 实测约束

- **点击 `run_command` 不会关聊天栏**（1.21 起只发命令、界面留着），菜单会叠在聊天栏后面。
  服务端没有「关当前界面」的包，所以 `/liuc chat` 会先延迟 4 tick，再用
  「开一个空背包 + 立刻关闭」逼客户端退出聊天栏，然后才开菜单（两个屏幕包同一 tick 发出，
  客户端同一帧处理完，看不到背包）。
- **Arcitx 输入上限 50 个 UTF-16 字符**（ArcMenu 校验：`Must be between 1 and 50 UTF-16 units,
  matching the native anvil input`）。更长的内容仍要走原版聊天框。
- `submit:` **必须指向另一个区域**（`Edit and submit regions must have different IDs`），
  所以输入框是 `room-edit`、发送按钮是 `room-send`，提交值由 `room-send` 的区域处理器用
  `ArcMenuRegionContext.getInputValue()` 取，取不到时回退读 `meta: input-room-edit`。
- `api.refresh(player, id)` 的第二个参数是**节点 id**，不是菜单 id；整页刷新要用 `refresh(player)`。
- 历史只在内存里，重启清空（与决策「先内存」一致）。

### 10.4 验证

- 5 页菜单在生产服上通过 ArcMenu 校验并注册（`已注册 ArcMenu 聊天菜单 5 页`）。
- `mvn -o test`：363 个测试通过（新增房间页 Arcitx 绑定测试、`/liuc chat` 帮助项）。
- 待游戏内验收：点消息进房间、输入回车发送、对方收到、双方历史刷新。

### 10.5 没装 ArcMenu 时的降级（0.9.10）

`chat.yml` 里的 `click: '/liuc chat <玩家>'` 本身不区分有没有 ArcMenu，所以渲染时要按实际能力改写点击动作：

| 情况 | 点击效果 |
|---|---|
| ArcMenu 注册成功（`ChatWorkspace` 可用） | `run_command /liuc chat <玩家>`，打开沉浸聊天房间 |
| 没装 ArcMenu / 注册失败 | `suggest_command /liuc tell <玩家> `，聊天框带好私聊命令，打字回车即可回复 |
| `world`（公共世界频道） | 不改写（没有可预填的私聊对象） |

- 判定在启用时做一次：`presentation.setChatRoomAvailable(chatWorkspace != null)`（ArcMenu 不是热重载集成，换插件要重启）。
- 手敲 `/liuc chat <玩家>` 但没装 ArcMenu 时提示 `menu.chat-fallback`，直接给出可照抄的 `/liuc tell <玩家> <消息>`，不再只回“聊天菜单不可用”。
- 单测 `ChatRoomFallbackTest` 覆盖「降级 / 不降级 / world 与其它命令不改写」。

