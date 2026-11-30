package com.liu.liuchat.service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 沉浸聊天的「当前房间」状态与每行文本排版。
 * <p>
 * ArcMenu 的 text 节点只能按 offset.x 居中（{@code alignment: left} 在 4.0.5 上实测不生效），
 * 所以每行按等宽补空格把整行推到固定宽度：别人的消息尾部补空格（靠左），
 * 自己的消息头部补空格（靠右），视觉上就是左/右两侧的聊天气泡。
 */
public final class ChatRooms {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm")
            .withZone(ZoneId.systemDefault());
    /** 一行目标宽度，单位≈一个中文字；202 宽的卡片在 size 4.2 下约放 44 个中文字。 */
    private static final double LINE_UNITS = 42.0;
    private static final double SPACE_UNITS = 0.28;
    private static final double ASCII_UNITS = 0.55;

    private final ChatHistory history;
    private final Map<UUID, String> rooms = new ConcurrentHashMap<>();
    private final Map<UUID, String> labels = new ConcurrentHashMap<>();
    private final Map<UUID, String> peers = new ConcurrentHashMap<>();

    public ChatRooms(ChatHistory history) {
        this.history = history;
    }

    public ChatHistory history() {
        return history;
    }

    /** 进入房间：{@code room} 是房间键，{@code label} 是标题，{@code peer} 是私聊对象名（公共频道为 null）。 */
    public void enter(UUID player, String room, String label, String peer) {
        if (player == null || room == null) return;
        rooms.put(player, room);
        labels.put(player, label == null ? "" : label);
        if (peer == null || peer.isBlank()) peers.remove(player);
        else peers.put(player, peer);
    }

    public String room(UUID player) {
        return rooms.get(player);
    }

    public String label(UUID player) {
        return labels.getOrDefault(player, "");
    }

    public String peer(UUID player) {
        return peers.get(player);
    }

    public void leave(UUID player) {
        rooms.remove(player);
        labels.remove(player);
        peers.remove(player);
    }

    /**
     * 菜单里 {@code %liuchat_room_1%}~{@code %liuchat_room_N%} 的内容，1 是最上面一行、N 是最新一行。
     * 房间没记录或行数不够时返回空串（菜单里对应的行就是空白）。
     */
    public List<String> lines(UUID player, int count, String me) {
        List<String> out = new ArrayList<>(count);
        String room = rooms.get(player);
        List<ChatHistory.Line> recent = room == null ? List.of()
                : history.recent(room, count);
        int blank = count - recent.size();
        for (int i = 0; i < blank; i++) out.add("");
        for (ChatHistory.Line line : recent) out.add(format(line, me));
        return out;
    }

    /** 一行：{@code 12:34 名 内容}，别人的靠左、自己的靠右。 */
    String format(ChatHistory.Line line, String me) {
        String time = TIME.format(Instant.ofEpochMilli(line.at()));
        String speaker = line.speaker() == null ? "" : line.speaker();
        String text = line.text() == null ? "" : line.text();
        String body = "&8" + time + " &7" + speaker + " &8» &f" + text;
        String plain = time + " " + speaker + " " + text;
        double width = width(plain);
        if (width > LINE_UNITS) {
            body = truncate(time, speaker, text);
            plain = plainOf(body);
            width = width(plain);
        }
        int pad = (int) Math.max(0, Math.round((LINE_UNITS - width) / SPACE_UNITS));
        String spaces = " ".repeat(pad);
        boolean own = line.own() || (me != null && me.equalsIgnoreCase(speaker));
        return own ? spaces + body : body + spaces;
    }

    private static String truncate(String time, String speaker, String text) {
        StringBuilder sb = new StringBuilder(text);
        while (sb.length() > 0 && width(time + " " + speaker + " " + sb) > LINE_UNITS) {
            sb.setLength(sb.length() - 1);
        }
        String trimmed = sb.toString();
        if (trimmed.length() < text.length()) trimmed = trimmed + "…";
        return "&8" + time + " &7" + speaker + " &8» &f" + trimmed;
    }

    /** 去掉颜色码，只留可测量的正文。 */
    private static String plainOf(String colored) {
        StringBuilder sb = new StringBuilder(colored.length());
        for (int i = 0; i < colored.length(); i++) {
            char c = colored.charAt(i);
            if (c == '&' && i + 1 < colored.length()) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** 粗略字宽：中文 1，ASCII 0.55，空格 0.28（与 MiSans 的实测比例接近即可）。 */
    static double width(String text) {
        double sum = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '&' && i + 1 < text.length() && isColorCode(text.charAt(i + 1))) {
                i++;
                continue;
            }
            if (c == ' ') sum += SPACE_UNITS;
            else if (c < 0x2E80) sum += ASCII_UNITS;
            else sum += 1.0;
        }
        return sum;
    }

    private static boolean isColorCode(char c) {
        return "0123456789abcdefklmnorABCDEFKLMNOR".indexOf(c) >= 0;
    }

    /** 公共频道/私聊的房间标签。 */
    public static String publicLabel() {
        return "世界频道";
    }

    public static String tellLabel(String name) {
        return name == null || name.isBlank() ? "私聊" : name;
    }

    public static String normalize(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
    }
}
