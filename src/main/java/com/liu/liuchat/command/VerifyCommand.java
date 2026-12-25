package com.liu.liuchat.command;

import com.liu.liuchat.service.PlayerDirectoryService;
import com.liu.liuchat.util.Schedulers;
import com.liu.liuchat.verify.ChatVerification;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class VerifyCommand implements ChatCommand {
    public static final String RESET_PERMISSION = "liuchat.verify.reset";
    private final JavaPlugin plugin;
    private final ChatVerification verification;
    private final PlayerDirectoryService directory;

    public VerifyCommand(JavaPlugin plugin, ChatVerification verification, PlayerDirectoryService directory) {
        this.plugin = plugin;
        this.verification = verification;
        this.directory = directory;
    }

    @Override public String name() { return "verify"; }

    @Override public void execute(CommandSender sender, String[] args) {
        if (args.length > 0 && "reset".equalsIgnoreCase(args[0])) {
            if (!sender.hasPermission(RESET_PERMISSION)) {
                sender.sendMessage("§c没有重置聊天验证的权限。");
                return;
            }
            if (args.length != 2) {
                sender.sendMessage("§e用法：/liuc verify reset <玩家名或UUID>");
                return;
            }
            reset(sender, args[1]);
        } else if (sender instanceof Player player) {
            verification.command(player, args);
        } else {
            sender.sendMessage("§e控制台用法：liuc verify reset <玩家名或UUID>");
        }
    }

    private void reset(CommandSender sender, String target) {
        UUID id = tryUuid(target);
        if (id != null) {
            requestReset(sender, id, target);
        } else {
            directory.find(target).whenComplete((found, failure) -> {
                if (failure != null || found.isEmpty()) {
                    reply(sender, "§c找不到该玩家，请检查玩家名或输入 UUID。");
                    return;
                }
                var identity = found.orElseThrow();
                UUID resolved = tryUuid(identity.uuid());
                if (resolved == null) reply(sender, "§c玩家目录里的 UUID 无效。");
                else requestReset(sender, resolved, identity.name());
            });
        }
    }

    private void requestReset(CommandSender sender, UUID id, String display) {
        verification.reset(id, result -> reply(sender, switch (result) {
            case CLEARED -> "§a已清除 " + display + " 的聊天验证，下次公开发言需重新验证（免验证权限不变）。";
            case BUSY -> "§e该玩家的验证正在重置，请稍后再试。";
            case UNAVAILABLE -> "§c存储不可用，未清除聊天验证。";
        }));
    }

    private void reply(CommandSender sender, String text) {
        if (!plugin.isEnabled()) return;
        if (sender instanceof Player player) Schedulers.runFor(plugin, player, () -> player.sendMessage(text));
        else Schedulers.runGlobal(plugin, () -> sender.sendMessage(text));
    }

    static UUID tryUuid(String value) {
        if (!value.matches("(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) return null;
        return UUID.fromString(value);
    }

    static List<String> firstArgument(boolean player, boolean mayReset, String prefix) {
        String needle = prefix.toLowerCase(Locale.ROOT);
        if (player && mayReset) return List.of("refresh", "reset").stream().filter(x -> x.startsWith(needle)).toList();
        if (player) return "refresh".startsWith(needle) ? List.of("refresh") : List.of();
        return mayReset && "reset".startsWith(needle) ? List.of("reset") : List.of();
    }

    @Override public List<String> tabComplete(CommandSender sender, String[] args) {
        boolean mayReset = sender.hasPermission(RESET_PERMISSION);
        if (args.length == 1) return firstArgument(sender instanceof Player, mayReset, args[0]);
        if (args.length == 2 && mayReset && "reset".equalsIgnoreCase(args[0])) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream()
                    .filter(p -> !(sender instanceof Player viewer) || viewer.canSee(p))
                    .map(Player::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .sorted(String.CASE_INSENSITIVE_ORDER).toList();
        }
        // No proposed answer or digits, ever.
        return List.of();
    }
}
