package com.liu.liuchat.command;

import com.liu.liuchat.config.ConfigManager;
import com.liu.liuchat.config.MessageManager;
import com.liu.liuchat.model.MuteData;
import com.liu.liuchat.service.ChatService;
import com.liu.liuchat.service.CrossServerService;
import com.liu.liuchat.service.MuteService;
import com.liu.liuchat.storage.Database;
import com.liu.liuchat.util.ColorParser;
import com.liu.liuchat.util.ConsoleIdentity;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

public final class HornCommand implements ChatCommand {
    private final MessageManager messages;
    private final ConfigManager config;
    private final ChatService chat;
    private final CrossServerService cross;
    private final MuteService mutes;
    private final Database database;
    private final java.util.function.Predicate<Player> verification;

    public HornCommand(MessageManager messages, ConfigManager config, ChatService chat, CrossServerService cross,
                       MuteService mutes, Database database, java.util.function.Predicate<Player> verification) {
        this.messages = messages;
        this.config = config;
        this.chat = chat;
        this.cross = cross;
        this.mutes = mutes;
        this.database = database;
        this.verification = verification;
    }

    @Override public String name() { return "horn"; }
    @Override public String permission() { return "liuchat.horn"; }
    @Override public boolean playerOnly() { return false; }

    @Override public void execute(CommandSender sender, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("give")) {
            give(sender, args);
            return;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("balance")) {
            if (!(sender instanceof Player player)) {
                messages.send(sender, "player-only");
                return;
            }
            int balance = database.hornBalance(player.getUniqueId().toString());
            if (balance < 0) messages.send(player, "horn.storage");
            else messages.send(player, "horn.balance", "${count}", String.valueOf(balance));
            return;
        }
        if (args.length == 0 || String.join(" ", args).isBlank()) {
            messages.send(sender, "horn.usage");
            return;
        }
        String text = String.join(" ", args);
        if (sender instanceof Player player) playerHorn(player, text);
        else consoleHorn(sender, text);
    }

    /** 玩家喇叭：颜色受权限限制，需要禁言检查与喇叭余额。 */
    private void playerHorn(Player player, String text) {
        String message = ColorParser.playerText(text, player.hasPermission("liuchat.color"));
        if (cross.isEnabled()) {
            try {
                cross.validateHorn(player, message);
            } catch (java.io.IOException e) {
                messages.send(player, "horn.too-long");
                return;
            }
        }
        MuteData mute = mutes.check(player.getUniqueId().toString(), player.getName()).orElse(null);
        if (mute != null) {
            messages.send(player, "chat.muted", "${time}", messages.muteTimeText(mute),
                    "${reason}", mute.reason() == null ? "" : mute.reason());
            return;
        }
        if (!verification.test(player)) return;
        if (!database.spendHorn(player.getUniqueId().toString())) {
            messages.send(player, database.hornBalance(player.getUniqueId().toString()) < 0
                    ? "horn.storage" : "horn.empty");
            return;
        }
        chat.horn(player, message);
        cross.publishHorn(player, message);
    }

    /** 控制台 / 命令方块喇叭：不需要余额与禁言检查，颜色任意解析。 */
    private void consoleHorn(CommandSender sender, String text) {
        String name = config.consoleName();
        String uuid = ConsoleIdentity.ID.toString();
        String message = ColorParser.parse(text);
        if (cross.isEnabled()) {
            try {
                cross.validateHorn(uuid, name, message);
            } catch (java.io.IOException e) {
                messages.send(sender, "horn.too-long");
                return;
            }
        }
        chat.hornRemote(config.server(), uuid, name, message);
        cross.publishHorn(uuid, name, message, null);
    }

    private void give(CommandSender sender, String[] args) {
        if (!sender.hasPermission("liuchat.horn.give")) {
            messages.send(sender, "no-permission");
            return;
        }
        if (args.length != 3) {
            messages.send(sender, "horn.give-usage");
            return;
        }
        int amount;
        try { amount = Integer.parseInt(args[2]); }
        catch (NumberFormatException e) { amount = 0; }
        if (amount < 1 || amount > 100000) {
            messages.send(sender, "horn.give-invalid");
            return;
        }
        Player online = Bukkit.getPlayerExact(args[1]);
        OfflinePlayer target = online != null ? online : Bukkit.getOfflinePlayer(args[1]);
        int balance = database.addHorns(target.getUniqueId().toString(), amount);
        if (balance < 0) {
            messages.send(sender, "horn.storage");
            return;
        }
        messages.send(sender, "horn.give-success", "${player}",
                target.getName() == null ? args[1] : target.getName(), "${count}", String.valueOf(amount));
        if (online != null) messages.send(online, "horn.received", "${count}", String.valueOf(amount));
    }

    @Override public List<String> tabComplete(CommandSender sender, String[] args) {
        boolean mayGive = sender.hasPermission("liuchat.horn.give");
        if (args.length == 1) {
            var options = new java.util.ArrayList<String>();
            if (sender instanceof Player) options.add("balance");
            if (mayGive) options.add("give");
            return options.stream().filter(v -> v.startsWith(args[0].toLowerCase(java.util.Locale.ROOT))).toList();
        }
        if (args.length == 2 && mayGive && args[0].equalsIgnoreCase("give")) return onlinePlayers(args[1]);
        return List.of();
    }
}
