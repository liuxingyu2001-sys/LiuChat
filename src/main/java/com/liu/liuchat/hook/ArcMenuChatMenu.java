package com.liu.liuchat.hook;

import com.fentai.arcmenu.api.ArcMenuApi;
import com.fentai.arcmenu.api.ArcMenuCapability;
import com.fentai.arcmenu.api.ArcMenuCatalogChangedEvent;
import com.fentai.arcmenu.api.ArcMenuMenuException;
import com.fentai.arcmenu.api.ArcMenuMenuRegistration;
import com.fentai.arcmenu.api.ArcMenuOpenRequest;
import com.fentai.arcmenu.api.ArcMenuRegionContext;
import com.fentai.arcmenu.api.ArcMenuRegionHandler;
import com.fentai.arcmenu.api.ArcMenuRegionResult;
import com.fentai.arcmenu.api.ArcMenuRegistration;
import com.fentai.arcmenu.api.ArcMenuStateScope;
import com.fentai.arcmenu.api.ArcMenuTextInput;
import com.fentai.arcmenu.api.ArcMenuTextInputEndReason;
import com.fentai.arcmenu.api.ArcMenuTextInputListener;
import com.fentai.arcmenu.api.ArcMenuTextInputOptions;
import com.fentai.arcmenu.api.ArcMenuTextInputResult;
import com.liu.liuchat.util.Schedulers;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ArcMenu 聊天菜单：把状态 / 屏蔽 / 最近 / 说明四页注册成 ArcMenu 菜单（{@code liuchat:chat} 等），
 * 用 ArcMenu 的渲染与输入模式（touch / mouse / vision）显示，点击由区域处理器接回 LiuChat 命令。
 * <p>
 * 设计约束：
 * <ul>
 *   <li>文本一律用 PAPI 变量（{@code %liuchat_*%}），不在 Java 侧生成 YAML —— 服主可以用
 *       {@code /arcmenu edit menu liuchat:chat} 直接改皮肤，改完 {@code /arcmenu reload} 即可；</li>
 *   <li>业务规则不复制：区域处理器只调 LiuChat 已有命令（{@code /r}、{@code /ignore}、
 *       {@code /liuc channel}、{@code /liuc ask}），权限/审核/跨服链路保持原样；</li>
 *   <li>输入框用 ArcMenu 的 {@code ArcMenuTextInput}，回调可能不在玩家区域线程，
 *       统一经 {@link Schedulers#runFor} 切回。</li>
 * </ul>
 * 本类<b>只应在 {@link ArcMenuBridge#available()} 通过后加载</b>。
 */
final class ArcMenuChatMenu implements ChatWorkspace {

    /** 菜单命名空间；完整 id 形如 {@code liuchat:chat}。 */
    static final String NAMESPACE = "liuchat";
    static final String STATUS_ID = NAMESPACE + ":chat";
    static final String IGNORED_ID = NAMESPACE + ":chat-ignored";
    static final String RECENT_ID = NAMESPACE + ":chat-recent";
    static final String INFO_ID = NAMESPACE + ":chat-info";
    /** 沉浸聊天房间页：点聊天消息后直接进来，在菜单里读历史 + 输入发送。 */
    static final String ROOM_ID = NAMESPACE + ":chat-room";

    /** 单页最多显示/处理的屏蔽条目数，必须与内置 YAML 的 ignore-1..N 对齐。 */
    static final int IGNORE_ROWS = 8;

    private static final String RESOURCE = "arcmenu/liuchat-chat.yml";
    private static final Pattern ID_LINE = Pattern.compile("(?m)^id:\\s*(\\S+)\\s*$");
    private static final Pattern IGNORE_REGION = Pattern.compile("ignore-(\\d{1,2})");

    private final JavaPlugin plugin;
    private final ChatWorkspace.Deps deps;
    private final ArcMenuApi api;
    private final List<ArcMenuMenuRegistration> menus = new ArrayList<>();
    private final List<ArcMenuRegistration> handlers = new ArrayList<>();
    /** 菜单 id → 内置 YAML；ArcMenu 重载后如果注册丢了，用它补回来。 */
    private final Map<String, String> sources = new LinkedHashMap<>();
    /** 打开着房间页的玩家 → 房间键；用于新消息到达时刷新。 */
    private final Map<java.util.UUID, String> openRooms = new ConcurrentHashMap<>();
    private final Map<java.util.UUID, Long> openVersions = new ConcurrentHashMap<>();
    private com.liu.liuchat.util.Schedulers.Handle roomTicker;

    ArcMenuChatMenu(JavaPlugin owner, ChatWorkspace.Deps deps) {
        this.plugin = owner;
        this.deps = deps;
        ArcMenuApi loaded = Bukkit.getServicesManager().load(ArcMenuApi.class);
        if (loaded == null) {
            throw new IllegalStateException("ArcMenu API 服务未注册");
        }
        this.api = loaded;
        if (!api.capabilities().contains(ArcMenuCapability.REGISTERED_MENUS)) {
            throw new IllegalStateException("ArcMenu 缺少 REGISTERED_MENUS 能力（需要 4.0.x）");
        }
        registerMenus(readDocuments());
        registerHandlers();
        watchCatalog();
        startRoomTicker();
    }

    // ---------------- 注册 ----------------

    private void registerMenus(Map<String, String> documents) {
        for (Map.Entry<String, String> entry : documents.entrySet()) {
            String id = entry.getKey();
            try {
                sources.put(id, entry.getValue());
                menus.add(api.menus().register(plugin, id, entry.getValue()));
            } catch (ArcMenuMenuException e) {
                throw new IllegalStateException("ArcMenu 菜单 " + id + " 校验失败: " + e.getProblems(), e);
            }
        }
        if (menus.isEmpty()) {
            throw new IllegalStateException("ArcMenu 菜单为空: " + customFile());
        }
        plugin.getLogger().info("已注册 ArcMenu 聊天菜单 " + menus.size() + " 页（入口 " + STATUS_ID + "）");
    }

    /** 配置重载：先按磁盘定义重建；新定义不合法时回退到上一次可用的。 */
    @Override
    public synchronized void reload() {
        Map<String, String> previous = new LinkedHashMap<>(sources);
        Map<String, String> documents;
        try {
            documents = readDocuments();
        } catch (RuntimeException e) {
            plugin.getLogger().warning("读取 ArcMenu 菜单失败，继续使用上一次定义: " + e.getMessage());
            return;
        }
        close();
        sources.clear();
        try {
            registerMenus(documents);
            registerHandlers();
        } catch (RuntimeException e) {
            plugin.getLogger().warning("重新注册 ArcMenu 菜单失败，回退到上一次定义: " + e.getMessage());
            close();
            sources.clear();
            try {
                registerMenus(previous);
                registerHandlers();
            } catch (RuntimeException fallback) {
                plugin.getLogger().severe("回退 ArcMenu 菜单也失败: " + fallback.getMessage());
            }
        }
    }

    /**
     * ArcMenu 的 {@code /arcmenu reload} 会重建目录；正常情况第三方注册会保留（4.0.5 实测），
     * 这里只是兜底：万一丢了就按登记的 YAML 补回来，避免服主重载后菜单凭空消失。
     */
    private void watchCatalog() {
        try {
            Bukkit.getPluginManager().registerEvents(new Listener() {
                @EventHandler
                public void onCatalogChanged(ArcMenuCatalogChangedEvent event) {
                    restoreIfLost();
                }
            }, plugin);
        } catch (Throwable t) {
            plugin.getLogger().fine("ArcMenu 目录监听未注册: " + t.getMessage());
        }
    }

    private void restoreIfLost() {
        for (Map.Entry<String, String> entry : sources.entrySet()) {
            if (menus.stream().anyMatch(m -> m.getMenuId().equals(entry.getKey()) && m.isRegistered())) continue;
            try {
                api.menus().register(plugin, entry.getKey(), entry.getValue());
                plugin.getLogger().info("ArcMenu 重载后已补回聊天菜单 " + entry.getKey());
            } catch (RuntimeException e) {
                plugin.getLogger().warning("补回 ArcMenu 菜单 " + entry.getKey() + " 失败: " + e.getMessage());
            }
        }
    }

    private void registerHandlers() {
        for (ArcMenuMenuRegistration menu : menus) {
            String menuId = menu.getMenuId();
            for (int i = 1; i <= IGNORE_ROWS; i++) {
                handle(menuId, "ignore-" + i);
            }
            for (String region : new String[]{"tab-status", "tab-ignored", "tab-recent", "tab-info",
                    "act-reply", "act-ignore", "act-channel", "act-ai",
                    "room-send", "room-back", "room-world"}) {
                handle(menuId, region);
            }
        }
    }

    private void handle(String menuId, String region) {
        handlers.add(api.menus().registerRegionHandler(plugin, menuId, region, this::activate));
    }

    /** 服主可编辑的菜单文件；不存在时先按内置资源补一份。 */
    private File customFile() {
        return new File(plugin.getDataFolder(), "arcmenu/liuchat-chat.yml");
    }

    private Map<String, String> readDocuments() {
        File file = customFile();
        if (!file.isFile()) installDefault(file);
        List<String> documents = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        try (BufferedReader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.strip().equals("---")) {
                    addDocument(documents, current);
                    current.setLength(0);
                } else {
                    current.append(line).append('\n');
                }
            }
            addDocument(documents, current);
        } catch (IOException e) {
            throw new IllegalStateException("读取 ArcMenu 菜单失败: " + file, e);
        }
        return index(documents, file);
    }

    private Map<String, String> index(List<String> documents, File file) {
        Map<String, String> indexed = new LinkedHashMap<>();
        for (String document : documents) {
            Matcher matcher = ID_LINE.matcher(document);
            if (!matcher.find()) {
                throw new IllegalStateException(file + " 中的菜单缺少 id: 行");
            }
            indexed.put(NAMESPACE + ":" + matcher.group(1), document);
        }
        return indexed;
    }

    /** 首次启用时把内置菜单写出来，之后服主改它即可；已存在则不覆盖。 */
    private void installDefault(File file) {
        File parent = file.getParentFile();
        try {
            if (parent != null) Files.createDirectories(parent.toPath());
            try (InputStream in = plugin.getResource(RESOURCE)) {
                if (in == null) throw new IOException("缺少内置资源 " + RESOURCE);
                Files.copy(in, file.toPath());
            }
            plugin.getLogger().info("已安装默认 ArcMenu 聊天菜单: " + file
                    + "（可编辑，改完 /liuc reload 生效）");
        } catch (IOException e) {
            throw new IllegalStateException("无法写出默认 ArcMenu 菜单: " + file, e);
        }
    }

    private static void addDocument(List<String> documents, StringBuilder current) {
        String text = current.toString().strip();
        if (!text.isEmpty()) documents.add(text);
    }

    // ---------------- 打开 ----------------

    @Override
    public boolean open(Player player, List<String> arguments) {
        String menuId = menuFor(arguments.isEmpty() ? null : arguments.get(0));
        try {
            ArcMenuOpenRequest request = api.menus().open(plugin, player, menuId, List.of(),
                    result -> { /* 成功与否由 isAccepted / 玩家已看到菜单体现，这里不额外提示 */ });
            if (request != null && request.isAccepted()) return true;
            // 已经开着别的菜单时 open 可能被拒绝：先关掉再重开一次
            api.close(player);
            request = api.menus().open(plugin, player, menuId, List.of(), result -> { });
            return request != null && request.isAccepted();
        } catch (RuntimeException e) {
            plugin.getLogger().warning("打开 ArcMenu 菜单 " + menuId + " 失败: " + e.getMessage());
            return false;
        }
    }

    /** 页面别名 → 菜单 id；未知页面回到状态页。 */
    private static String menuFor(String page) {
        if (page == null || page.isBlank()) return STATUS_ID;
        return switch (page.toLowerCase(Locale.ROOT)) {
            case "ignore", "ignored", "mute", "屏蔽" -> IGNORED_ID;
            case "recent", "reply", "最近" -> RECENT_ID;
            case "info", "help", "说明" -> INFO_ID;
            case "room", "chat", "聊天" -> ROOM_ID;
            default -> STATUS_ID;
        };
    }

    // ---------------- 沉浸聊天房间 ----------------

    @Override
    public boolean openRoom(Player player, String peer) {
        com.liu.liuchat.service.ChatRooms rooms = deps.rooms();
        if (rooms == null) return false;
        String name = peer == null ? "" : peer.strip();
        boolean world = name.isEmpty() || name.equals("*") || name.equalsIgnoreCase("world")
                || name.equalsIgnoreCase("public") || name.equals("世界");
        String room = world ? com.liu.liuchat.service.ChatHistory.publicRoom()
                : com.liu.liuchat.service.ChatHistory.tellRoom(player.getName(), name);
        String label = world ? com.liu.liuchat.service.ChatRooms.publicLabel()
                : com.liu.liuchat.service.ChatRooms.tellLabel(name);
        rooms.enter(player.getUniqueId(), room, label, world ? null : name);
        openRooms.put(player.getUniqueId(), room);
        openVersions.put(player.getUniqueId(), rooms.history().version(room));
        return openMenu(player, ROOM_ID);
    }

    private boolean openMenu(Player player, String menuId) {
        try {
            ArcMenuOpenRequest request = api.menus().open(plugin, player, menuId, List.of(),
                    result -> { });
            if (request != null && request.isAccepted()) return true;
            api.close(player);
            request = api.menus().open(plugin, player, menuId, List.of(), result -> { });
            return request != null && request.isAccepted();
        } catch (RuntimeException e) {
            plugin.getLogger().warning("打开 ArcMenu 菜单 " + menuId + " 失败: " + e.getMessage());
            return false;
        }
    }

    /** 房间页输入框提交：公共频道走玩家聊天，私聊走 /tell，都复用原有校验与审计。 */
    private void sendRoom(Player player, String text) {
        String message = text == null ? "" : text.strip();
        if (message.isEmpty()) {
            // 兼容：ArcMenu 也可能把输入值写在 meta 里（input-<区域id>）
            message = metaInput(player, "input-room-edit");
        }
        if (message.isEmpty()) return;
        com.liu.liuchat.service.ChatRooms rooms = deps.rooms();
        String peer = rooms == null ? null : rooms.peer(player.getUniqueId());
        if (message.startsWith("/")) {
            // 以 / 开头按命令处理，避免把命令当成聊天内容发出去
            final String commandLine = message.substring(1);
            Schedulers.runFor(plugin, player, () -> player.performCommand(commandLine));
            return;
        }
        if (peer == null || peer.isBlank()) deps.say(player, message);
        else deps.tell(player, peer, message);
    }

    private String metaInput(Player player, String key) {
        try {
            String value = api.state().get(player, ArcMenuStateScope.META, key);
            return value == null ? "" : value.strip();
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** 新消息到达时刷新打开着房间页的玩家（每秒检查一次版本号）。 */
    private void startRoomTicker() {
        if (roomTicker != null) return;
        roomTicker = Schedulers.runTimer(plugin, () -> {
            com.liu.liuchat.service.ChatRooms rooms = deps.rooms();
            if (rooms == null || openRooms.isEmpty()) return;
            for (Map.Entry<java.util.UUID, String> entry : openRooms.entrySet()) {
                Player player = plugin.getServer().getPlayer(entry.getKey());
                if (player == null || !player.isOnline()) {
                    openRooms.remove(entry.getKey());
                    openVersions.remove(entry.getKey());
                    continue;
                }
                long version = rooms.history().version(entry.getValue());
                Long seen = openVersions.get(entry.getKey());
                if (seen != null && seen == version) continue;
                openVersions.put(entry.getKey(), version);
                // Folia：ArcMenu 的实体操作必须在玩家所在区域线程执行
                Schedulers.runFor(plugin, player, () -> {
                    try {
                        if (api.refresh(player)) return;
                    } catch (RuntimeException e) {
                        plugin.getLogger().fine("刷新聊天房间失败: " + e.getMessage());
                    }
                    // 已经离开房间页或刷新失败：不再跟踪
                    openRooms.remove(entry.getKey());
                    openVersions.remove(entry.getKey());
                });
            }
        }, 20L, 20L);
    }

    // ---------------- 点击 ----------------

    private ArcMenuRegionResult activate(ArcMenuRegionContext context) {
        Player player = context.getPlayer();
        if (player == null) return ArcMenuRegionResult.SKIP_YAML;
        String region = context.getRegionId() == null ? "" : context.getRegionId().toLowerCase(Locale.ROOT);

        if (region.startsWith("tab-")) {
            // 先用 API 切页（注册菜单的命名空间 id 最稳）；被拒绝则交回 YAML 的 open: 动作
            return open(player, List.of(region.substring("tab-".length())))
                    ? ArcMenuRegionResult.SKIP_YAML
                    : ArcMenuRegionResult.CONTINUE_YAML;
        }

        Matcher ignore = IGNORE_REGION.matcher(region);
        if (ignore.matches()) {
            unignore(player, Integer.parseInt(ignore.group(1)));
            return ArcMenuRegionResult.SKIP_YAML;
        }
        switch (region) {
            case "room-send" -> {
                sendRoom(player, context.getInputValue());
                return ArcMenuRegionResult.SKIP_YAML;
            }
            case "room-back" -> {
                return open(player, List.of()) ? ArcMenuRegionResult.SKIP_YAML
                        : ArcMenuRegionResult.CONTINUE_YAML;
            }
            case "room-world" -> {
                openRoom(player, null);
                return ArcMenuRegionResult.SKIP_YAML;
            }
            case "act-reply" -> {
                String target = deps.recentContact(player);
                if (target == null || target.isBlank()) {
                    deps.notify(player, "menu.no-recent");
                    return ArcMenuRegionResult.SKIP_YAML;
                }
                // 直接进沉浸聊天房间，不再弹输入框（还能绕过 50 字上限）
                openRoom(player, target);
            }
            case "act-ignore" -> prompt(player, "menu.input-ignore", 16, null, null,
                    text -> command(player, "ignore " + text));
            case "act-channel" -> prompt(player, "menu.input-channel", 32, null, null,
                    text -> command(player, "liuc channel " + text));
            case "act-ai" -> prompt(player, "menu.input-ai", 200, null, null,
                    text -> command(player, "liuc ask " + text));
            default -> {
                return ArcMenuRegionResult.CONTINUE_YAML;
            }
        }
        return ArcMenuRegionResult.SKIP_YAML;
    }

    private void unignore(Player player, int row) {
        List<String> names = deps.ignored(player);
        int index = row - 1;
        if (index < 0 || index >= names.size()) return; // 空行：点了什么也不做
        if (deps.unignore(player, names.get(index))) {
            api.refresh(player);
        }
    }

    /** 走 ArcMenu 输入框；不支持时退回命令提示，不静默失败。 */
    private void prompt(Player player, String titleKey, int maxLength,
                        String placeholderKey, String placeholderValue, java.util.function.Consumer<String> onText) {
        if (!api.capabilities().contains(ArcMenuCapability.INLINE_TEXT_INPUT)) {
            deps.notify(player, "menu.input-unavailable");
            return;
        }
        // ArcMenu 的 4 参构造里 mask 是非空 String（Kotlin 校验），传 null 会直接抛异常
        ArcMenuTextInputOptions options = new ArcMenuTextInputOptions(
                deps.rawMessage(titleKey, placeholderKey, placeholderValue), "", maxLength, "");
        api.textInput().request(plugin, player, options, new ArcMenuTextInputListener() {
            @Override
            public void onComplete(ArcMenuTextInputResult result) {
                if (result.getReason() != ArcMenuTextInputEndReason.SUBMITTED) return;
                String value = result.getValue();
                if (value == null || value.isBlank()) return;
                Schedulers.runFor(plugin, player, () -> onText.accept(value.strip()));
            }
        });
    }

    private void command(Player player, String commandLine) {
        Schedulers.runFor(plugin, player, () -> {
            if (!player.isOnline()) return;
            player.performCommand(commandLine);
        });
    }

    // ---------------- 生命周期 ----------------

    @Override
    public void close() {
        if (roomTicker != null) {
            try {
                roomTicker.cancel();
            } catch (RuntimeException ignored) {
                // 调度器已随插件停用
            }
            roomTicker = null;
        }
        openRooms.clear();
        openVersions.clear();
        for (ArcMenuRegistration handler : handlers) {
            try {
                handler.unregister();
            } catch (RuntimeException ignored) {
                // ArcMenu 已停用：注册表随插件一起释放
            }
        }
        handlers.clear();
        for (ArcMenuMenuRegistration menu : menus) {
            try {
                menu.unregister();
            } catch (RuntimeException ignored) {
                // 同上
            }
        }
        menus.clear();
    }

    /** 供测试/诊断：内置菜单使用的 ArcMenu 文本输入实现是否就绪。 */
    @SuppressWarnings("unused")
    ArcMenuTextInput textInput() {
        return api.textInput();
    }
}
