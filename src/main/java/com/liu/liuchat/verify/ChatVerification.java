package com.liu.liuchat.verify;

import com.liu.liuchat.config.ConfigManager;
import com.liu.liuchat.storage.Database;
import com.liu.liuchat.util.Schedulers;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** One contextual map ID per server, independent of resource packs and player count. */
public final class ChatVerification implements Listener {
    private final JavaPlugin plugin;
    private final ConfigManager config;
    private final Database database;
    private final NamespacedKey marker;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private volatile MapView view;
    private MapRenderer renderer;

    private static final class Session {
        final MapChallenge.Attempts attempts = new MapChallenge.Attempts();
        volatile MapChallenge.Question question;
        boolean loading, lookedUp, wantView, writing, passed;
        long nextShow, nextPrompt, nextSubmit;
    }

    public ChatVerification(JavaPlugin plugin, ConfigManager config, Database database) {
        this.plugin = plugin;
        this.config = config;
        this.database = database;
        marker = new NamespacedKey(plugin, "chat_verification_map");
    }

    private boolean required(Player p) {
        return config.chatVerificationEnabled() && !p.hasPermission("liuchat.verify.bypass");
    }

    /** Run only on the player's owning thread. Never queues or republishes the original text. */
    public boolean permit(Player player) {
        if (!required(player)) return true;
        Session s = sessions.computeIfAbsent(player.getUniqueId(), ignored -> new Session());
        if (s.passed) return true;
        long now = System.currentTimeMillis();
        if (!s.loading && !s.lookedUp && !s.writing) load(player, s, false);
        if (now >= s.nextPrompt) {
            s.nextPrompt = now + 2_000;
            player.sendMessage(net.kyori.adventure.text.Component.text(
                        "发公开频道或喇叭前，请先完成图片验证。原消息未发送。 ",
                        net.kyori.adventure.text.format.NamedTextColor.YELLOW)
                    .append(net.kyori.adventure.text.Component.text("[打开验证地图]",
                                    net.kyori.adventure.text.format.NamedTextColor.AQUA)
                            .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/liuc verify"))));
        }
        return false;
    }

    private void load(Player p, Session s, boolean open) {
        s.loading = true;
        s.wantView = open;
        UUID id = p.getUniqueId();
        Schedulers.runAsync(plugin, () -> {
            boolean passed = database.hasChatVerification(id.toString());
            Schedulers.runFor(plugin, p, () -> {
                if (sessions.get(id) != s || !p.isOnline()) return;
                s.loading = false;
                s.lookedUp = true;
                boolean showRequested = s.wantView;
                s.wantView = false;
                if (passed) {
                    s.passed = true;
                    clear(p, s);
                    if (showRequested) p.sendMessage("§a你已完成聊天验证，可以发言。");
                } else if (showRequested && required(p)) show(p, s, false);
            });
        });
    }

    public void command(Player p, String[] args) {
        if (!required(p)) {
            p.sendMessage("§a你不需要进行聊天验证。");
            return;
        }
        Session s = sessions.computeIfAbsent(p.getUniqueId(), ignored -> new Session());
        if (s.passed) {
            p.sendMessage("§a你已完成聊天验证，可以发言。");
        } else if (s.loading || s.writing) {
            if (s.loading && args.length == 0) s.wantView = true;
            p.sendMessage("§e正在检查验证状态。");
        } else if (args.length == 0 || (args.length == 1 && args[0].equalsIgnoreCase("refresh"))) {
            boolean refresh = args.length == 1;
            if (!s.lookedUp) load(p, s, true);
            else show(p, s, refresh);
        } else if (args.length == 1 && args[0].matches("[0-9]{5}")) {
            submit(p, s, args[0]);
        } else {
            p.sendMessage("§e打开图片：/liuc verify；换图：/liuc verify refresh；提交：/liuc verify <五位数字>。");
        }
    }

    private void show(Player p, Session s, boolean refresh) {
        long now = System.currentTimeMillis();
        if (s.attempts.blocked(now)) {
            p.sendMessage("§e尝试次数过多，30 秒后再试。");
            return;
        }
        if (now < s.nextShow) return;
        s.nextShow = now + 2_000;
        if (view == null) {
            p.sendMessage("§c验证地图不可用，请联系管理。你仍可正常游玩。");
            return;
        }
        removeItems(p);
        PlayerInventory inv = p.getInventory();
        int chosen = inv.getHeldItemSlot();
        int hotbar = -1;
        boolean offhand = inv.getItemInOffHand().getType().isAir();
        if (!offhand) {
            if (empty(inv.getItem(chosen))) hotbar = chosen;
            else for (int i = 0; i < 9; i++) if (empty(inv.getItem(i))) { hotbar = i; break; }
        }
        if (!offhand && hotbar == -1) {
            p.sendMessage("§e请腾出一个快捷栏或副手空位，再输入 /liuc verify。不会替换你的物品。");
            return;
        }
        MapChallenge.Question q = s.question;
        boolean newQuestion = refresh || q == null || now >= q.expires();
        if (newQuestion) q = MapChallenge.create(now);
        s.question = q;
        ItemStack map = new ItemStack(Material.FILLED_MAP);
        MapMeta meta = (MapMeta) map.getItemMeta();
        meta.setMapView(view);
        meta.getPersistentDataContainer().set(marker, PersistentDataType.BYTE, (byte) 1);
        map.setItemMeta(meta);
        if (offhand) inv.setItemInOffHand(map);
        else inv.setItem(hotbar, map);
        MapChallenge.Question displayed = q;
        Schedulers.runForLater(plugin, p, () -> {
            if (s.question == displayed) p.sendMap(view);
        }, 1L);
        if (newQuestion) Schedulers.runForLater(plugin, p, () -> {
            if (s.question == displayed) clear(p, s);
        }, Math.max(2, (displayed.expires() - now + 49) / 50));
        p.sendMessage("§e查看" + (offhand ? "副手地图" : "快捷栏第 " + (hotbar + 1) + " 格的地图")
                + "，输入 §f/liuc verify <五位数字>§e。答对后请重新发送原消息。");
    }

    private void submit(Player p, Session s, String answer) {
        long now = System.currentTimeMillis();
        if (now < s.nextSubmit) return;
        s.nextSubmit = now + 500;
        switch (s.attempts.check(s.question, answer, now)) {
            case WRONG -> p.sendMessage("§c答案不正确，再看一下地图。");
            case EXPIRED -> {
                clear(p, s);
                p.sendMessage("§e没有有效的验证码，请输入 /liuc verify。");
            }
            case COOLDOWN -> {
                clear(p, s);
                p.sendMessage("§e尝试次数过多，30 秒后再试。");
            }
            case CORRECT -> {
                clear(p, s);
                s.writing = true;
                UUID id = p.getUniqueId();
                Schedulers.runAsync(plugin, () -> {
                    boolean saved = database.saveChatVerification(id.toString());
                    Schedulers.runFor(plugin, p, () -> {
                        if (sessions.get(id) != s || !p.isOnline()) return;
                        s.writing = false;
                        s.passed = true;
                        p.sendMessage(saved ? "§a验证通过，请重新发送原消息。"
                                : "§a本次连接已验证。§e存储不可用，重连或换服可能要再验证。");
                    });
                });
            }
        }
    }

    public void reload() {
        Schedulers.runGlobal(plugin, () -> {
            if (config.chatVerificationEnabled()) {
                if (view == null) initMap();
            } else {
                Schedulers.forEachPlayer(plugin, p -> {
                    Session s = sessions.remove(p.getUniqueId());
                    if (s != null) clear(p, s);
                });
            }
        });
    }

    private void initMap() {
        if (Bukkit.getWorlds().isEmpty()) return;
        try {
            var file = plugin.getDataFolder().toPath().resolve("verification-map-id.txt");
            if (Files.isRegularFile(file)) {
                try { view = Bukkit.getMap(Integer.parseInt(Files.readString(file).trim())); }
                catch (NumberFormatException ignored) { }
            }
            if (view == null) {
                view = Bukkit.createMap(Bukkit.getWorlds().getFirst());
                Files.writeString(file, Integer.toString(view.getId()));
            }
            for (MapRenderer existing : view.getRenderers()) view.removeRenderer(existing);
            renderer = new MapRenderer(true) {
                private final Map<MapCanvas, MapChallenge.Question> last = new WeakHashMap<>();
                @Override public synchronized void render(MapView map, MapCanvas canvas, Player player) {
                    Session s = sessions.get(player.getUniqueId());
                    MapChallenge.Question q = s == null ? null : s.question;
                    if (q != null && System.currentTimeMillis() >= q.expires()) q = null;
                    if (q == null) {
                        if (last.remove(canvas) != null)
                            for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++)
                                canvas.setPixelColor(x, y, java.awt.Color.BLACK);
                    } else if (last.get(canvas) != q) {
                        canvas.drawImage(0, 0, q.image());
                        last.put(canvas, q);
                    }
                }
            };
            view.addRenderer(renderer);
        } catch (java.io.IOException | RuntimeException e) {
            view = null;
            plugin.getLogger().log(java.util.logging.Level.WARNING, "聊天验证地图初始化失败", e);
        }
    }

    private static boolean empty(ItemStack item) { return item == null || item.getType().isAir(); }

    private boolean tagged(ItemStack item) {
        return item != null && item.getType() == Material.FILLED_MAP && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(marker, PersistentDataType.BYTE);
    }

    private void removeItems(Player player) {
        PlayerInventory inventory = player.getInventory();
        for (int i = 0; i < inventory.getSize(); i++) {
            if (tagged(inventory.getItem(i))) inventory.setItem(i, null);
        }
        if (tagged(player.getItemOnCursor())) player.setItemOnCursor(null);
    }

    private void clear(Player p, Session s) {
        s.question = null;
        removeItems(p);
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        removeItems(p);
        if (!required(p)) return;
        Session s = sessions.computeIfAbsent(p.getUniqueId(), ignored -> new Session());
        load(p, s, false);
    }

    @EventHandler public void leave(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        Session s = sessions.remove(p.getUniqueId());
        if (s != null) clear(p, s);
        else removeItems(p);
    }

    @EventHandler public void death(PlayerDeathEvent event) {
        event.getDrops().removeIf(this::tagged);
        Session s = sessions.get(event.getEntity().getUniqueId());
        if (s != null) clear(event.getEntity(), s);
    }

    @EventHandler(ignoreCancelled = true) public void drop(PlayerDropItemEvent event) {
        if (tagged(event.getItemDrop().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true) public void interact(PlayerInteractEntityEvent event) {
        if (tagged(event.getPlayer().getInventory().getItem(event.getHand()))
                && event.getRightClicked() instanceof org.bukkit.entity.ItemFrame) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true) public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player p)) return;
        int slot = event.getHotbarButton();
        if (tagged(event.getCurrentItem()) || tagged(event.getCursor())
                || (slot >= 0 && tagged(p.getInventory().getItem(slot)))
                || (event.getClick() == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND
                    && tagged(p.getInventory().getItemInOffHand()))) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true) public void drag(InventoryDragEvent event) {
        if (tagged(event.getOldCursor())) event.setCancelled(true);
    }

    public void close() {
        if (!Schedulers.isFolia()) for (Player p : Bukkit.getOnlinePlayers()) removeItems(p);
        sessions.clear();
        if (view != null && renderer != null) view.removeRenderer(renderer);
    }
}
