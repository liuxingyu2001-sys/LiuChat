package com.liu.liuchat.verify;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;

/** Optional adapter to ArcMenu Premium 4's public API. No private SDK is shipped or required to build LiuChat. */
final class ArcMenuKeypad implements AutoCloseable {
    static final String MENU = "liuchat:chat-verify";
    private static final String MASK = "liuchat-verify-mask";
    private static final String FEEDBACK = "liuchat-verify-feedback";
    interface Click { void accept(Player player, UUID nonce, String region); }

    private final JavaPlugin owner;
    private final ClassLoader loader;
    private final Object api;
    private final Object menus;
    private final Object skip;
    private final Object meta;
    private final List<AutoCloseable> registrations = new ArrayList<>();
    private Object menuRegistration;
    private String menuTemplate;
    private int appliedScale;

    private ArcMenuKeypad(JavaPlugin owner, Plugin provider) throws ReflectiveOperationException {
        this.owner = owner;
        loader = provider.getClass().getClassLoader();
        api = Bukkit.getServicesManager().load(type("ArcMenuApi"));
        if (api == null) throw new IllegalStateException("ArcMenu API service unavailable");
        var capabilities = (Collection<?>) call("ArcMenuApi", api, "capabilities", sig());
        if (!capabilities.stream().anyMatch(x -> named(x, "REGISTERED_MENUS")))
            throw new IllegalStateException("ArcMenu lacks REGISTERED_MENUS");
        menus = call("ArcMenuApi", api, "menus", sig());
        skip = type("ArcMenuRegionResult").getField("SKIP_YAML").get(null);
        meta = type("ArcMenuStateScope").getField("META").get(null);
    }

    static ArcMenuKeypad connect(JavaPlugin owner, Click click, int scale) {
        Plugin provider = Bukkit.getPluginManager().getPlugin("ArcMenu");
        if (provider == null || !provider.isEnabled()) return null;
        ArcMenuKeypad bridge = null;
        try (var in = owner.getResource("arcmenu/chat-verify.yml")) {
            if (in == null) throw new IllegalStateException("menu resource is missing");
            bridge = new ArcMenuKeypad(owner, provider);
            bridge.register(new String(in.readAllBytes(), StandardCharsets.UTF_8), click, scale);
            return bridge;
        } catch (Exception | LinkageError e) {
            if (bridge != null) bridge.close();
            owner.getLogger().log(Level.WARNING, "ArcMenu 验证键盘不可用，将使用原版地图。", unwrap(e));
            return null;
        }
    }

    private void register(String yaml, Click click, int scale) throws ReflectiveOperationException {
        menuTemplate = yaml;
        appliedScale = clampScale(scale);
        menuRegistration = call("ArcMenuMenus", menus, "register", sig(Plugin.class, String.class, String.class),
                owner, MENU, menuYamlAtScale(yaml, appliedScale));
        remember(menuRegistration);
        for (int i = 0; i < 10; i++) registerRegion("key-" + i, click);
        for (String control : List.of("erase", "submit", "refresh", "cancel")) registerRegion(control, click);
    }

    static int clampScale(int scale) { return Math.max(44, Math.min(100, scale)); }

    static String menuYamlAtScale(String yaml, int scale) {
        var matcher = java.util.regex.Pattern.compile("(?m)^( +pixels-per-block: )\\d+ *$").matcher(yaml);
        return matcher.replaceFirst(match -> match.group(1) + clampScale(scale));
    }

    void resize(int scale) {
        int next = clampScale(scale);
        if (next == appliedScale || menuRegistration == null) return;
        try {
            call("ArcMenuMenuRegistration", menuRegistration, "update", sig(String.class, String.class, boolean.class),
                    menuYamlAtScale(menuTemplate, next), null, true);
            appliedScale = next;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            owner.getLogger().log(Level.WARNING, "ArcMenu 验证面板大小更新失败，保留旧尺寸。", unwrap(e));
        }
    }

    private void registerRegion(String id, Click click) throws ReflectiveOperationException {
        var handlerType = type("ArcMenuRegionHandler");
        InvocationHandler invoke = (proxy, method, args) -> {
            switch (method.getName()) {
                case "activate" -> {
                    try {
                        Object ctx = args[0];
                        if (!isInputButton(call("ArcMenuRegionContext", ctx, "getButton", sig()))) return skip;
                        Player p = (Player) call("ArcMenuRegionContext", ctx, "getPlayer", sig());
                        UUID nonce = nonce(call("ArcMenuRegionContext", ctx, "getSession", sig()));
                        if (nonce != null) click.accept(p, nonce, id);
                    } catch (Exception | LinkageError e) {
                        owner.getLogger().log(Level.WARNING, "ArcMenu 验证按钮处理失败。", unwrap(e));
                    }
                    return skip;
                }
                case "toString" -> { return "LiuChat verification/" + id; }
                case "hashCode" -> { return System.identityHashCode(proxy); }
                case "equals" -> { return proxy == args[0]; }
                default -> throw new UnsupportedOperationException(method.getName());
            }
        };
        Object handler = Proxy.newProxyInstance(loader, new Class<?>[]{handlerType}, invoke);
        remember(call("ArcMenuMenus", menus, "registerRegionHandler",
                sig(Plugin.class, String.class, String.class, handlerType), owner, MENU, id, handler));
    }

