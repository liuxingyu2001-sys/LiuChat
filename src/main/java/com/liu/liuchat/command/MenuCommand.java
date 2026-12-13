package com.liu.liuchat.command;

import com.liu.liuchat.config.MessageManager;
import com.liu.liuchat.hook.DialogMenuBridge;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Locale;

/**
 * /liuc menu [页面]：打开聊天菜单界面。
 */
public final class MenuCommand implements ChatCommand {
    private final JavaPlugin plugin;
    private final MessageManager messages;

    public MenuCommand(JavaPlugin plugin, MessageManager messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    @Override public String name() { return "menu"; }
    @Override public boolean playerOnly() { return true; }

    @Override
    public void execute(CommandSender sender, String[] args) {
        Player player = (Player) sender;
        if (DialogMenuBridge.available()) {
            DialogMenuBridge.install(plugin); // 菜单被删或 DialogMenu 后装：这里补齐
            String page = args.length == 0 ? "" : args[0].trim();
            String command = "dmenu open " + DialogMenuBridge.MENU_ID
                    + (page.isEmpty() ? "" : " " + page);
            if (!player.performCommand(command)) {
                // DialogMenu 没注册 /dmenu，或菜单校验没通过
                messages.send(sender, "menu.failed");
            }
            return;
        }
        messages.send(sender, "menu.unavailable");
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        if (!DialogMenuBridge.available()) return List.of();
        return DialogMenuBridge.pages(plugin).stream()
                .filter(page -> page.toLowerCase(Locale.ROOT).startsWith(prefix))
                .toList();
    }
}
