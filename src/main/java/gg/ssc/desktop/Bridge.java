package gg.ssc.desktop;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.ssc.Config;
import gg.ssc.world.Chests;
import gg.ssc.world.Waypoint;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefQueryCallback;
import org.cef.handler.CefMessageRouterHandlerAdapter;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The game bridge (ADR-0043, docs/design/ingame-desktop.md): pages in the
 * desktop call window.cefQuery with {"action": ..., "args": {...}}.
 * The caller is the origin of the frame as Chromium reports it, never
 * something the page says. SSC's own site gets the short list in
 * {@link #SSC_PAGE} and nothing else, so a broken or hacked site can't play
 * for you (ADR-0072). A third-party app staff added
 * (docs/design/third-party-apps.md) may do what the player switched on for it,
 * kept in {@link Grants}, as far as they agreed in the game ({@link Consent}).
 * Any other site gets the old read and waypoint actions once the player allows
 * them, and nothing else. No page reads or sends chat.
 *
 * docs/access-list.md lists every action and event; AccessListTest fails when
 * the two differ.
 */
final class Bridge extends CefMessageRouterHandlerAdapter {
    /** What an unlisted site may ask for, after the player allows it. */
    enum Level { READ, WORLD }

    /** Actions only SSC's own site may call. */
    static final String SSC_ONLY = "ssc";

    /** Every action a page can ask for, and the permission it needs, or SSC_ONLY. */
    static final Map<String, String> ACTIONS = actions();

    private static Map<String, String> actions() {
        Map<String, String> m = new LinkedHashMap<>();
        for (String a : List.of("player.get", "hand.get", "inventory.get", "scoreboard.get", "tablist.get", "nearby.get", "sign.get"))
            m.put(a, "you.read");
        for (String a : List.of("waypoint.set", "waypoint.clear", "outline.show", "outline.clear", "toast.show", "hud.text"))
            m.put(a, "world.show");
        for (String a : List.of("menu.get", "menu.click", "menu.close", "inventory.move", "hotbar.select"))
            m.put(a, "menus.act");
        for (String a : List.of("desktop.stepAside", "desktop.return", "block.use", "entity.use", "look.at"))
            m.put(a, "world.act");
        for (String a : List.of("command.run", "commands.plan"))
            m.put(a, "commands.run");
        for (String a : List.of("bank.deposit", "bank.pay", "register.start", "register.stop", "register.status",
                "settings.get", "settings.set", "grants.refresh",
                "browser.status", "browser.open", "browser.place", "browser.go", "browser.close"))
            m.put(a, SSC_ONLY);
        return Collections.unmodifiableMap(m);
    }

    /**
     * All SSC's own page may ask for: what Banking, Logistics, the taskbar and the
     * app setup use, and moving the website in SSC Browser, Discord and Watch together. The two that move money ask the player every time. It can't
     * read the player, run a command, click or touch items.
     */
    static final Set<String> SSC_PAGE = Set.of("bank.deposit", "bank.pay", "register.start", "register.stop", "register.status",
            "settings.get", "settings.set", "grants.refresh", "waypoint.set", "toast.show",
            "browser.status", "browser.open", "browser.place", "browser.go", "browser.close");

    /**
     * The permission an action needs, as staff approve it and players switch it
     * on (LINK_APP_PERMISSIONS in packages/shared); SSC_ONLY; or null when
     * there is no such action.
     */
    static String permissionOf(String action) {
        return ACTIONS.get(action);
    }

    /** The old per-site levels, for sites that are not third-party apps; null for anything else. */
    static Level levelOf(String action) {
        return switch (action) {
            case "player.get", "hand.get" -> Level.READ;
            case "waypoint.set", "waypoint.clear" -> Level.WORLD;
            default -> null;
        };
    }

    /** scheme://host[:port], lower case; null for anything that is not http or https. */
    static String originOf(String url) {
        try {
            URI u = URI.create(url);
            String scheme = u.getScheme();
            if (scheme == null || u.getHost() == null) return null;
            scheme = scheme.toLowerCase(Locale.ROOT);
            if (!scheme.equals("https") && !scheme.equals("http")) return null;
            int port = u.getPort();
            return scheme + "://" + u.getHost().toLowerCase(Locale.ROOT) + (port == -1 ? "" : ":" + port);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static String sscOrigin() {
        return originOf(Config.get().apiUrl);
    }

    @Override
    public void onQueryCanceled(CefBrowser browser, CefFrame frame, long queryId) {
        AppEvents.cancel(queryId);
    }

    @Override
    public boolean onQuery(CefBrowser browser, CefFrame frame, long queryId, String request, boolean persistent, CefQueryCallback callback) {
        String origin = originOf(frame.getURL());
        String action;
        JsonObject args;
        try {
            JsonObject q = JsonParser.parseString(request).getAsJsonObject();
            action = q.get("action").getAsString();
            args = q.has("args") && q.get("args").isJsonObject() ? q.getAsJsonObject("args") : new JsonObject();
        } catch (RuntimeException e) {
            callback.failure(400, "Send {\"action\": ..., \"args\": {...}}");
            return true;
        }
        if (origin == null) {
            callback.failure(403, "Only websites can use the game bridge");
            return true;
        }
        dispatch(origin, queryId, persistent, action, args, callback);
        return true;
    }

    // ---------- calls held until the player sets the app up ----------

    /** A third-party app's call waiting for its setup wizard; retried after grants.refresh. */
    private record Held(String origin, long at, Runnable retry, CefQueryCallback cb) {}

    private static final List<Held> held = new ArrayList<>();
    static final long HOLD_MS = 5 * 60_000;

    /**
     * Holds a call from an app the player has not set up, and asks SSC's page
     * (the app.setup event) to open the app's setup wizard, bringing the
     * desktop back if an app had stepped it aside.
     */
    private static void hold(String origin, Grants.App app, Runnable retry, CefQueryCallback cb) {
        boolean first = held.stream().noneMatch(h -> h.origin().equals(origin));
        held.add(new Held(origin, System.currentTimeMillis(), retry, cb));
        if (!first) return;
        JsonObject o = new JsonObject();
        o.addProperty("id", app.id());
        o.addProperty("origin", origin);
        AppEvents.fire("app.setup", o);
        if (Desktop.alive() && !Desktop.inUse()) Desktop.show();
    }

    /** After the grants changed: runs held calls of apps now set up; {@code declined} fails that app's. */
    private static void release(String declined) {
        for (Held h : new ArrayList<>(held)) {
            Grants.App app = Grants.of(h.origin());
            if (app != null && app.setup()) {
                held.remove(h);
                h.retry().run();
            } else if (app == null || app.id().equals(declined)) {
                held.remove(h);
                h.cb().failure(403, "The player has not set this app up yet.");
            }
        }
    }

    // ---------- calls waiting for the player's yes in the game ----------

    /** Calls from apps that may do more than the player agreed to in the game; retried after the answer. */
    private static final List<Held> unagreed = new ArrayList<>();
    /** Origins the player said no to since the desktop opened: not asked about again until they set the app up again. */
    private static final Set<String> refused = new HashSet<>();

    private static void waitForConsent(String origin, Runnable retry, CefQueryCallback cb) {
        if (refused.contains(origin)) {
            cb.failure(403, "The player said no to this app.");
            return;
        }
        unagreed.add(new Held(origin, System.currentTimeMillis(), retry, cb));
        askConsent();
    }

    /** Asks about the first waiting app, once no other question is open. */
    private static void askConsent() {
        if (unagreed.isEmpty() || Desktop.pendingAsk() != null) return;
        String origin = unagreed.getFirst().origin();
        Grants.App app = Grants.of(origin);
        if (app == null || !app.setup() || Consent.covers(origin, app)) {
            settle(origin);
            return;
        }
        String name = app.name().length() > 40 ? app.name().substring(0, 40) : app.name();
        Desktop.ask("Allow " + name + " in your game?", "From " + host(origin) + ". You can change this in SSC, under Account.",
                Consent.lines(app), List.of("Allow", "Deny"), i -> {
                    if (i == 0) Consent.agree(origin, app);
                    else refused.add(origin);
                    settle(origin);
                });
    }

    /** Runs an app's waiting calls again: they go ahead, or fail when the player said no. */
    private static void settle(String origin) {
        for (Held h : new ArrayList<>(unagreed))
            if (h.origin().equals(origin)) {
                unagreed.remove(h);
                h.retry().run();
            }
    }

    /** A new page: an app the player said no to may ask again. */
    static void newPage() {
        refused.clear();
    }

    /** END_CLIENT_TICK: a held call fails after five minutes; a waiting question comes up when it can. */
    static void tick() {
        askConsent();
        expire(held, "The player has not set this app up yet.");
        // An open question has its own answer.
        if (Desktop.pendingAsk() == null) expire(unagreed, "The player has not answered yet.");
    }

    private static void expire(List<Held> calls, String why) {
        if (calls.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (Held h : new ArrayList<>(calls))
            if (now - h.at() > HOLD_MS) {
                calls.remove(h);
                h.cb().failure(408, why);
            }
    }

    /** Forgets held calls: on leaving a server. */
    static void reset() {
        for (Held h : held) h.cb().failure(409, "Not in a world");
        held.clear();
        for (Held h : unagreed) h.cb().failure(409, "Not in a world");
        unagreed.clear();
        refused.clear();
    }

    private static void dispatch(String origin, long queryId, boolean persistent, String action, JsonObject args, CefQueryCallback callback) {
        boolean ssc = origin.equals(sscOrigin());
        Grants.App listed = ssc ? null : Grants.of(origin);
        if (listed != null && !listed.setup()) {
            hold(origin, listed, () -> dispatch(origin, queryId, persistent, action, args, callback), callback);
            return;
        }
        if (listed != null && !Consent.covers(origin, listed)) {
            waitForConsent(origin, () -> dispatch(origin, queryId, persistent, action, args, callback), callback);
            return;
        }

        if (action.equals("events.subscribe")) {
            if (!persistent) callback.failure(400, "Subscribe with a persistent query");
            else AppEvents.subscribe(queryId, origin, ssc, args, callback);
            return;
        }
        String permission = permissionOf(action);
        if (permission == null) {
            callback.failure(404, "Unknown action " + action);
            return;
        }

        if (ssc) {
            if (SSC_PAGE.contains(action)) sscAction(action, args, callback);
            else callback.failure(403, "SSC's own page can't do that");
            return;
        }
        if (permission.equals(SSC_ONLY)) {
            callback.failure(403, "Only SSC can do this");
            return;
        }

        Grants.App app = Grants.of(origin);
        if (app != null) {
            if (!app.has(permission)) {
                callback.failure(403, "The player has not allowed this app to do that. They can change it from the app's window.");
                return;
            }
            if (action.equals("command.run")) AppCommands.run(origin, app, args, callback);
            else if (action.equals("commands.plan")) AppCommands.plan(origin, app, args, callback);
            else if (levelOf(action) != null) answer(action, args, callback);
            else AppActions.run(app.name(), action, args, callback);
            return;
        }

        // A site that is not a third-party app: the old read and waypoint actions, once allowed.
        Level level = levelOf(action);
        if (level == null) {
            callback.failure(403, "Only apps SSC staff added can do that.");
            return;
        }
        if (granted(origin, level)) {
            answer(action, args, callback);
            return;
        }
        String what = level == Level.READ ? "see your name, position and the item in your hand" : "set and clear your waypoint";
        Desktop.ask(host(origin) + " wants to " + what, "Allow this site from now on? You can take it back in config/ssc.json.", yes -> {
            if (!yes) {
                callback.failure(403, "The player said no");
                return;
            }
            grant(origin, level);
            answer(action, args, callback);
        });
        return;
    }

    /** SSC's own site: the actions in {@link #SSC_PAGE}. */
    private static void sscAction(String action, JsonObject args, CefQueryCallback callback) {
        if (action.startsWith("settings.")) {
            settings(action, args, callback);
            return;
        }
        if (action.startsWith("register.")) {
            register(action, args, callback);
            return;
        }
        if (action.startsWith("browser.")) {
            website(action, args, callback);
            return;
        }
        switch (action) {
            case "bank.deposit" -> deposit(args, callback);
            case "bank.pay" -> pay(args, callback);
            // After an app's setup wizard: "declined" names an app the player said Not now to.
            case "grants.refresh" -> Grants.refresh(ok -> {
                refused.clear();
                release(ok ? str(args, "declined") : "");
                if (ok) callback.success("{}");
                else callback.failure(503, "Can't reach SSC. Try again in a minute.");
            });
            case "waypoint.set" -> answer(action, args, callback);
            case "toast.show" -> AppActions.run("SSC", action, args, callback);
            default -> callback.failure(404, "Unknown action " + action);
        }
    }

    /** SSC Browser's address bar and window. SSC's page never gets to see or touch what is on the website. */
    private static void website(String action, JsonObject args, CefQueryCallback callback) {
        WebPage page = WebPage.of(str(args, "app"));
        switch (action) {
            case "browser.open" -> {
                if (!page.open(str(args, "url"))) {
                    callback.failure(400, "Send the address of a website");
                    return;
                }
            }
            case "browser.place" -> page.place(num(args, "x"), num(args, "y"), num(args, "w"), num(args, "h"), num(args, "z"));
            case "browser.go" -> page.go(str(args, "to"));
            case "browser.close" -> page.close();
            default -> {}
        }
        callback.success(page.state().toString());
    }

    private static double num(JsonObject args, String key) {
        try {
            return Double.parseDouble(str(args, key));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String str(JsonObject args, String key) {
        return args.has(key) && args.get(key).isJsonPrimitive() ? args.get(key).getAsString().trim() : "";
    }

    private static final java.util.regex.Pattern IGN = java.util.regex.Pattern.compile("^[A-Za-z0-9_]{3,16}$");

    private static gg.ssc.ui.BankFlows.Done reply(CefQueryCallback callback) {
        return new gg.ssc.ui.BankFlows.Done() {
            @Override
            public void ok(String message) {
                Desktop.reshow();
                JsonObject o = new JsonObject();
                o.addProperty("message", message);
                callback.success(o.toString());
            }

            @Override
            public void fail(String message) {
                Desktop.reshow();
                callback.failure(409, message);
            }
        };
    }

    /** A deposit into one of your accounts on the server you are on, through its vault, as Banking's Deposit does. */
    private static void deposit(JsonObject args, CefQueryCallback callback) {
        String org = str(args, "org"), account = str(args, "account"), amount = str(args, "amount");
        if (!gg.ssc.ui.BankFlows.AMOUNT.matcher(amount).matches() || Double.parseDouble(amount) <= 0) {
            callback.failure(400, "Amounts are numbers with up to two decimals, like 12.50.");
            return;
        }
        gg.ssc.ui.BankFlows.withBoard(board -> {
            JsonObject server = gg.ssc.ui.BankFlows.server(board, org);
            if (board == null) {
                callback.failure(503, "Can't reach SSC. Try again in a minute.");
                return;
            }
            if (server == null || !server.get("here").getAsBoolean()) {
                callback.failure(409, "Deposits go through the vault of the server you are playing on. Join that server first.");
                return;
            }
            JsonObject vault = gg.ssc.ui.BankFlows.vault(server);
            if (vault == null) {
                callback.failure(409, "This server has no vault yet. An admin sets it with /setup.");
                return;
            }
            String name = null;
            for (var a : server.getAsJsonArray("accounts")) {
                JsonObject o = a.getAsJsonObject();
                if (o.get("id").getAsString().equals(account)) name = o.get("name").getAsString();
            }
            if (name == null) {
                callback.failure(404, "That account is not one of yours here.");
                return;
            }
            boolean claim = "claim".equals(vault.get("kind").getAsString());
            String vaultName = vault.get("name").getAsString();
            String accountName = name;
            String command = claim ? "/la deposit " + amount + " " + vaultName : "/pay " + vaultName + " " + amount;
            Desktop.ask("Deposit " + amount + " into " + accountName + "?",
                    "Runs " + command + ", then sends staff a screenshot of the reply.", yes -> {
                        if (!yes) {
                            callback.failure(403, "The player said no");
                            return;
                        }
                        if (!gg.ssc.ui.BankFlows.deposit(org, account, accountName, claim, vaultName, amount,
                                Desktop::hideForProof, reply(callback)))
                            callback.failure(409, "Another banking command is still running. Try again in a moment.");
                    });
        });
    }

    /**
     * Register mode from the desktop (ADR-0020), as the mod's own picker starts it: only
     * for a location you own or manage. Nothing runs and no money moves, so there is no
     * question; starting clears the desktop away so the player can click chests.
     */
    private static void register(String action, JsonObject args, CefQueryCallback callback) {
        switch (action) {
            case "register.status" -> {
                JsonObject o = new JsonObject();
                o.addProperty("on", gg.ssc.capture.RegisterMode.on());
                o.addProperty("location", gg.ssc.capture.RegisterMode.locationId());
                callback.success(o.toString());
            }
            case "register.stop" -> {
                gg.ssc.capture.RegisterMode.stop();
                callback.success("{}");
            }
            default -> {
                String id = str(args, "location");
                if (startRegister(id, callback)) return;
                // A location made a moment ago isn't in the mod's list yet: get the list and look again.
                gg.ssc.world.Chests.refetch(() -> {
                    if (!startRegister(id, callback))
                        callback.failure(404, "You don't own or manage that location on this server.");
                });
            }
        }
    }

    private static boolean startRegister(String id, CefQueryCallback callback) {
        int i = gg.ssc.world.Chests.indexOf(id);
        gg.ssc.world.Chests.Location l = gg.ssc.world.Chests.location(i);
        if (l == null || !l.mine()) return false;
        gg.ssc.capture.RegisterMode.start(i);
        Desktop.stepAside();
        JsonObject o = new JsonObject();
        o.addProperty("name", l.name());
        callback.success(o.toString());
        return true;
    }

    /**
     * The in-world switches the mod's home screen had (Show in world): the waypoint's
     * marker, the yellow and green outlines and Scan me tags on chest shops, and stock
     * alerts for your own chests. They live in config/ssc.json; SSC's site only.
     */
    private static void settings(String action, JsonObject args, CefQueryCallback callback) {
        gg.ssc.Config c = gg.ssc.Config.get();
        if (action.equals("settings.set")) {
            String key = str(args, "key");
            boolean on = args.has("on") && args.get("on").getAsBoolean();
            if (key.equals("resolution")) {
                int value = args.has("value") ? args.get("value").getAsInt() : 0;
                if (java.util.Arrays.stream(Desktop.RESOLUTIONS).noneMatch(r -> r == value)) {
                    callback.failure(400, "Unknown resolution " + value);
                    return;
                }
                c.desktopResolution = value;
                c.save();
                Desktop.resolutionChanged();
            } else switch (key) {
                case "waypoint" -> c.showWaypoint = on;
                case "scannable" -> c.showScannable = on;
                case "stockAlerts" -> c.stockAlerts = on;
                default -> {
                    callback.failure(400, "Unknown setting " + key);
                    return;
                }
            }
            c.save();
        }
        JsonObject o = new JsonObject();
        o.addProperty("waypoint", c.showWaypoint);
        o.addProperty("waypointName", Waypoint.set() ? Waypoint.name() : null);
        o.addProperty("scannable", c.showScannable);
        o.addProperty("stockAlerts", c.stockAlerts);
        o.addProperty("resolution", c.desktopResolution);
        o.addProperty("ownsLocation", gg.ssc.world.Chests.ownsAny());
        callback.success(o.toString());
    }

    /** For staff: pay one player's withdrawal requests, as Banking's Pay does. */
    private static void pay(JsonObject args, CefQueryCallback callback) {
        String org = str(args, "org"), ign = str(args, "ign"), total = str(args, "total");
        String name = str(args, "name").isEmpty() ? ign : str(args, "name");
        if (!IGN.matcher(ign).matches() || !gg.ssc.ui.BankFlows.AMOUNT.matcher(total).matches()) {
            callback.failure(400, "Send a Minecraft name and a total.");
            return;
        }
        gg.ssc.ui.BankFlows.withBoard(board -> {
            JsonObject server = gg.ssc.ui.BankFlows.server(board, org);
            if (board == null) {
                callback.failure(503, "Can't reach SSC. Try again in a minute.");
                return;
            }
            if (server == null || !server.get("canApprove").getAsBoolean()) {
                callback.failure(403, "Only staff who handle banking requests can pay them.");
                return;
            }
            String claim = gg.ssc.ui.BankFlows.vaultClaim(server);
            String runs = claim != null
                    ? "Runs /la withdraw " + total + " " + claim + ", then /pay " + ign + " " + total + "."
                    : "Runs /pay " + ign + " " + total + ", from your own money.";
            Desktop.ask("Pay " + name + " " + total + "?", runs, yes -> {
                if (!yes) {
                    callback.failure(403, "The player said no");
                    return;
                }
                if (!gg.ssc.ui.BankFlows.pay(org, ign, name, total, claim, reply(callback)))
                    callback.failure(409, "Another banking command is still running. Try again in a moment.");
            });
        });
    }

    private static String host(String origin) {
        return origin.replaceFirst("^https?://", "");
    }

    private static boolean granted(String origin, Level level) {
        List<String> levels = Config.get().bridgeGrants.get(origin);
        return levels != null && levels.contains(level.name().toLowerCase(Locale.ROOT));
    }

    private static void grant(String origin, Level level) {
        Config c = Config.get();
        c.bridgeGrants.computeIfAbsent(origin, o -> new ArrayList<>()).add(level.name().toLowerCase(Locale.ROOT));
        c.save();
    }

    private static void answer(String action, JsonObject args, CefQueryCallback callback) {
        Minecraft mc = Minecraft.getInstance();
        Player p = mc.player;
        switch (action) {
            case "player.get" -> {
                if (p == null) {
                    callback.failure(409, "Not in a world");
                    return;
                }
                JsonObject o = new JsonObject();
                o.addProperty("name", p.getName().getString());
                o.addProperty("uuid", p.getUUID().toString());
                o.addProperty("x", p.getBlockX());
                o.addProperty("y", p.getBlockY());
                o.addProperty("z", p.getBlockZ());
                o.addProperty("dimension", Chests.dimOf(p.level()));
                callback.success(o.toString());
            }
            case "hand.get" -> {
                if (p == null) {
                    callback.failure(409, "Not in a world");
                    return;
                }
                ItemStack s = p.getMainHandItem();
                JsonObject o = new JsonObject();
                o.addProperty("item", s.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
                o.addProperty("count", s.getCount());
                callback.success(o.toString());
            }
            case "waypoint.set" -> {
                if (p == null) {
                    callback.failure(409, "Not in a world");
                    return;
                }
                try {
                    BlockPos pos = new BlockPos(args.get("x").getAsInt(), args.get("y").getAsInt(), args.get("z").getAsInt());
                    String label = args.has("label") ? args.get("label").getAsString() : "Waypoint";
                    Waypoint.show(pos, Chests.dimOf(p.level()), label.length() > 40 ? label.substring(0, 40) : label);
                    callback.success("{}");
                } catch (RuntimeException e) {
                    callback.failure(400, "Send x, y and z");
                }
            }
            case "waypoint.clear" -> {
                Waypoint.clear();
                callback.success("{}");
            }
            default -> callback.failure(404, "Unknown action " + action);
        }
    }
}
