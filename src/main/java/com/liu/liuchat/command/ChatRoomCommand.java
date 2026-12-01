package com.liu.liuchat.command;

import com.liu.liuchat.config.MessageManager;
import com.liu.liuchat.hook.ChatWorkspace;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /liuc chat [玩家|world]}：打开沉浸聊天房间。
 * <p>
 * 不填玩家 = 公共世界频道；填玩家 = 和该玩家的私聊房间。
 * 聊天消息上的点击事件会直接调 {@code /liuc chat <玩家>}，
 * 房间本身由 ArcMenu 渲染（历史 + 原生输入框），所以玩家不用离开菜单去聊天框打字。
 */
public final class ChatRoomCommand implements ChatCommand {

    /**
     * 点聊天消息时客户端还开着聊天栏；隔几 tick 再开菜单，
     * 让聊天栏先关掉，菜单就不会叠在聊天栏后面。
     */
    private static final long OPEN_DELAY_TICKS = 4L;

    private final org.bukkit.plugin.java.JavaPlugin plugin;
    private final MessageManager messages;
    private ChatWorkspace workspace;

    public ChatRoomCommand(org.bukkit.plugin.java.JavaPlugin plugin, MessageManager messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    public void setWorkspace(ChatWorkspace workspace) {
        this.workspace = workspace;
    }

    @Override public String name() { return "chat"; }
    @Override public boolean playerOnly() { return true; }

    @Override
    public void execute(CommandSender sender, String[] args) {
        Player player = (Player) sender;
        String peer = args.length == 0 ? "" : String.join(" ", args).strip();
        if (workspace == null) {
            // 没装 ArcMenu 就没有沉浸聊天房间；给一句能直接照抄的私聊提示
            // （聊天消息上点名字已经自动降级成预填这条命令，见 ChatPresentation#replySuggest）
            if (peer.isEmpty() || peer.equalsIgnoreCase("world")) {
                messages.send(sender, "menu.unavailable");
            } else {
                messages.send(sender, "menu.chat-fallback", "${player}", peer);
            }
            return;
        }
        ChatWorkspace target = workspace;
        com.liu.liuchat.util.Schedulers.runForLater(plugin, player, () -> {
            if (!player.isOnline()) return;
            closeChatScreen(player);
            if (!target.openRoom(player, peer)) {
                messages.send(player, "menu.failed");
            }
        }, OPEN_DELAY_TICKS);
    }

    /**
     * 关掉客户端还开着的聊天栏。
     * <p>
     * 1.21 里点击 {@code run_command} 只发命令、不关聊天界面，所以菜单会叠在聊天栏后面。
     * 服务端没有「关闭当前界面」的包，这里用「开一个空背包再立刻关掉」让客户端自己退出聊天栏：
     * 两个包同一个 tick 发出去，客户端同一帧处理完，看不到背包界面。
     */
    private static void closeChatScreen(Player player) {
        try {
            org.bukkit.inventory.Inventory dummy =
                    org.bukkit.Bukkit.createInventory(null, 9, net.kyori.adventure.text.Component.empty());
            player.openInventory(dummy);
            player.closeInventory();
        } catch (RuntimeException ignored) {
            // 关闭失败不影响开菜单
        }
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> names = new ArrayList<>();
        names.add("world");
        for (Player online : Bukkit.getOnlinePlayers()) {
            names.add(online.getName());
        }
        return names.stream()
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                .toList();
    }
}
