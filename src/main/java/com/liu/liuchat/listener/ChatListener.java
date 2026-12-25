package com.liu.liuchat.listener;

import com.liu.liuchat.config.ConfigManager;
import com.liu.liuchat.config.MessageManager;
import com.liu.liuchat.model.MuteData;
import com.liu.liuchat.service.HourlyChatAudit;
import com.liu.liuchat.service.ChatReviewPolicy;
import com.liu.liuchat.service.ChatService;
import com.liu.liuchat.service.PublicChatAiService;
import com.liu.liuchat.service.CrossServerService;
import com.liu.liuchat.service.MuteService;
import com.liu.liuchat.util.RepeatCheck;
import com.liu.liuchat.util.Schedulers;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天主监听器：禁言 → 冷却 → 重复检测 → 本服分发 + 跨服转发。
 * 运行在异步聊天线程，所有集合都用并发安全的。
 */
public final class ChatListener implements Listener {

    private final JavaPlugin plugin;
    private final ConfigManager config;
    private final MessageManager messages;
    private final MuteService muteService;
    private final ChatService chatService;
    private final CrossServerService crossServer;
    private final HourlyChatAudit audit;

    /** 每人最近一次发言时间（冷却用） */
    private final Map<UUID, Long> lastChatAt = new ConcurrentHashMap<>();
    /** 重复/相似发言检测（含「上次发言」记录） */
    private final RepeatCheck repeats = new RepeatCheck();
    /** 公屏 AI 聊天（可选）：玩家发言交给它判定是否点名了 AI */
    private PublicChatAiService publicAi;
    /** QQ 官方机器人桥接（可选）：本服公屏同步到 QQ */
    private com.liu.liuchat.hook.qq.QqBotHook qqBot;

    public void setPublicChatAi(PublicChatAiService ai) { this.publicAi = ai; }

    public void setQqBot(com.liu.liuchat.hook.qq.QqBotHook qqBot) { this.qqBot = qqBot; }

    public ChatListener(JavaPlugin plugin, ConfigManager config, MessageManager messages,
                        MuteService muteService, ChatService chatService,
                        CrossServerService crossServer, HourlyChatAudit audit) {
        this.plugin = plugin;
        this.config = config;
        this.messages = messages;
        this.muteService = muteService;
        this.chatService = chatService;
        this.crossServer = crossServer;
        this.audit = audit;
    }

    /** 剩余发言冷却秒数（0 = 可以发言）；供 %liuchat_cooldown% 读取，只读内存不打库。 */
    public int cooldownLeft(Player player, long now) {
        int cooldown = config.cooldownSeconds(player);
        if (cooldown <= 0) {
            return 0;
        }
        long last = lastChatAt.getOrDefault(player.getUniqueId(), 0L);
        long waitMs = last + cooldown * 1000L - now;
        return waitMs <= 0 ? 0 : (int) ((waitMs + 999) / 1000);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent event) {
        // Cancel before handing off: Bukkit/PAPI/plugin messaging must run on the server thread.
        event.setCancelled(true);
        UUID uuid = event.getPlayer().getUniqueId();
        String text = event.getMessage();
        if (event.isAsynchronous()) {
            // Folia：聊天事件在任意线程触发，必须投递回该玩家所在区域线程。
            Schedulers.runFor(plugin, event.getPlayer(), () -> processChat(uuid, text));
        } else {
            processChat(uuid, text);
        }
    }

    private com.liu.liuchat.service.ChannelService channels;
    private com.liu.liuchat.verify.ChatVerification verification;
    public void setVerification(com.liu.liuchat.verify.ChatVerification verification) { this.verification = verification; }
    public void setChannels(com.liu.liuchat.service.ChannelService channels) { this.channels = channels; }

