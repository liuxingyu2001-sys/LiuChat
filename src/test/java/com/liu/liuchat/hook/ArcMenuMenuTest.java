package com.liu.liuchat.hook;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内置 ArcMenu 聊天菜单的契约测试。
 * <p>
 * 菜单会被 LiuChat 启动时逐份注册进 ArcMenu，两边只有 YAML 这一层约定：
 * 元素 ID 必须唯一（ArcMenu 会拒绝重复）、分页 id 必须与 Java 侧的常量一致、
 * 屏蔽行必须覆盖 ignore-1..8、文本里用的 {@code %liuchat_*%} 必须是
 * {@link LiuChatExpansion} 真正实现了的变量。改名不改测试，进游戏就会发现菜单打不开。
 */
class ArcMenuMenuTest {

    private static final Path RESOURCE = Path.of("src/main/resources/arcmenu/liuchat-chat.yml");

    /** 菜单里允许出现的 PAPI 变量（与 LiuChatExpansion 对齐）。 */
    private static final Set<String> SUPPORTED = Set.of(
            "server", "world", "nick", "nick_raw", "muted", "muted_time", "muted_reason",
            "ignore_count", "ignore_1", "ignore_2", "ignore_3", "ignore_4",
            "ignore_5", "ignore_6", "ignore_7", "ignore_8",
            "recent_contact", "horn_balance", "cooldown", "ai",
            "room_peer", "room_title",
            "room_1", "room_2", "room_3", "room_4", "room_5",
            "room_6", "room_7", "room_8", "room_9",
            "channel", "channel_id", "channel_name", "channel_scope", "channel_count",
            "channel_subscriptions", "channel_can_send");

    private static final Pattern PLACEHOLDER = Pattern.compile("%liuchat_([a-z0-9_]+)%");

    private static String source() throws Exception {
        if (Files.exists(RESOURCE)) return Files.readString(RESOURCE, StandardCharsets.UTF_8);
        try (var in = ArcMenuMenuTest.class.getClassLoader()
                .getResourceAsStream("arcmenu/liuchat-chat.yml")) {
            assertNotNull(in, "缺少内置资源 arcmenu/liuchat-chat.yml");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static List<YamlConfiguration> documents() throws Exception {
        List<YamlConfiguration> documents = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : source().split("\n", -1)) {
            if (line.strip().equals("---")) {
                addDocument(documents, current);
                current.setLength(0);
            } else {
                current.append(line).append('\n');
            }
        }
        addDocument(documents, current);
        return documents;
    }

    private static void addDocument(List<YamlConfiguration> documents, StringBuilder current) {
        String text = current.toString().strip();
        if (text.isEmpty()) return;
        documents.add(YamlConfiguration.loadConfiguration(new StringReader(text)));
    }

    @Test
    void hasFivePagesWithExpectedIds() throws Exception {
        List<String> ids = documents().stream().map(doc -> doc.getString("id")).toList();
        assertEquals(List.of("chat", "chat-ignored", "chat-recent", "chat-info", "chat-room"), ids);
    }

    @Test
    void roomPageBindsAnInlineInput() throws Exception {
        YamlConfiguration room = documents().get(4);
        ConfigurationSection backend = room.getConfigurationSection("backend");
        assertNotNull(backend);
        assertEquals("liuchat:chat-room", "liuchat:" + room.getString("id"));
        // 输入框是 room-edit，提交目标必须是另一个区域（ArcMenu 不允许 edit 与 submit 同 id）
        ConfigurationSection edit = backend.getConfigurationSection("room-edit");
        assertNotNull(edit, "房间页缺少 room-edit 输入框");
        assertEquals("Arcitx", edit.getString("type"));
        assertEquals("room-send", edit.getString("submit"));
        assertNotNull(backend.getConfigurationSection("room-send"), "缺少发送区域 room-send");
        String text = edit.getString("text");
        assertNotNull(text, "Arcitx 必须绑定一个前端 text 节点");
        assertNotNull(room.getConfigurationSection("frontend").getConfigurationSection(text),
                "Arcitx 绑定的 text 节点不存在: " + text);
    }

    @Test
    void elementIdsAreUniqueInsideEachPage() throws Exception {
        for (YamlConfiguration doc : documents()) {
            String page = doc.getString("id");
            Set<String> seen = new LinkedHashSet<>();
            ConfigurationSection frontend = doc.getConfigurationSection("frontend");
            ConfigurationSection backend = doc.getConfigurationSection("backend");
            assertNotNull(frontend, page + " 缺少 frontend");
            assertNotNull(backend, page + " 缺少 backend");
            collectFrontendIds(frontend, "frontend." + page, seen);
            for (String region : backend.getKeys(false)) {
                assertTrue(seen.add(region), "frontend/backend 元素 ID 重复: " + region);
            }
        }
    }

    /** 只把「带 type 的节点」当元素 ID，节点属性（width/offset/...）不算。 */
    private static void collectFrontendIds(ConfigurationSection section, String path, Set<String> seen) {
        for (String key : section.getKeys(false)) {
            ConfigurationSection node = section.getConfigurationSection(key);
            if (node == null || !node.contains("type")) continue;
            assertTrue(seen.add(key), path + " 元素 ID 重复: " + key);
            for (String groupKey : List.of("elements", "children")) {
                ConfigurationSection group = node.getConfigurationSection(groupKey);
                if (group != null) collectFrontendIds(group, path + "." + key, seen);
            }
        }
    }

    @Test
    void ignoredPageCoversEveryRowTheJavaSideHandles() throws Exception {
        YamlConfiguration ignored = documents().get(1);
        ConfigurationSection backend = ignored.getConfigurationSection("backend");
        assertNotNull(backend);
        for (int i = 1; i <= ArcMenuChatMenu.IGNORE_ROWS; i++) {
            assertTrue(backend.contains("ignore-" + i), "缺少屏蔽行 ignore-" + i);
        }
    }

    @Test
    void everyPageHasCloseAndWorkingTabTargets() throws Exception {
        for (YamlConfiguration doc : documents()) {
            ConfigurationSection backend = doc.getConfigurationSection("backend");
            assertNotNull(backend);
            assertTrue(backend.contains("close"), doc.getString("id") + " 缺少 close 区域");
            for (String key : backend.getKeys(false)) {
                List<?> actions = backend.getStringList(key + ".actions");
                for (Object action : actions) {
                    String text = String.valueOf(action);
                    if (!text.startsWith("open: liuchat:")) continue;
                    String target = text.substring("open: ".length());
                    assertTrue(ArcMenuChatMenu.STATUS_ID.equals(target)
                                    || ArcMenuChatMenu.IGNORED_ID.equals(target)
                                    || ArcMenuChatMenu.RECENT_ID.equals(target)
                                    || ArcMenuChatMenu.INFO_ID.equals(target)
                                    || ArcMenuChatMenu.ROOM_ID.equals(target),
                            "菜单里跳转到未知页面: " + target);
                }
            }
        }
    }

    @Test
    void placeholdersUsedAreImplemented() throws Exception {
        Matcher matcher = PLACEHOLDER.matcher(source());
        Set<String> used = new LinkedHashSet<>();
        while (matcher.find()) used.add(matcher.group(1));
        assertFalse(used.isEmpty(), "菜单里没有任何 PAPI 变量");
        for (String name : used) {
            assertTrue(SUPPORTED.contains(name), "菜单用了未实现的变量: %liuchat_" + name + "%");
        }
    }
}
