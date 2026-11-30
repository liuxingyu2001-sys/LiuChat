package com.liu.liuchat.service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 沉浸聊天用的短期聊天记录（只放内存，重启清空）。
 * <p>
 * 房间键：{@link #PUBLIC} 是公共世界频道；私聊用 {@link #tellRoom(UUID, UUID)} 的规范化二人键。
 * 每个房间保留最近 {@link #CAP} 条，ArcMenu 菜单按 {@code %liuchat_room_N%} 取尾部若干条。
 * <p>
 * 记录写入发生在聊天投递线程上（可能是区域线程），读取发生在变量解析/菜单刷新时，
 * 因此全部用并发容器 + 每房间版本号，刷新任务只在版本变化时重画菜单。
 */
public final class ChatHistory {

    public static final String PUBLIC = "world";
    private static final int CAP = 300;

    /** 一条聊天记录；{@code speaker} 是显示名，{@code own} 表示「我发的」。 */
    public record Line(long at, String speaker, String text, boolean own) { }

    private final Map<String, Deque<Line>> rooms = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> versions = new ConcurrentHashMap<>();

    /** 公共频道房间键。 */
    public static String publicRoom() {
        return PUBLIC;
    }

    /** 二人私聊房间键（用名字规范化，跨服/离线也能对上号，与先后顺序无关）。 */
    public static String tellRoom(String a, String b) {
        String left = a == null ? "?" : a.strip().toLowerCase(java.util.Locale.ROOT);
        String right = b == null ? "?" : b.strip().toLowerCase(java.util.Locale.ROOT);
        return left.compareTo(right) <= 0 ? "tell:" + left + ":" + right : "tell:" + right + ":" + left;
    }

    /** 追加一条记录；同一房间超过上限时丢最旧的。 */
    public void record(String room, Line line) {
        if (room == null || line == null) return;
        Deque<Line> queue = rooms.computeIfAbsent(room, key -> new ArrayDeque<>());
        synchronized (queue) {
            queue.addLast(line);
            while (queue.size() > CAP) queue.removeFirst();
        }
        versions.computeIfAbsent(room, key -> new AtomicLong()).incrementAndGet();
    }

    /** 取最近 {@code limit} 条（旧→新）。 */
    public List<Line> recent(String room, int limit) {
        Deque<Line> queue = rooms.get(room);
        if (queue == null || limit <= 0) return List.of();
        List<Line> all = new ArrayList<>(limit);
        synchronized (queue) {
            int skip = Math.max(0, queue.size() - limit);
            int index = 0;
            for (Line line : queue) {
                if (index++ >= skip) all.add(line);
            }
        }
        return all;
    }

    /** 房间版本号；用于「有新消息才刷新菜单」。 */
    public long version(String room) {
        AtomicLong value = versions.get(room);
        return value == null ? 0L : value.get();
    }

    /** 去掉 & 颜色码，记录里只留正文。 */
    public static String plain(String text) {
        if (text == null || text.indexOf('&') < 0) return text == null ? "" : text;
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '&' && i + 1 < text.length()) {
                i++;
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    public void clear() {
        rooms.clear();
        versions.clear();
    }
}
