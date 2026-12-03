package com.liu.liuchat;

import com.liu.liuchat.command.ChatCommand;
import com.liu.liuchat.command.AskCommand;
import com.liu.liuchat.command.AuditCommand;
import com.liu.liuchat.command.CommandRouter;
import com.liu.liuchat.command.DirectCommandBridge;
import com.liu.liuchat.command.DialogCommand;
import com.liu.liuchat.command.ColorDialog;
import com.liu.liuchat.command.AssistantDialog;
import com.liu.liuchat.command.HornCommand;
import com.liu.liuchat.command.IgnoreCommand;
import com.liu.liuchat.command.MuteCommand;
import com.liu.liuchat.command.MenuCommand;
import com.liu.liuchat.command.ProfileCommand;
import com.liu.liuchat.command.ReloadCommand;
import com.liu.liuchat.command.ReplyCommand;
import com.liu.liuchat.command.TellCommand;
import com.liu.liuchat.command.UnmuteCommand;
import com.liu.liuchat.config.ConfigManager;
import com.liu.liuchat.config.MessageManager;
import com.liu.liuchat.hook.PapiHook;
import com.liu.liuchat.hook.DialogMenuBridge;
import com.liu.liuchat.hook.ArcMenuBridge;
import com.liu.liuchat.hook.ChatWorkspace;
import com.liu.liuchat.hook.LiuChatWorkspaceDeps;
import com.liu.liuchat.listener.ChatListener;
import com.liu.liuchat.listener.CommandAliasListener;
import com.liu.liuchat.listener.NpcAssistantBridge;
import com.liu.liuchat.service.HourlyChatAudit;
import com.liu.liuchat.service.AiClient;
import com.liu.liuchat.service.AiAssistantService;
import com.liu.liuchat.service.AiSkillService;
import com.liu.liuchat.service.AiSessionStore;
import com.liu.liuchat.service.ChatLogService;
import com.liu.liuchat.service.ChatPresentation;
import com.liu.liuchat.service.ChatService;
import com.liu.liuchat.service.CrossServerService;
import com.liu.liuchat.service.IgnoreService;
import com.liu.liuchat.service.ItemShowcase;
import com.liu.liuchat.service.MuteService;
import com.liu.liuchat.service.PlayerProfileService;
import com.liu.liuchat.service.PublicChatAiService;
import com.liu.liuchat.service.TellService;
import com.liu.liuchat.storage.Database;
import com.liu.liuchat.storage.DatabaseFactory;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * LiuChat 主类。
 * <p>
 * 刻意不依赖任何第三方框架（如 HandyLib）：命令路由、配置、语言、
 * SQLite/MySQL、跨服、PAPI 挂钩全部在本插件内自建，代码完全可控。
 *
 * @author liuxingyu2001
 */
public final class LiuChat extends JavaPlugin {

    private com.liu.liuchat.service.ChannelService channels;
    public com.liu.liuchat.api.ChannelApi getChannelApi() { return channels; }

    private com.liu.liuchat.service.FriendService friendService;
    private com.liu.liuchat.service.MailService mailService;
    private com.liu.liuchat.service.PlayerDirectoryService playerDirectory;
    private com.liu.liuchat.service.SocialMenu socialMenu;

    public com.liu.liuchat.api.FriendApi getFriendApi() { return friendService; }
    public com.liu.liuchat.api.MailApi getMailApi() { return mailService; }

    /** Trusted plugin relay of a message already accepted by the origin's channel moderation.
     * MEMBERS channels only. No public broadcast and no ChannelDeliveredEvent recursion.
     */
    public boolean deliverChannelRemote(String channelId, String senderUuid, String senderName,
                                       net.kyori.adventure.text.Component rendered) {
        return chatService != null && chatService.deliverChannelRemote(channelId, senderUuid, senderName, rendered);
    }

    private static LiuChat instance;

    private ConfigManager configManager;
    private MessageManager messageManager;
    private Database database;
    private MuteService muteService;
    private CrossServerService crossServer;
    private ChatService chatService;
    private ItemShowcase items;
    private ChatLogService chatLogs;
    private AiSessionStore aiSessions;
    private java.io.File configRoot;
    private com.liu.liuchat.config.SharedConfig sharedConfig;
    private ReloadCommand reloadCommand;

