package com.liu.liuchat.hook;

import com.liu.liuchat.config.ConfigManager;
import com.liu.liuchat.listener.ChatListener;
import com.liu.liuchat.model.MuteData;
import com.liu.liuchat.service.IgnoreService;
import com.liu.liuchat.service.MuteService;
import com.liu.liuchat.service.PlayerProfileService;
import com.liu.liuchat.service.TellService;
import com.liu.liuchat.storage.Database;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * %liuchat_xxx% 变量：
 * <ul>
 *   <li>%liuchat_server% —— 子服标识</li>
 *   <li>%liuchat_world% —— 玩家所在世界</li>
 *   <li>%liuchat_nick% —— 聊天昵称（未设置时为原名）</li>
 *   <li>%liuchat_nick_raw% —— 已设置的聊天昵称（未设置时为空）</li>
 *   <li>%liuchat_muted% —— 是否被禁言 true/false</li>
 *   <li>%liuchat_muted_time% —— 禁言剩余时长（永久/空）</li>
 *   <li>%liuchat_muted_reason% —— 禁言原因（未禁言为空）</li>
 *   <li>%liuchat_ignore_count% —— 屏蔽的玩家数</li>
 *   <li>%liuchat_ignore_1%%liuchat_ignore_8% —— 按屏蔽顺序取第 N 个名字（空位为 -）</li>
 *   <li>%liuchat_recent_contact% —— 最近一次成功私聊的对象（没有则 -）</li>
 *   <li>%liuchat_horn_balance% —— 喇叭余额（读库带 5 秒缓存，不可用为 -）</li>
 *   <li>%liuchat_cooldown% —— 剩余发言冷却秒数（0 = 可发言）</li>
 *   <li>%liuchat_ai% —— AI 助手是否可用 true/false</li>
 * </ul>
 *
 * <p>新变量只读内存状态；唯一的读库项 {@code horn_balance} 带短期缓存，
 * 避免出现在聊天格式里时每条消息都打数据库。空值返回 "-"，
 * 因为 DialogMenu 等面板把空字符串当成「未接入」。
 */
public final class LiuChatExpansion extends PlaceholderExpansion {

    private com.liu.liuchat.api.ChannelApi channels;
    public void setChannels(com.liu.liuchat.api.ChannelApi channels) { this.channels = channels; }

    /** 沉浸聊天的房间状态；ArcMenu 菜单未启用时为 null。 */
    private com.liu.liuchat.service.ChatRooms rooms;
    public void setRooms(com.liu.liuchat.service.ChatRooms rooms) { this.rooms = rooms; }

    /** 菜单里 {@code %liuchat_room_N%} 的行数（与 ArcMenu 房间页的行节点数一致）。 */
    public static final int ROOM_LINES = 9;

    private final ConfigManager config;
    private final MuteService muteService;
    private final PlayerProfileService profiles;
    private final IgnoreService ignores;
    private final TellService tellService;
    private final Database database;
    private final ChatListener chatListener;
    private final String version;
    /** 喇叭余额缓存：uuid -> [到期毫秒, 余额]。 */
    private final Map<String, long[]> hornCache = new ConcurrentHashMap<>();
    private static final long HORN_TTL_MILLIS = 5_000L;
    /** {@code %liuchat_ignore_N%} 支持的最大下标，与 ArcMenu 内置菜单的 ignore-1..8 对齐。 */
    public static final int INDEXED_IGNORE_LIMIT = 8;

    public LiuChatExpansion(ConfigManager config, MuteService muteService,
                            PlayerProfileService profiles, IgnoreService ignores,
                            TellService tellService, Database database,
                            ChatListener chatListener, JavaPlugin plugin) {
        this.config = config;
        this.muteService = muteService;
        this.profiles = profiles;
        this.ignores = ignores;
        this.tellService = tellService;
        this.database = database;
        this.chatListener = chatListener;
        this.version = plugin.getDescription().getVersion();
    }

    @Override
    public String getIdentifier() {
        return "liuchat";
    }

    @Override
    public String getAuthor() {
        return "liuxingyu2001";
    }

    @Override
    public String getVersion() {
        return version;
    }

