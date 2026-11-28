package com.liu.liuchat.service;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 多轮会话存储；会话键既可以用助手名（全服共享一份），
 * 也可以用 {@code 助手名#玩家UUID}（该玩家独享一份，见 ai.assistant.shared-memory
 * 与 npc-assistants.yml 的 shared-memory 开关）。
 * <p>
 * 共享模式下 NPC 右键、/lc ask、/lc dialog ai 解析到同一个助手名就共用同一份会话，
 * 任何一个玩家的提问和回答都会留下来给后续玩家当上下文，直到超过上限被裁掉；
 * 私有模式下同一玩家的多轮上下文仍保留，只是别的玩家看不到。
 * 内存读写全部在主线程；落盘是异步定时 + 关服同步，重启不丢。
 */
public final class AiSessionStore {

    /** 上下文裁剪与过期上限；messages &lt;= 0 表示关闭上下文。 */
    public record Limits(int messages, int chars, int ttlSeconds) {
        public boolean enabled() { return messages > 0; }
        /** 字符预算，0 = 不限制 */
        boolean unlimitedChars() { return chars <= 0; }
        /** 闲置过期秒数，0 = 永不过期 */
        boolean neverExpires() { return ttlSeconds <= 0; }
    }

    /** 一条问答；answer 为 null 表示请求还没回来，不计入上下文也不落盘。 */
    public static final class Turn {
        private final String assistant;
        private final String question;
        private String answer;

        private Turn(String assistant, String question, String answer) {
            this.assistant = assistant;
            this.question = question;
            this.answer = answer;
        }

        public String assistant() { return assistant; }
        public String question() { return question; }
        public String answer() { return answer; }
    }

    private static final class Session {
        private final ArrayDeque<Turn> turns = new ArrayDeque<>();
        private long lastActivity;
    }

    /** 单条回答落盘/入上下文的长度上限，防止一条超长回答吃掉整个字符预算 */
    private static final int MAX_STORED_ANSWER = 4000;
    private static final int MAX_ASSISTANT_KEY = 48;
    /** 单会话一次读取的轮次上限（保留最新）；配置上限最多 100 轮，超出只可能是手工或旧版文件 */
    private static final int MAX_LOADED_TURNS = 512;
    /** 会话数量护栏：按玩家记忆模式下会话数按玩家数增长，比共享模式放得更宽 */
    private static final int MAX_SESSIONS = 256;
    private static final long MAX_FILE_BYTES = 4L * 1024 * 1024;

    private final Path file;
    private final Logger log;
    private final Map<String, Session> sessions = new HashMap<>();
    private boolean dirty;
    private boolean persist = true;

    public AiSessionStore(Path file, Logger log) {
        this.file = file;
        this.log = log;
    }

    /** 是否写入 ai-sessions.json；false = 只留内存，重启即失 */
    public void setPersist(boolean persist) { this.persist = persist; }

    /** 读取上次保存的会话；单个损坏条目只跳过该条，整体无法解析时丢弃并告警，不影响启用。 */
    public synchronized void load() {
        sessions.clear();
        dirty = false;
        if (!persist || file == null || !Files.exists(file)) return;
        String content;
        try {
            if (Files.size(file) > MAX_FILE_BYTES) {
                log.warning("AI 会话文件过大，已忽略: " + file);
                return;
            }
            content = Files.readString(file, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            log.log(Level.WARNING, "AI 会话读取失败，已忽略该文件: " + ex);
            return;
        }
        if (content.isBlank()) return;
        JsonObject data;
        try {
            data = JsonParser.parseString(content).getAsJsonObject().getAsJsonObject("sessions");
        } catch (Exception ex) {
            log.log(Level.WARNING, "AI 会话文件无法解析，已忽略: " + ex);
            return;
        }
        if (data == null) return;
        long now = System.currentTimeMillis();
        int broken = 0;
        int droppedTurns = 0;
        for (String assistant : data.keySet()) {
            JsonElement raw = data.get(assistant);
            if (raw == null || !raw.isJsonObject()) {
                broken++;
                continue;
            }
            JsonObject value = raw.getAsJsonObject();
            try {
                ArrayDeque<Turn> loaded = new ArrayDeque<>();
                JsonElement rawTurns = value.get("turns");
                if (rawTurns == null) {
                    broken++;
                } else if (!rawTurns.isJsonArray()) {
                    broken++;
                } else {
                    for (JsonElement element : rawTurns.getAsJsonArray()) {
                        if (element == null || !element.isJsonObject()) {
                            broken++;
                            continue;
                        }
                        JsonObject turn = element.getAsJsonObject();
                        String question = text(turn, "q");
                        String answer = text(turn, "a");
                        if (question == null || answer == null) {
                            broken++;
                            continue;
                        }
                        loaded.addLast(new Turn(key(assistant), question, truncate(answer, MAX_STORED_ANSWER)));
                        if (loaded.size() > MAX_LOADED_TURNS) {
                            loaded.removeFirst();
                            droppedTurns++;
                        }
                    }
                }
                if (loaded.isEmpty()) continue;
                Session session = new Session();
                session.lastActivity = activity(value, now);
                session.turns.addAll(loaded);
                sessions.put(key(assistant), session);
            } catch (RuntimeException ex) {
                broken++;
            }
        }
        int before = sessions.size();
        evict();
        if (before > sessions.size())
            log.warning("AI 会话数量超过上限，已丢弃最久未活动的 " + (before - sessions.size()) + " 个会话");
        if (broken > 0) {
            log.warning("AI 会话文件有 " + broken + " 个损坏条目，已跳过；下次落盘会清掉");
            dirty = true;
        }
        if (droppedTurns > 0) {
            log.warning("AI 会话单个会话超过 " + MAX_LOADED_TURNS + " 轮，已丢弃最旧 " + droppedTurns + " 轮");
            dirty = true;
        }
    }

    /** 启动周期性异步保存（有改动才写盘）。 */
    public void start(JavaPlugin plugin) {
        long ticks = 30L * 20L;
        com.liu.liuchat.util.Schedulers.runAsyncTimer(plugin, this::saveIfDirty, ticks, ticks);
    }

    /** 关服时同步写盘，保证会话不丢。 */
    public synchronized void close() { save(); }

    public synchronized void saveIfDirty() { save(); }

    /**
     * 取该助手的历史上下文（含请求尚未返回的轮次之外的全部已完成问答），
     * 按时间从旧到新返回，且不超过 messages / chars 上限。
     */
    public List<AiClient.Msg> context(String assistant, Limits limits) {
        return context(assistant, limits, System.currentTimeMillis());
    }

    /** 供测试指定当前时间的重载。 */
    synchronized List<AiClient.Msg> context(String assistant, Limits limits, long now) {
        if (!limits.enabled()) return List.of();
        Session session = sessions.get(key(assistant));
        if (session == null) return List.of();
        expire(session, limits, now);
        trim(session, limits);
        List<AiClient.Msg> newestFirst = new ArrayList<>();
        int usedMessages = 0;
        int usedChars = 0;
        java.util.Iterator<Turn> newest = session.turns.descendingIterator();
        while (newest.hasNext()) {
            Turn turn = newest.next();
            if (turn.answer == null) continue;
            int size = turn.question.length() + turn.answer.length();
            if (usedMessages + 2 > limits.messages()) break;
            if (!limits.unlimitedChars() && usedChars + size > limits.chars()) break;
            usedMessages += 2;
            usedChars += size;
            newestFirst.add(new AiClient.Msg("assistant", turn.answer));
            newestFirst.add(new AiClient.Msg("user", turn.question));
        }
        Collections.reverse(newestFirst);
        return newestFirst;
    }

    /** 开一轮新的问答；answer 由 {@link #finish} 补上，失败则用 {@link #fail} 丢弃。 */
    public synchronized Turn open(String assistant, Limits limits, String question) {
        String name = key(assistant);
        Session session = sessions.get(name);
        if (session == null) {
            session = new Session();
            sessions.put(name, session);
            evict();
        } else {
            expire(session, limits, System.currentTimeMillis());
        }
        session.lastActivity = System.currentTimeMillis();
        Turn turn = new Turn(name, question, null);
        session.turns.addLast(turn);
        trim(session, limits);
        dirty = true;
        return turn;
    }

    /** 请求成功：把回答补进会话并按上限裁剪。 */
    public synchronized void finish(Turn turn, String answer, Limits limits) {
        if (turn == null || answer == null) return;
        Session session = sessions.get(turn.assistant);
        if (session == null || !session.turns.contains(turn)) return;
        turn.answer = truncate(answer, MAX_STORED_ANSWER);
        session.lastActivity = System.currentTimeMillis();
        trim(session, limits);
        dirty = true;
    }

    /** 请求失败：这轮问答整个丢掉，不留半截上下文。 */
    public synchronized void fail(Turn turn) {
        if (turn == null) return;
        Session session = sessions.get(turn.assistant);
        if (session != null && session.turns.remove(turn)) dirty = true;
    }

    /** 会话数量护栏：超过上限时丢最久没活动的那个。 */
    private void evict() {
        while (sessions.size() > MAX_SESSIONS) {
            String oldest = null;
            long oldestTime = Long.MAX_VALUE;
            for (Map.Entry<String, Session> entry : sessions.entrySet()) {
                if (entry.getValue().lastActivity < oldestTime) {
                    oldestTime = entry.getValue().lastActivity;
                    oldest = entry.getKey();
                }
            }
            if (oldest == null) return;
            sessions.remove(oldest);
            dirty = true;
        }
    }

    private void expire(Session session, Limits limits, long now) {
        if (limits.neverExpires()) return;
        if (now - session.lastActivity <= limits.ttlSeconds() * 1000L) return;
        if (!session.turns.isEmpty()) {
            session.turns.clear();
            dirty = true;
        }
    }

    /** 按消息数与字符预算从最旧开始丢弃，未完成的轮次不计入也不被丢。 */
    private void trim(Session session, Limits limits) {
        if (!limits.enabled()) {
            if (!session.turns.isEmpty()) {
                session.turns.clear();
                dirty = true;
            }
            return;
        }
        while (true) {
            int messages = 0;
            int chars = 0;
            for (Turn turn : session.turns) {
                if (turn.answer == null) continue;
                messages += 2;
                chars += turn.question.length() + turn.answer.length();
            }
            boolean overMessages = messages > limits.messages();
            boolean overChars = !limits.unlimitedChars() && chars > limits.chars();
            if (!overMessages && !overChars) return;
            Turn victim = null;
            for (Turn turn : session.turns) {
                if (turn.answer != null) {
                    victim = turn;
                    break;
                }
            }
            if (victim == null) return;
            session.turns.remove(victim);
            dirty = true;
        }
    }

    private void save() {
        if (!persist || file == null || !dirty) return;
        try {
            String json = serialized();
            int droppedSessions = 0;
            // load() 会忽略超过 MAX_FILE_BYTES 的会话文件：写盘前先丢最久没活动的会话，
            // 保证写出的文件下次一定能读回，而不是重启后整份历史凭空消失。
            while (byteLength(json) > MAX_FILE_BYTES && sessions.size() > 1) {
                int target = Math.max(1, sessions.size() / 8);
                for (int i = 0; i < target && sessions.size() > 1; i++) {
                    if (dropOldestSession()) droppedSessions++;
                }
                json = serialized();
            }
            // 只剩一个会话时丢会话压不下来：继续丢其中最旧的问答，否则写出的超大文件会被 load() 整份忽略
            int droppedTurns = 0;
            while (byteLength(json) > MAX_FILE_BYTES) {
                int removed = dropOldestTurns(Math.max(1, answeredTurnCount() / 8));
                if (removed == 0) break;
                droppedTurns += removed;
                json = serialized();
            }
            if (droppedSessions > 0)
                log.warning("AI 会话文件超过体积上限，已丢弃 " + droppedSessions + " 个最久未活动的会话");
            if (droppedTurns > 0)
                log.warning("AI 会话文件超过体积上限，已额外丢弃 " + droppedTurns + " 条最旧问答");
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            dirty = false;
        } catch (Exception ex) {
            log.log(Level.WARNING, "AI 会话保存失败: " + ex);
        }
    }

    private static int byteLength(String json) {
        return json.getBytes(StandardCharsets.UTF_8).length;
    }

    /** 把当前会话序列化成 ai-sessions.json 的内容（未完成的轮次不落盘）。 */
    private String serialized() {
        JsonObject root = new JsonObject();
        JsonObject data = new JsonObject();
        for (Map.Entry<String, Session> entry : sessions.entrySet()) {
            JsonArray turns = new JsonArray();
            for (Turn turn : entry.getValue().turns) {
                if (turn.answer == null) continue;
                JsonObject value = new JsonObject();
                value.addProperty("q", turn.question);
                value.addProperty("a", turn.answer);
                turns.add(value);
            }
            if (turns.isEmpty()) continue;
            JsonObject session = new JsonObject();
            session.addProperty("activity", entry.getValue().lastActivity);
            session.add("turns", turns);
            data.add(entry.getKey(), session);
        }
        root.addProperty("version", 1);
        root.add("sessions", data);
        return root.toString();
    }

    /** 丢弃最久没活动的会话；优先丢没有待回答轮次的，避免把正在等回答的上下文丢掉。 */
    private boolean dropOldestSession() {
        String victim = null;
        long oldest = Long.MAX_VALUE;
        for (Map.Entry<String, Session> entry : sessions.entrySet()) {
            if (hasPending(entry.getValue())) continue;
            if (entry.getValue().lastActivity < oldest) {
                oldest = entry.getValue().lastActivity;
                victim = entry.getKey();
            }
        }
        // 全部会话都在等回答时退而求其次，仍丢最久没活动的那个
        if (victim == null) {
            oldest = Long.MAX_VALUE;
            for (Map.Entry<String, Session> entry : sessions.entrySet()) {
                if (entry.getValue().lastActivity < oldest) {
                    oldest = entry.getValue().lastActivity;
                    victim = entry.getKey();
                }
            }
        }
        if (victim == null) return false;
        sessions.remove(victim);
        dirty = true;
        return true;
    }

    private static boolean hasPending(Session session) {
        for (Turn turn : session.turns) if (turn.answer == null) return true;
        return false;
    }

    /** 所有会话里已完成问答的总条数。 */
    private int answeredTurnCount() {
        int total = 0;
        for (Session session : sessions.values()) total += answeredTurns(session);
        return total;
    }

    private static int answeredTurns(Session session) {
        int total = 0;
        for (Turn turn : session.turns) if (turn.answer != null) total++;
        return total;
    }

    /** 从最久未活动、且还有已完成问答的会话里丢最旧的一条；返回实际删除条数。 */
    private int dropOldestTurns(int max) {
        int removed = 0;
        while (removed < max) {
            Session victim = null;
            for (Session session : sessions.values()) {
                if (answeredTurns(session) == 0) continue;
                if (victim == null || session.lastActivity < victim.lastActivity) victim = session;
            }
            if (victim == null) break;
            java.util.Iterator<Turn> turns = victim.turns.iterator();
            while (turns.hasNext()) {
                if (turns.next().answer != null) {
                    turns.remove();
                    removed++;
                    dirty = true;
                    break;
                }
            }
        }
        return removed;
    }

    private static long activity(JsonObject value, long now) {
        JsonElement element = value.get("activity");
        if (element != null && element.isJsonPrimitive()) {
            try {
                long parsed = element.getAsLong();
                if (parsed > 0) return parsed;
            } catch (RuntimeException ignored) {
                // 不是数字：按“刚刚活动”处理，别让整份会话因为一个字段被丢弃
            }
        }
        return now;
    }

    /** 按字符数截断；截断点落在代理对中间时少截一个字符，避免写出孤立的半个 emoji。 */
    private static String truncate(String value, int max) {
        if (max <= 0) return "";
        if (value.length() <= max) return value;
        int cut = max;
        if (Character.isHighSurrogate(value.charAt(cut - 1))) cut--;
        return value.substring(0, cut);
    }

    private static String text(JsonObject turn, String field) {
        JsonElement value = turn.get(field);
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive()) return null;
        String text = value.getAsString();
        return text.isBlank() ? null : text;
    }

    /**
     * 会话键归一化：不超长原样返回（与历史 ai-sessions.json 完全兼容）；
     * 超长键（玩家会话 {@code 助手#uuid}、公屏 {@code 助手#public}）直接截断会让不同键
     * 撞到同一份会话，改为保留前缀 + 内容哈希，既唯一又不超长。
     */
    private static String key(String assistant) {
        String value = assistant == null ? "" : assistant.strip();
        if (value.length() <= MAX_ASSISTANT_KEY) return value;
        return value.substring(0, MAX_ASSISTANT_KEY - 9) + "#"
                + AiAnswerCache.sha256(value).substring(0, 8);
    }
}