    private com.liu.liuchat.service.ReminderService reminders;
    private java.nio.file.Path skillsRoot;
    /** QQ 官方机器人 WebSocket 桥接（qq.yml 未启用时为 null 或未连接） */
    private com.liu.liuchat.hook.qq.QqBotHook qqBot;
    /** ArcMenu 聊天菜单（软依赖）；未安装或 API 过旧时为 null */
    private ChatWorkspace chatWorkspace;
    /** 沉浸聊天的内存流水与房间状态（重启清空） */
    private com.liu.liuchat.service.ChatHistory chatHistory;
    private com.liu.liuchat.service.ChatRooms chatRooms;

    public java.nio.file.Path getSkillsRoot() {
        return skillsRoot == null ? getConfigRoot().toPath().resolve("skills") : skillsRoot;
    }

    public java.io.File getConfigRoot() {
        return configRoot == null ? getDataFolder() : configRoot;
    }

    public void reloadChatConfiguration() {
        sharedConfig.validate();
        var reminderConfig = new org.bukkit.configuration.file.YamlConfiguration();
        try {
            java.io.File file = new java.io.File(configRoot, "reminders.yml");
            if (file.exists()) {
                reminderConfig.load(file);
                com.liu.liuchat.service.ReminderPlan.parse(reminderConfig);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Invalid reminders.yml", e);
        }
        if (channels != null) channels.reload();
        reloadCommand.reload();
        // 跨服密钥与 enable 开关随 reload 生效（原实现要重启，密钥不一致时会静默丢包）
        if (crossServer != null) crossServer.reload();
        // QQ 机器人：只改格式/目标不断线，凭证或网关变化才重建 WebSocket
        if (qqBot != null) qqBot.reload();
        reminders.reload();
        // 内置 ArcMenu 菜单可以从 plugins/LiuChat/arcmenu/liuchat-chat.yml 覆盖，reload 时一并重建
        if (chatWorkspace != null) {
            try {
                chatWorkspace.reload();
            } catch (Throwable t) {
                getLogger().log(java.util.logging.Level.WARNING, "ArcMenu 聊天菜单重建失败", t);
            }
        }
        sharedConfig.watch(configManager.autoReloadConfig(), this::reloadChatConfiguration);
    }

    public static LiuChat instance() {
        return instance;
    }

    @Override
    public void onEnable() {
        instance = this;
        boolean sparrowUi = com.liu.liuchat.service.SparrowUiSupport.init(this);

        // 1. 配置与语言文件
        var bootstrap = com.liu.liuchat.config.ConfigDefaults.load(this, getDataFolder(), "config.yml");
        configRoot = com.liu.liuchat.config.SharedConfig.resolveRoot(getDataFolder().toPath(),
                bootstrap.getString("settings.shared-config-path", ""),
                java.nio.file.Path.of("/mc/shared/liuchat-config"), getLogger()).toFile();
        String skillsPath = bootstrap.getString("settings.shared-skills-path", "");
        skillsRoot = skillsPath == null || skillsPath.isBlank() ? configRoot.toPath().resolve("skills")
                : java.nio.file.Path.of(skillsPath).toAbsolutePath().normalize();
        sharedConfig = new com.liu.liuchat.config.SharedConfig(this, configRoot.toPath());
        getLogger().info("配置目录: " + configRoot.getAbsolutePath());
        configManager = new ConfigManager(this);
        configManager.load();
        messageManager = new MessageManager(this);
        messageManager.load();

        // 2. 存储（sqlite/mysql 按配置选择；失败自动降级为仅内存，不阻塞启用）
        database = DatabaseFactory.create(this, configManager);
        muteService = new MuteService(database);
        muteService.loadAll();

        items = new ItemShowcase(this);
        ChatPresentation presentation = new ChatPresentation(this, configManager, items);
        items.setSpaceSettings(presentation);
        // 沉浸聊天的内存流水：公共频道 + 私聊，菜单按 %liuchat_room_N% 读取
        chatHistory = new com.liu.liuchat.service.ChatHistory();
        chatRooms = new com.liu.liuchat.service.ChatRooms(chatHistory);
        chatService = new ChatService(this, configManager, presentation, items);
        chatService.setChatHistory(chatHistory);
        channels = new com.liu.liuchat.service.ChannelService(this);
        chatService.setChannels(channels);
        getServer().getServicesManager().register(com.liu.liuchat.api.ChannelApi.class, channels, this,
                org.bukkit.plugin.ServicePriority.Normal);
        chatLogs = new ChatLogService(this, configManager);
        chatService.setChatLogService(chatLogs);

        // 3. 跨服（BungeeCord plugin messaging；单服/无代理环境静默无副作用）
        crossServer = new CrossServerService(this, configManager, chatService);
        // @ 提及的「输入玩家 ID 自动补 @」同时识别其他子服的在线玩家与公屏 AI
        presentation.setKnownNames(() -> {
            java.util.List<String> names = new java.util.ArrayList<>(crossServer.knownPlayerNames());
            if (configManager.aiChatEnabled() && !configManager.aiChatName().isEmpty())
                names.add(configManager.aiChatName());
            return names;
        });
        TellService tellService = new TellService(this, messageManager, crossServer);
        tellService.setMuteService(muteService);
        crossServer.setTellService(tellService);
        crossServer.setMuteService(muteService);
        IgnoreService ignores = new IgnoreService(database);
        PlayerProfileService profiles = new PlayerProfileService(database);
        chatService.setPlayerProfileService(profiles);
        tellService.setPresentation(presentation, profiles, items);
        tellService.setChatHistory(chatHistory);
        chatService.setIgnoreService(ignores);
        tellService.setIgnoreService(ignores);
        tellService.setConfig(configManager);
        tellService.setChatLogService(chatLogs);

        // 3.1 好友 / 邮件 / 玩家名目录（SQLite 单服，MySQL 跨服共享）
        playerDirectory = new com.liu.liuchat.service.PlayerDirectoryService(this, database);
        friendService = new com.liu.liuchat.service.FriendService(this, database, configManager,
                messageManager, crossServer, playerDirectory);
        mailService = new com.liu.liuchat.service.MailService(this, database, configManager,
                messageManager, crossServer, playerDirectory);
        socialMenu = sparrowUi
                ? new com.liu.liuchat.service.SparrowSocialMenuService(this, friendService, mailService,
                        playerDirectory, messageManager, configManager)
                : new com.liu.liuchat.service.SocialMenuService(this, friendService, mailService,
                        playerDirectory, messageManager, configManager);
        getServer().getServicesManager().register(com.liu.liuchat.api.FriendApi.class, friendService, this,
                org.bukkit.plugin.ServicePriority.Normal);
        getServer().getServicesManager().register(com.liu.liuchat.api.MailApi.class, mailService, this,
                org.bukkit.plugin.ServicePriority.Normal);
        try {
            friendService.start();
        } catch (RuntimeException e) {
            getLogger().log(java.util.logging.Level.WARNING, "好友系统定时任务启动失败", e);
        }
        try {
            mailService.start();
        } catch (RuntimeException e) {
            getLogger().log(java.util.logging.Level.WARNING, "邮件系统定时任务启动失败", e);
        }

        // 4. 命令：/lc 子命令 + 顶层直注册的 /msg /tell /mute /unmute
        CommandRouter router = new CommandRouter(messageManager);
        router.register(new com.liu.liuchat.command.ChannelCommand(channels));
        AiClient aiClient = new AiClient();
        HourlyChatAudit audit = new HourlyChatAudit(this, configManager, messageManager, chatLogs, aiClient);
        audit.start();
        router.register(new AuditCommand(configManager, messageManager, audit));
        AiSkillService skills = new AiSkillService(getSkillsRoot());
        try {
            skills.reload();
        } catch (java.io.IOException e) {
            getLogger().warning("AI skills 加载失败: " + e.getMessage());
        }
        aiSessions = new AiSessionStore(getDataFolder().toPath().resolve("ai-sessions.json"), getLogger());
        aiSessions.setPersist(configManager.aiAssistantHistoryPersist());
        aiSessions.load();
        aiSessions.start(this);
        AiAssistantService assistantService =
                new AiAssistantService(this, configManager, aiClient, skills, aiSessions);
        // 公屏 AI 聊天：AI 以固定虚拟玩家身份参与公共聊天，点名即回
        PublicChatAiService publicChatAi = new PublicChatAiService(this, configManager, assistantService,
                chatService, crossServer);
        chatService.setPublicChatAi(publicChatAi);
        publicChatAi.start();
        router.register(new AskCommand(configManager, messageManager, assistantService));
        ColorDialog colorDialog = new ColorDialog(this, profiles, messageManager);
        AssistantDialog assistantDialog = new AssistantDialog(this, configManager, messageManager, assistantService);
        DialogCommand dialog = new DialogCommand(this, messageManager, configManager, colorDialog, assistantDialog);
        NpcAssistantBridge npcBridge = new NpcAssistantBridge(this, assistantDialog, configManager);
        reloadCommand = new ReloadCommand(configManager, messageManager, presentation, dialog, skills, npcBridge,
                aiSessions);
        router.register(reloadCommand);
        router.register(new ChatCommand() {
            @Override public String name() { return "item"; }
            @Override public boolean playerOnly() { return true; }
            @Override public void execute(CommandSender sender, String[] args) {
                if (args.length == 1) items.open((Player) sender, args[0]);
                else messageManager.send(sender, "item.usage");
            }
        });
        ChatCommand mute = new MuteCommand(messageManager, muteService, crossServer);
        ChatCommand unmute = new UnmuteCommand(messageManager, muteService, crossServer);
        router.register(mute);
        router.register(unmute);
        ChatCommand horn = new HornCommand(messageManager, configManager, chatService, crossServer, muteService, database);
        router.register(horn);
        ChatCommand ignore = new IgnoreCommand("ignore", messageManager, ignores);
        router.register(ignore);
        router.register(new IgnoreCommand("unignore", messageManager, ignores));
        ChatCommand ignoreList = new IgnoreCommand("ignorelist", messageManager, ignores);
        router.register(ignoreList);
        ChatCommand nick = new ProfileCommand("nick", profiles, messageManager);
        ChatCommand chatColor = new ProfileCommand("chatcolor", profiles, messageManager);
        router.register(nick);
        router.register(chatColor);
        router.register(dialog);
        MenuCommand menuCommand = new MenuCommand(this, messageManager);
        router.register(menuCommand);
        com.liu.liuchat.command.ChatRoomCommand chatRoom =
                new com.liu.liuchat.command.ChatRoomCommand(this, messageManager);
        router.register(chatRoom);
        TellCommand tell = new TellCommand(this, messageManager, tellService, configManager, crossServer);
        router.register(tell);
        ChatCommand reply = new ReplyCommand(messageManager, tellService, tell);
        router.register(reply);
        ChatCommand friend = new com.liu.liuchat.command.FriendCommand(socialMenu, friendService, messageManager);
        ChatCommand mail = new com.liu.liuchat.command.MailCommand(socialMenu);
        router.register(friend);
        router.register(mail);

        PluginCommand mainCommand = requireCommand("liuchat");
        if (mainCommand == null) {
            return;
        }
        mainCommand.setExecutor(router);
        mainCommand.setTabCompleter(router);
        if (!bindDirect("msg", tell, router)) return;
        if (!bindDirect("tell", tell, router)) return;
        if (!bindDirect("reply", reply, router)) return;
        if (!bindDirect("ignore", ignore, router)) return;
        if (!bindDirect("ignorelist", ignoreList, router)) return;
        if (!bindDirect("horn", horn, router)) return;
        if (!bindDirect("nick", nick, router)) return;
        if (!bindDirect("chatcolor", chatColor, router)) return;
        if (!bindDirect("mute", mute, router)) return;
        if (!bindDirect("unmute", unmute, router)) return;
        if (!bindDirect("friend", friend, router)) return;
        if (!bindDirect("mail", mail, router)) return;

        // 5. 事件监听（跨服服务是 PluginMessageListener，注册发生在其构造器里）
        getServer().getPluginManager().registerEvents(items, this);
        getServer().getPluginManager().registerEvents(ignores, this);
        getServer().getPluginManager().registerEvents(profiles, this);
        getServer().getPluginManager().registerEvents(playerDirectory, this);
        getServer().getPluginManager().registerEvents(friendService, this);
        getServer().getPluginManager().registerEvents(mailService, this);
        if (socialMenu instanceof org.bukkit.event.Listener listener) {
            getServer().getPluginManager().registerEvents(listener, this);
        }
        getServer().getPluginManager().registerEvents(new CommandAliasListener(configManager), this);
        ChatListener chatListener = new ChatListener(this, configManager, messageManager, muteService,
                chatService, crossServer, audit);
        chatListener.setPublicChatAi(publicChatAi);
        chatListener.setChannels(channels);
        channels.setSender(chatListener::sendChannel);
        getServer().getPluginManager().registerEvents(chatListener, this);

        // 5.1 QQ 官方机器人（qq.yml，每服本地；未启用时只加载配置）
        qqBot = new com.liu.liuchat.hook.qq.QqBotHook(this, chatService, crossServer, configManager);
        chatListener.setQqBot(qqBot);
        try {
            qqBot.start();
        } catch (RuntimeException e) {
            getLogger().log(java.util.logging.Level.WARNING, "QQ 机器人初始化失败，本次启动跳过", e);
        }

        // 6. ArcMenu 聊天菜单（软依赖；未安装或 API 版本过旧时跳过，不影响聊天本体）
        String arcMenuReason = ArcMenuBridge.unavailableReason();
        if (arcMenuReason == null) {
            try {
                chatWorkspace = ArcMenuBridge.register(this, new LiuChatWorkspaceDeps(
                        muteService, profiles, ignores, tellService, database, chatListener, messageManager,
                        chatRooms));
                menuCommand.setWorkspace(chatWorkspace);
                chatRoom.setWorkspace(chatWorkspace);
            } catch (Throwable t) {
                chatWorkspace = null;
                getLogger().log(java.util.logging.Level.WARNING, "ArcMenu 聊天菜单注册失败", t);
            }
        } else {
            getLogger().info("未启用 ArcMenu 聊天菜单：" + arcMenuReason);
        }
        // 没有聊天房间时，聊天格式里的 click: '/liuc chat <玩家>' 降级为预填 /liuc tell <玩家>，
        // 否则玩家点名字只会收到一句“聊天菜单不可用”。
        presentation.setChatRoomAvailable(chatWorkspace != null);

        // 6. 定时与数据库对账（跨服共享禁言的同步入口）
        int syncInterval = configManager.syncInterval();
        if (syncInterval > 0 && database.isReady()) {
            long ticks = syncInterval * 20L;
            com.liu.liuchat.util.Schedulers.runAsyncTimer(this, muteService::loadAll, ticks, ticks);
        }

        // 7. PlaceholderAPI 挂钩（没装则自动跳过）
        PapiHook.init(this, configManager, muteService, profiles, ignores, tellService,
                database, chatListener, chatRooms);
        // 8. DialogMenu 软依赖：内置菜单只在缺失时写入，未安装则静默跳过
        DialogMenuBridge.install(this);
        reminders = new com.liu.liuchat.service.ReminderService(this, configManager);
        reminders.start();
        sharedConfig.watch(configManager.autoReloadConfig(), this::reloadChatConfiguration);

        getLogger().info("LiuChat 已启用（存储: " + configManager.storageType()
                + (database.isReady() ? " 就绪" : " 不可用-仅内存")
                + "，跨服: " + (!configManager.crossServerEnabled() ? "关"
                        : configManager.crossServerRedisTransport() ? "开(redis)" : "开(proxy)") + "）");
    }

    /** 取 plugin.yml 命令，缺失视为安装损坏 */
    private PluginCommand requireCommand(String name) {
        PluginCommand command = getCommand(name);
        if (command == null) {
            getLogger().severe("plugin.yml 缺少 " + name + " 命令定义，插件停用");
            getServer().getPluginManager().disablePlugin(this);
        }
        return command;
    }

    /** 把一个 ChatCommand 绑成独立顶层命令（含 tab 补全），并登记到帮助里按顶层名展示 */
    private boolean bindDirect(String name, ChatCommand command, CommandRouter router) {
        PluginCommand pluginCommand = requireCommand(name);
        if (pluginCommand == null) {
            return false;
        }
        DirectCommandBridge bridge = new DirectCommandBridge(command, messageManager);
        pluginCommand.setExecutor(bridge);
        pluginCommand.setTabCompleter(bridge);
        // 同一子命令绑了多个顶层名（msg/tell）时后者胜出，帮助里展示更通用的那个
        router.markDirect(command.name(), name);
        return true;
    }

    /** Broadcast an external plugin's rich announcement locally and to other servers. Call on the global/main thread. */
    public void broadcastAnnouncement(Player carrier, net.md_5.bungee.api.chat.BaseComponent... components) {
        if (!isEnabled() || carrier == null || components == null || components.length == 0) {
            throw new IllegalArgumentException("LiuChat requires an online carrier and announcement components");
        }
        if (!com.liu.liuchat.util.Schedulers.isGlobalThread()) {
            if (com.liu.liuchat.util.Schedulers.isFolia()) {
                // Folia：调用方可能在某个区域线程，投回全局区域再广播
                com.liu.liuchat.util.Schedulers.run(this, () -> broadcastAnnouncement(carrier, components));
                return;
            }
            throw new IllegalStateException("Announcements must be sent on the server thread");
        }
        chatService.broadcastAnnouncement(components);
        crossServer.publishAnnouncement(carrier, components);
    }

    /**
     * 私密投递：把预格式化的富文本只发给指定玩家（本服或跨服在线），供经济插件等外部调用。
     * <p>
     * 目标在本服则立即投递；否则经跨服链路（Redis 或代理）转发到目标所在子服。
     * 与公告不同，私密投递不广播给其他人，也不参与忽略列表等聊天规则判断。
     * 必须在全局/主线程调用。
     *
     * @param carrier    跨服转发用的在线玩家载体（可为 null，Redis 传输不需要）
     * @param targetName 目标玩家名（精确匹配）
     * @return true = 本服已投递或已交给跨服链路；false = 跨服未开启或转发失败
     */
    public boolean deliverPrivate(Player carrier, String targetName,
                                  net.md_5.bungee.api.chat.BaseComponent... components) {
        if (!isEnabled() || targetName == null || targetName.isBlank()
                || components == null || components.length == 0) {
            throw new IllegalArgumentException("LiuChat 私密投递需要目标玩家与消息内容");
        }
        if (!com.liu.liuchat.util.Schedulers.isGlobalThread()) {
            if (com.liu.liuchat.util.Schedulers.isFolia()) {
                com.liu.liuchat.util.Schedulers.run(this, () -> deliverPrivate(carrier, targetName, components));
                return true;
            }
            throw new IllegalStateException("私密投递必须在服务器主线程调用");
        }
        org.bukkit.entity.Player target = org.bukkit.Bukkit.getPlayerExact(targetName);
        if (target != null) {
            com.liu.liuchat.util.Schedulers.runFor(this, target, () -> {
                if (target.isOnline()) target.spigot().sendMessage(components);
            });
            return true;
        }
        if (crossServer == null || !crossServer.isEnabled()) {
            return false;
        }
        try {
            return crossServer.publishDirect(carrier, targetName,
                    net.md_5.bungee.chat.ComponentSerializer.toString(components));
        } catch (RuntimeException e) {
            getLogger().log(java.util.logging.Level.WARNING, "私密投递转发失败", e);
            return false;
        }
    }

    /** Broadcast a template with %item% replaced by a snapshot of the supplied item. Global/main thread only. */
    public void broadcastItemAnnouncement(Player sender, String template, org.bukkit.inventory.ItemStack item) {
        if (!isEnabled() || sender == null || !sender.isOnline() || template == null || item == null || item.getType().isAir()) {
            throw new IllegalArgumentException("An online sender, template and item are required");
        }
        if (!com.liu.liuchat.util.Schedulers.isGlobalThread()) {
            if (com.liu.liuchat.util.Schedulers.isFolia()) {
                com.liu.liuchat.util.Schedulers.run(this, () -> broadcastItemAnnouncement(sender, template, item));
                return;
            }
            throw new IllegalStateException("Announcements must be sent on the server thread");
        }
        // 禁言期间同样不能公屏展示物品（与聊天里的 [i] 一致），避免借公告 API 绕过禁言
        if (muteService != null
                && muteService.blocksItemShow(sender.getUniqueId().toString(), sender.getName(), true)) {
            messageManager.send(sender, "item.muted");
            return;
        }
        String snapshot = items.snapshot(item);
        if (snapshot.isEmpty()) throw new IllegalArgumentException("Announcement item exceeds snapshot size limit");
        chatService.broadcastItemAnnouncement(configManager.server(), sender.getName(), sender.getUniqueId().toString(), template, snapshot);
        crossServer.publishItemAnnouncement(sender, template, snapshot);
    }

    @Override
    public void onDisable() {
        if (qqBot != null) {
            qqBot.close();
            qqBot = null;
        }
        if (socialMenu != null) socialMenu.closeAll();
        if (mailService != null) mailService.close();
        if (friendService != null) friendService.close();
        if (playerDirectory != null) playerDirectory.close();
        if (channels != null) channels.close();
        getServer().getServicesManager().unregisterAll(this);
        if (chatWorkspace != null) {
            try {
                chatWorkspace.close();
            } catch (RuntimeException e) {
                getLogger().log(java.util.logging.Level.FINE, "注销 ArcMenu 工作区失败", e);
            }
            chatWorkspace = null;
        }
        if (chatService != null) chatService.closeHornDisplay();
        if (reminders != null) reminders.close();
        if (sharedConfig != null) sharedConfig.close();
        if (items != null) items.closePreviews();
        if (crossServer != null) {
            crossServer.close();
        }
        if (chatLogs != null) chatLogs.close();
        if (aiSessions != null) {
            aiSessions.close();
        }
        if (database != null) {
            database.close();
        }
        instance = null;
    }
}