    /** 插件重载后不把本扩展注销掉 */
    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onPlaceholderRequest(Player player, String params) {
        if (player == null || params == null) {
            return null;
        }
        String key = params.toLowerCase(Locale.ROOT);
        return switch (key) {
            case "channel", "channel_id" -> channels == null ? "-" : channels.current(player.getUniqueId()).id();
            case "channel_name" -> channels == null ? "-" : channels.current(player.getUniqueId()).displayName();
            case "channel_scope" -> channels == null ? "-" : channels.current(player.getUniqueId()).scope().name();
            case "channel_count" -> channels == null ? "0" : String.valueOf(channels.channels().size());
            case "channel_subscriptions" -> channels == null ? "-" : String.join(",", new java.util.TreeSet<>(channels.subscriptions(player.getUniqueId())));
            case "channel_can_send" -> String.valueOf(channels != null
                    && (channels.current(player.getUniqueId()).sendPermission().isBlank()
                    || player.hasPermission(channels.current(player.getUniqueId()).sendPermission()))
                    && (channels.current(player.getUniqueId()).receivePermission().isBlank()
                    || player.hasPermission(channels.current(player.getUniqueId()).receivePermission()))
                    && (channels.current(player.getUniqueId()).scope() != com.liu.liuchat.api.ChatChannel.Scope.MEMBERS
                    || channels.subscriptions(player.getUniqueId()).contains(channels.current(player.getUniqueId()).id())));
            case "server" -> config.server();
            case "world" -> player.getWorld().getName();
            case "nick" -> nick(profiles.get(player).nick(), player.getName());
            case "nick_raw" -> profiles.get(player).nick();
            case "muted", "muted_time", "muted_reason" -> mutedText(player, key);
            case "ignore_count" -> ignores == null ? "-"
                    : String.valueOf(ignores.names(player).size());
            case "recent_contact" -> recentContact(player);
            case "horn_balance" -> hornBalance(player);
            case "cooldown" -> chatListener == null ? "0"
                    : String.valueOf(chatListener.cooldownLeft(player, System.currentTimeMillis()));
            case "ai" -> String.valueOf(config.aiAssistantEnabled());
            default -> {
                String line = roomLine(player, key);
                yield line != null ? line : indexedIgnore(player, key);
            }
        };
    }

    /**
     * {@code %liuchat_room_peer%} 与 {@code %liuchat_room_1%}~{@code %liuchat_room_9%}：
     * 沉浸聊天房间的标题与逐行内容；1 是最上面一行。没有房间或行数不够时返回空串。
     */
    private String roomLine(Player player, String key) {
        if (rooms == null || !key.startsWith("room_")) return null;
        String rest = key.substring("room_".length());
        if (rest.equals("peer") || rest.equals("title")) {
            String label = rooms.label(player.getUniqueId());
            return label == null || label.isBlank() ? "-" : label;
        }
        int index;
        try {
            index = Integer.parseInt(rest);
        } catch (NumberFormatException e) {
            return null;
        }
        if (index < 1 || index > ROOM_LINES) return null;
        List<String> lines = rooms.lines(player.getUniqueId(), ROOM_LINES, player.getName());
        return index <= lines.size() ? lines.get(index - 1) : "";
    }

    /**
     * {@code %liuchat_ignore_1%} ~ {@code %liuchat_ignore_N%}：按屏蔽顺序取第 N 个名字。
     * ArcMenu 菜单需要「一行一个可点击条目」，而 PAPI 没有列表迭代，所以按固定下标暴露；
     * 空位返回 "-"，与其它变量一致。
     */
    private String indexedIgnore(Player player, String key) {
        if (!key.startsWith("ignore_")) return null;
        if (ignores == null) return "-";
        int index;
        try {
            index = Integer.parseInt(key.substring("ignore_".length()));
        } catch (NumberFormatException e) {
            return null;
        }
        if (index < 1 || index > INDEXED_IGNORE_LIMIT) return null;
        List<String> names = ignores.names(player);
        return index <= names.size() ? names.get(index - 1) : "-";
    }

    static String nick(String stored, String playerName) {
        return stored == null || stored.isBlank() ? playerName : stored;
    }

    /** 最近私聊对象：没有则用 "-"，避免面板把空串显示成「未接入」。 */
    private String recentContact(Player player) {
        if (tellService == null) return "-";
        String contact = tellService.recentContact(player.getUniqueId());
        return contact == null || contact.isBlank() ? "-" : contact;
    }

    /**
     * 喇叭余额：{@link Database#hornBalance} 是同步读（排在此前所有写之后），
     * 占位符可能每条聊天都解析，所以按玩家缓存 5 秒；数据库不可用返回 "-"。
     */
    private String hornBalance(Player player) {
        if (database == null) return "-";
        String uuid = player.getUniqueId().toString();
        long now = System.currentTimeMillis();
        long[] cached = hornCache.get(uuid);
        if (cached != null && cached[0] > now) {
            return balanceText((int) cached[1]);
        }
        int balance = database.hornBalance(uuid);
        hornCache.put(uuid, new long[]{now + HORN_TTL_MILLIS, balance});
        return balanceText(balance);
    }

    /** -1 表示存储不可用（内存模式或连接失败）。 */
    static String balanceText(int balance) {
        return balance < 0 ? "-" : String.valueOf(balance);
    }

    private String mutedText(Player player, String key) {
        Optional<MuteData> muted =
                muteService.check(player.getUniqueId().toString(), player.getName());
        if (muted.isEmpty()) {
            return "";
        }
        MuteData mute = muted.get();
        return switch (key) {
            case "muted" -> "true";
            case "muted_time" -> mute.isPermanent()
                    ? "永久"
                    : com.liu.liuchat.util.TextUtil.formatDuration(
                    mute.expireAt() - System.currentTimeMillis());
            default -> mute.reason() == null ? "" : mute.reason();
        };
    }
}