    boolean open(Player player, ArcKeypad keypad, Consumer<Boolean> callback) {
        try {
            setMeta(player, MASK, keypad.mask());
            setMeta(player, FEEDBACK, " ");
            Consumer<Object> outcome = result -> {
                try {
                    boolean opened = named(call("ArcMenuOpenOutcome", result, "getKind", sig()), "OPENED")
                            && keypad.nonce().equals(nonce(call("ArcMenuOpenOutcome", result, "getSession", sig())));
                    callback.accept(opened);
                } catch (ReflectiveOperationException | LinkageError e) {
                    callback.accept(false);
                }
            };
            Object request = call("ArcMenuMenus", menus, "open", sig(Plugin.class, Player.class, String.class, List.class, Consumer.class),
                    owner, player, MENU, keypad.arguments(), outcome);
            return request != null && Boolean.TRUE.equals(call("ArcMenuOpenRequest", request, "isAccepted", sig()));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            owner.getLogger().log(Level.WARNING, "无法打开 ArcMenu 验证键盘。", unwrap(e));
            return false;
        }
    }

    boolean current(Player player, UUID nonce) {
        try {
            Object sessions = call("ArcMenuApi", api, "sessions", sig());
            return nonce.equals(nonce(call("ArcMenuSessions", sessions, "current", sig(Player.class), player)));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return false;
        }
    }

    void update(Player player, ArcKeypad keypad, String message) {
        if (!current(player, keypad.nonce())) return;
        try {
            setMeta(player, MASK, keypad.mask());
            setMeta(player, FEEDBACK, message);
            call("ArcMenuApi", api, "refresh", sig(Player.class, String.class), player, "entry");
            call("ArcMenuApi", api, "refresh", sig(Player.class, String.class), player, "feedback");
        } catch (ReflectiveOperationException | LinkageError e) {
            owner.getLogger().log(Level.WARNING, "无法更新 ArcMenu 验证提示。", unwrap(e));
        }
    }

    void dismiss(Player player, ArcKeypad keypad) {
        if (!current(player, keypad.nonce())) return;
        try {
            call("ArcMenuApi", api, "close", sig(Player.class), player);
        } catch (ReflectiveOperationException | LinkageError e) {
            owner.getLogger().log(Level.WARNING, "无法关闭 ArcMenu 验证键盘。", unwrap(e));
        }
    }

    private UUID nonce(Object snapshot) throws ReflectiveOperationException {
        if (snapshot == null || !MENU.equals(call("ArcMenuSessionSnapshot", snapshot, "getId", sig()))) return null;
        List<?> args = (List<?>) call("ArcMenuSessionSnapshot", snapshot, "getArguments", sig());
        if (args.size() <= ArcKeypad.NONCE_ARG) return null;
        try { return UUID.fromString(String.valueOf(args.get(ArcKeypad.NONCE_ARG))); }
        catch (IllegalArgumentException e) { return null; }
    }

    private void setMeta(Player player, String key, String value) throws ReflectiveOperationException {
        Object state = call("ArcMenuApi", api, "state", sig());
        call("ArcMenuState", state, "set", sig(Player.class, type("ArcMenuStateScope"), String.class, String.class),
                player, meta, key, value);
    }

    private void remember(Object handle) throws ReflectiveOperationException {
        if (!(handle instanceof AutoCloseable closeable)
                || !Boolean.TRUE.equals(call("ArcMenuRegistration", handle, "isRegistered", sig())))
            throw new IllegalStateException("ArcMenu refused a menu or region registration");
        registrations.add(closeable);
    }

    @Override public void close() {
        for (int i = registrations.size() - 1; i >= 0; i--) {
            try { registrations.get(i).close(); }
            catch (Exception | LinkageError e) {
                owner.getLogger().log(Level.WARNING, "无法释放 ArcMenu 验证键盘注册。", unwrap(e));
            }
        }
        registrations.clear();
    }

    private Class<?> type(String simple) throws ClassNotFoundException {
        return Class.forName("com.fentai.arcmenu.api." + simple, false, loader);
    }

    private Object call(String contract, Object receiver, String method, Class<?>[] parameters, Object... args)
            throws ReflectiveOperationException {
        return type(contract).getMethod(method, parameters).invoke(receiver, args);
    }

    private static Class<?>[] sig(Class<?>... classes) { return classes; }
    static boolean isInputButton(Object value) {
        return named(value, "LEFT") || named(value, "RIGHT");
    }

    private static boolean named(Object value, String name) {
        return value instanceof Enum<?> e && e.name().equals(name);
    }
    private static Throwable unwrap(Throwable e) {
        return e instanceof InvocationTargetException t && t.getCause() != null ? t.getCause() : e;
    }
}
