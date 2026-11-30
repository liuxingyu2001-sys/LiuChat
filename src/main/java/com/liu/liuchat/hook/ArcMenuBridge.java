package com.liu.liuchat.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * ArcMenu 软依赖桥：条件判断与延迟加载。
 * <p>
 * 与 CraftEngine / CustomNameplates 的做法一致：<b>本类不出现任何 ArcMenu 类型</b>，
 * 真正引用 API 的实现类（{@link ArcMenuChatMenu}）只在 {@link #available()} 通过后、
 * 由 {@link #register} 的方法体首次加载，未安装 ArcMenu 时不会触发 {@code NoClassDefFoundError}。
 * <p>
 * 门槛只有两条：
 * <ul>
 *   <li>ArcMenu 已安装并已启用；</li>
 *   <li>其 API 提供 {@code REGISTERED_MENUS} 能力（ArcMenu 4.0.x 起，允许第三方插件注册菜单）。</li>
 * </ul>
 * ArcMenu 4.0.5 的 {@code plugin.yml} 已是 {@code folia-supported: true}，且不再依赖 ProtocolLib，
 * 所以这里<b>不再</b>限制 Folia 或 ProtocolLib —— 实际渲染是 ArcMenu 的菜单，与本插件无关。
 */
public final class ArcMenuBridge {

    private static final String API_CLASS = "com.fentai.arcmenu.api.ArcMenuApi";
    private static final String MENUS_CLASS = "com.fentai.arcmenu.api.ArcMenuMenus";
    private static final String CAPABILITY_CLASS = "com.fentai.arcmenu.api.ArcMenuCapability";

    private ArcMenuBridge() { }

    /** ArcMenu 聊天菜单当前是否可用。 */
    public static boolean available() {
        return unavailableReason() == null;
    }

    /**
     * 不可用原因；可用时返回 {@code null}。启动日志里直接打印，
     * 免得服主看到「没有菜单」却不知道为什么。
     */
    public static String unavailableReason() {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("ArcMenu");
        if (plugin == null) return "未安装 ArcMenu";
        if (!plugin.isEnabled()) return "ArcMenu 未启用";
        if (!classPresent(API_CLASS) || !classPresent(MENUS_CLASS) || !classPresent(CAPABILITY_CLASS)) {
            return "ArcMenu 版本过旧，缺少菜单注册 API（需要 4.0.x）";
        }
        return null;
    }

    /**
     * 注册聊天菜单。只在 {@link #available()} 为 true 时调用；实现类在此处才被类加载。
     *
     * @throws IllegalStateException ArcMenu API 服务未注册、缺少能力或内置菜单校验失败
     */
    public static ChatWorkspace register(JavaPlugin owner, ChatWorkspace.Deps deps) {
        return new ArcMenuChatMenu(owner, deps);
    }

    private static boolean classPresent(String name) {
        try {
            Class.forName(name, false, ArcMenuBridge.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return false;
        }
    }
}
