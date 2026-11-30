package com.liu.liuchat.hook;

import org.bukkit.entity.Player;

import java.util.List;

/**
 * 聊天工作区：把 LiuChat 的状态、屏蔽列表、最近联系人做成可交互界面。
 * <p>
 * 这是<b>安全类型</b>——只用 Bukkit，不含 ArcMenu 任何类，因此命令层可以直接持有它；
 * 具体界面实现由 {@link ArcMenuBridge} 在确认 ArcMenu 可用后才加载。
 */
public interface ChatWorkspace {

    /**
     * 打开工作区。
     *
     * @return true = 已交给界面插件；false = 打开失败（调用方应提示）
     */
    boolean open(Player player, List<String> arguments);

    /** 注销菜单与处理器并释放资源（插件停用时调用）。 */
    void close();

    /** 配置重载：按磁盘上可能被改过的定义重建菜单；默认什么也不做。 */
    default void reload() { }

    /**
     * 打开某人的聊天房间（沉浸聊天）。
     *
     * @param peer 私聊对象名；{@code null}/空/{@code world} 表示公共世界频道
     * @return true = 已交给界面插件
     */
    default boolean openRoom(Player player, String peer) { return false; }

    /** 界面需要的数据来源；全部由 LiuChat 自己的服务提供，界面插件不碰业务数据。 */
    interface Deps {
        /** 聊天昵称（未设置时为原名）。 */
        String nickname(Player player);

        /** 禁言状态文本，未被禁言返回空串。 */
        String muteText(Player player);

        /** 剩余发言冷却秒数，0 = 可发言。 */
        int cooldown(Player player);

        /** 喇叭余额，-1 = 存储不可用。 */
        int hornBalance(Player player);

        /** 屏蔽的玩家名列表。 */
        List<String> ignored(Player player);

        /** 取消屏蔽；true = 本次确实移除了一个屏蔽项。 */
        boolean unignore(Player player, String name);

        /** 最近一次成功私聊的对象，没有则返回 null。 */
        String recentContact(Player player);

        /** 发送一条语言项消息（带前缀，Folia 安全）。 */
        void notify(Player player, String key);

        /** 取语言项原文并替换占位符（用于 ArcMenu 输入框标题）。 */
        String rawMessage(String key, String placeholderKey, String placeholderValue);

        /** 沉浸聊天的房间状态与逐行排版；ArcMenu 不可用时为 null。 */
        default com.liu.liuchat.service.ChatRooms rooms() { return null; }

        /** 在公共频道说一句话（会走完整聊天管线：禁言/冷却/跨服/审计）。 */
        default void say(Player player, String text) { }

        /** 发一条私聊（走 /tell 的同一条路径）。 */
        default void tell(Player player, String peer, String text) { }
    }
}