    private void processChat(UUID uuid, String text) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) {
            var result = sendChannel(player, channels.current(uuid).id(), text);
            if (result == com.liu.liuchat.api.ChannelApi.Result.NO_PERMISSION
                    || result == com.liu.liuchat.api.ChannelApi.Result.NOT_MEMBER)
                player.sendMessage("§c当前频道不可发言，请使用 /liuc channel global 切换频道。");
        }
    }

    public com.liu.liuchat.api.ChannelApi.Result sendChannel(Player player, String id, String text) {
        var channel = channels.channel(id).orElse(null);
        if (channel == null) return com.liu.liuchat.api.ChannelApi.Result.UNKNOWN_CHANNEL;
        var access = channels.access(player, channel);
        if (access != com.liu.liuchat.api.ChannelApi.Result.SENT) return access;
        if (text == null || text.isBlank() || text.length() > 4096) return com.liu.liuchat.api.ChannelApi.Result.CANCELLED;
        if (channel.isPublic() && verification != null && !verification.permit(player))
            return com.liu.liuchat.api.ChannelApi.Result.CANCELLED;
        var channelEvent = new com.liu.liuchat.api.event.ChannelMessageEvent(player, channel, text);
        Bukkit.getPluginManager().callEvent(channelEvent);
        if (channelEvent.isCancelled()) return com.liu.liuchat.api.ChannelApi.Result.CANCELLED;
        text = channelEvent.getMessage();
        access = channels.access(player, channel);
        if (access != com.liu.liuchat.api.ChannelApi.Result.SENT) return access;
        if (text.isBlank() || text.length() > 4096) return com.liu.liuchat.api.ChannelApi.Result.CANCELLED;
        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();

        // 1. 禁言
        Optional<MuteData> muted = muteService.check(uuid.toString(), player.getName());
        if (muted.isPresent()) {
            MuteData mute = muted.get();
            messages.send(player, "chat.muted",
                    "${time}", messages.muteTimeText(mute),
                    "${reason}", mute.reason() == null ? "" : mute.reason());
            return com.liu.liuchat.api.ChannelApi.Result.MUTED;
        }

        // 2. 冷却
        int cooldown = config.cooldownSeconds(player);
        if (cooldown > 0) {
            long last = lastChatAt.getOrDefault(uuid, 0L);
            long waitMs = last + cooldown * 1000L - now;
            if (waitMs > 0) {
                long seconds = (waitMs + 999) / 1000;
                messages.send(player, "chat.cooldown", "${time}", String.valueOf(seconds));
                return com.liu.liuchat.api.ChannelApi.Result.COOLDOWN;
            }
        }
        // 3. 重复/相似发言；物品展示（[i]/[i12]/[盔甲]/[副手]）跳过（每次展示的物品可能不同，同文案不算刷屏）
        if (repeats.spam(uuid, text, now, config.repeatTime(), config.repeatSimilarity(),
                config.repeatMinLength(), chatService.isItemShow(text))) {
            messages.send(player, "chat.repeat");
            return com.liu.liuchat.api.ChannelApi.Result.REPEATED;
        }

        if (config.chatFilterEnabled() && ChatReviewPolicy.blocked(text, config.chatFilterMatchKeywords(),
                config.chatFilterAllKeywords(), config.chatFilterContacts(), config.chatFilterBlockIps(), config.chatFilterBlockDomains())
                && !player.hasPermission("liuchat.moderation.bypass")) {
            String shown = com.liu.liuchat.util.ColorParser.playerText(text,
                    player.hasPermission("liuchat.color"));
            if (channel.scope() == com.liu.liuchat.api.ChatChannel.Scope.GLOBAL) chatService.sendOwnChat(player, shown);
            else player.sendMessage("§7[" + channel.displayName() + "] " + player.getName() + ": " + shown);
            if (player.hasPermission("liuchat.moderation.blocked-notice"))
                messages.send(player, "ai.blocked-sender-notice");
            notifyModerators(player, text);
            return com.liu.liuchat.api.ChannelApi.Result.FILTERED;
        }
        lastChatAt.put(uuid, now);

        String message = com.liu.liuchat.util.ColorParser.playerText(text,
                player.hasPermission("liuchat.color"));

        if (channel.scope() != com.liu.liuchat.api.ChatChannel.Scope.GLOBAL) {
            chatService.broadcastChannel(player, message, channel);
            return com.liu.liuchat.api.ChannelApi.Result.SENT;
        }
        ChatService.Dispatch dispatch = chatService.broadcast(player, message);
        audit.record(uuid.toString(), player.getName(), text);
        crossServer.publishChat(player, dispatch.message(), dispatch.itemData(),
                dispatch.placeholders(), dispatch.nick());
        if (qqBot != null) qqBot.publishPlayerChat(player, dispatch.message());
        if (publicAi != null) publicAi.onLocalMessage(uuid.toString(), player.getName(), text);
        return com.liu.liuchat.api.ChannelApi.Result.SENT;
    }

    private void notifyModerators(Player sender, String text) {
        String notice = messages.get("ai.local-blocked-notify", "${player}", sender.getName(), "${message}", text);
        Schedulers.forEachPlayer(plugin, online -> {
            if (online.hasPermission("liuchat.moderation.notify")) online.sendMessage(notice);
        });
    }
    /** 退出时清掉该玩家的临时状态；禁言缓存是全局的，不动 */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        lastChatAt.remove(uuid);
        repeats.clear(uuid);
        if (channels != null) channels.forget(uuid);
    }
}
