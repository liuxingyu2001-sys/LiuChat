package com.liu.liuchat.listener;

import com.liu.liuchat.config.ConfigManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;

import java.util.Locale;
import java.util.Map;

/** Routes conflicting short command labels to our namespaced Bukkit registrations. */
public final class CommandAliasListener implements Listener {
    private static final Map<String, String> ROUTES = Map.of(
            "msg", "msg", "tell", "tell", "w", "msg", "whisper", "msg",
            "reply", "reply", "r", "reply", "horn", "horn", "lb", "horn",
            "ignore", "ignore", "ignorelist", "ignorelist");
    private final ConfigManager config;

    private final org.bukkit.plugin.java.JavaPlugin plugin;
    public CommandAliasListener(org.bukkit.plugin.java.JavaPlugin plugin, ConfigManager config) {
        this.plugin = plugin;
        this.config = config;
    }

    /** Execution routing and argument suggestions must use the same command when labels conflict. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void complete(org.bukkit.event.server.TabCompleteEvent event) {
        if (!config.preferOwnCommands() || !(event.getSender() instanceof org.bukkit.entity.Player player)) return;
        String buffer = event.getBuffer();
        int end = buffer.indexOf(' ');
        if (!buffer.startsWith("/") || end < 1) return;
        String label = buffer.substring(1, end).toLowerCase(Locale.ROOT);
        String route = ROUTES.get(label);
        if (route == null) return;
        var command = plugin.getCommand(route);
        if (command == null) return;
        if (!command.testPermissionSilent(player)) {
            event.setCompletions(java.util.List.of());
            return;
        }
        var completer = command.getTabCompleter();
        if (completer == null) return;
        var options = completer.onTabComplete(player, command, label, buffer.substring(end + 1).split(" +", -1));
        event.setCompletions(options == null ? java.util.List.of() : options);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!config.preferOwnCommands()) return;
        String command = event.getMessage();
        int end = command.indexOf(' ');
        String label = command.substring(1, end < 0 ? command.length() : end).toLowerCase(Locale.ROOT);
        String route = ROUTES.get(label);
        if (route != null) event.setMessage("/liuchat:" + route + (end < 0 ? "" : command.substring(end)));
    }
}
