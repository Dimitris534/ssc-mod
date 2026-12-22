package gg.ssc.ui;

import gg.ssc.Config;
import gg.ssc.SscClient;
import gg.ssc.capture.RegisterMode;
import gg.ssc.link.Link;
import gg.ssc.world.Chests;
import gg.ssc.world.Waypoint;
import net.minecraft.client.Minecraft;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.TreeMap;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import java.util.ArrayList;
import java.util.List;

/**
 * The SSC screens that need only what the mod already holds (phase 5a): Welcome,
 * Link account, SSC home, Logistics for this server and the register picker. Their
 * words and parts follow mod/ui-preview/mod-screens.js.
 */
public final class Screens {
    private Screens() {}

    /** The SSC key and /ssc: the link code until linked, then the SSC desktop, or SSC home while it is not ready. */
    public static void openSsc() {
        if (Link.linked() && gg.ssc.desktop.Chromium.ready()) {
            gg.ssc.desktop.Chromium.openDesktop();
            return;
        }
        openNative();
    }

    /** The mod's own screens: the link code until linked, then SSC home. */
    public static void openNative() {
        Look.refresh();
        // ADR-0043: these screens are the fallback while the desktop gets ready.
        if (gg.ssc.desktop.Chromium.enabled() && gg.ssc.desktop.Chromium.state() == gg.ssc.desktop.Chromium.State.DOWNLOADING)
            Toasts.show("desktop", Toasts.Kind.INFO, "Getting the SSC desktop ready",
                    Math.round(gg.ssc.desktop.Chromium.progress() * 100) + "% downloaded. SSC opens here until then.");
        Minecraft.getInstance().gui.setScreen(Link.linked() ? new Home() : new LinkAccount());
    }

    /** A bottom bar tile or a home tile. */
    static void openApp(String app, Screen from) {
        Minecraft mc = Minecraft.getInstance();
        Screen home = from instanceof Home ? from : new Home();
        switch (app) {
            case "Logistics" -> mc.gui.setScreen(new Logistics(home));
            case "Banking" -> mc.gui.setScreen(new Banking.Board(home));
            case "Market board" -> mc.gui.setScreen(new Market(home));
            default -> Toasts.show("app", app + " is coming", "It opens on the website for now");
        }
    }

    /** For the dev preview: Banking, a server, Withdraw and the requests list below a given screen. */
    public static Screen bankingFrom(Screen parent) { return new Banking.Board(parent); }

    public static Screen bankServerFrom(Screen parent, String orgId) { return new Banking.Server(new Banking.Board(parent), orgId); }

    public static Screen withdrawFrom(Screen parent, String orgId, String accountId, String name) {
        return new Banking.Withdraw(new Banking.Server(new Banking.Board(parent), orgId), orgId, accountId, name);
    }

    public static Screen depositFrom(Screen parent, String orgId, String accountId, String name, boolean claim, String vault) {
        return new Banking.Deposit(new Banking.Server(new Banking.Board(parent), orgId), orgId, accountId, name, claim, vault);
    }

    public static Screen payFrom(Screen parent, String orgId, String ign, String total, int count, String claim) {
        Screen requests = bankRequestsFrom(parent, orgId, "Stoneworks");
        return new Banking.Pay(requests, orgId, ign, ign, total, count, claim);
    }

    public static Screen bankRequestsFrom(Screen parent, String orgId, String serverName) {
        return new Banking.Requests(new Banking.Server(new Banking.Board(parent), orgId), orgId, serverName);
    }

    static void copy(String text) {
        Minecraft.getInstance().keyboardHandler.setClipboard(text);
        Toasts.show("copy", "Copied", text);
    }

    /** For the dev preview: Logistics and the picker below a given screen. */
    public static Screen logisticsFrom(Screen parent) { return new Logistics(parent); }

    public static Screen pickerFrom(Screen parent) { return new Picker(new Logistics(parent)); }

    public static Screen locationFrom(Screen parent, String id, String name) { return new Location(new Logistics(parent), id, name); }

    public static Screen marketFrom(Screen parent, String tab, String open) {
        Market m = new Market(parent);
        m.tab = tab;
        m.open = open;
        return m;
    }

    public static boolean ownsAny() {
        for (Chests.Location l : Chests.locations()) if (l.mine()) return true;
        return false;
    }

    // ---------- Welcome ----------

    /** On joining a server with the mod, until Never show this again. OK, the X and Esc close it until the next join. */
    public static final class Welcome extends SscScreen {
        public Welcome() { super("Welcome", null, false); }

        @Override
        protected void body(Ui ui) {
            String key = SscClient.keyName();
            ui.title("Open SSC any time");
            ui.keycap(key);
            ui.sub("Press " + key + " or type /ssc. You can change the key in Controls, under SSC.");
            ui.footer(new Ui.Btn("Never show this again", () -> {
                Config.get().welcomeHidden = true;
                Config.get().save();
                onClose();
            }), new Ui.Btn("OK", this::onClose));
        }
    }

    // ---------- Link account ----------

    /** The device code to enter on the website. It closes by itself once the code is entered. */
    public static final class LinkAccount extends SscScreen {
        public LinkAccount() { super("Link account", null, false); }

        @Override
        protected void init() {
            if (Link.state() != Link.State.WAITING) Link.start();
        }

        @Override
        public void tick() {
            if (Link.state() == Link.State.LINKED) onClose();
        }

        @Override
        public void removed() {
            super.removed();
            if (Link.state() == Link.State.WAITING) Link.cancel();
        }

        @Override
        protected void body(Ui ui) {
            ui.title("Link your Minecraft account");
            String code = Link.userCode();
            switch (Link.state()) {
                case WAITING -> {
                    ui.big(code == null ? "...." : code, false);
                    ui.sub("Enter it on the SSC website: Account, Link account");
                    long left = Math.max(0, Link.expiresAt() - System.currentTimeMillis()) / 1000;
                    ui.sub("Waiting for the code. Expires in " + left / 60 + ":" + String.format("%02d", left % 60));
                    ui.footer(new Ui.Btn("Copy code", () -> { if (code != null) copy(code); }));
                }
                case FAILED -> {
                    ui.big(code == null ? "----" : code, true);
                    ui.sub(Link.problem() == null ? "This code expired" : Link.problem());
                    ui.footer(new Ui.Btn("New code", Link::start));
                }
                default -> {
                    ui.big("....", true);
                    ui.sub("Getting a code from SSC");
                }
            }
        }
    }

    // ---------- SSC home ----------

    /** The apps as tiles, and Show in world with its switches. */
    public static final class Home extends SscScreen {
        public Home() { super("SSC", null, true); }

        @Override
        protected void body(Ui ui) {
            Config cfg = Config.get();
            List<Ui.Tile> tiles = List.of(
                    new Ui.Tile("Logistics", "box", () -> openApp("Logistics", this)),
                    new Ui.Tile("Banking", "bank", () -> openApp("Banking", this)),
                    new Ui.Tile("Market board", "cart", () -> openApp("Market board", this)));
            List<Ui.Switch> switches = new ArrayList<>();
            boolean wp = Waypoint.set();
            switches.add(new Ui.Switch("Waypoint", wp ? Waypoint.name() : "None set", wp && cfg.showWaypoint, !wp,
                    () -> flip(() -> cfg.showWaypoint = !cfg.showWaypoint)));
            switches.add(new Ui.Switch("Scannable chests", "Outlines and Scan me tags", cfg.showScannable, false,
                    () -> flip(() -> cfg.showScannable = !cfg.showScannable)));
            if (ownsAny())
                switches.add(new Ui.Switch("Stock alerts", "Your chests", cfg.stockAlerts, false,
                        () -> flip(() -> cfg.stockAlerts = !cfg.stockAlerts)));
            Ui.Btn stop = RegisterMode.on() ? new Ui.Btn("Stop registering", RegisterMode::stop) : null;
            ui.home(tiles, "Show in world", switches, stop);
        }

        private static void flip(Runnable change) {
            change.run();
            Config.get().save();
        }
    }

    // ---------- data from SSC ----------

    /**
     * What the screens fetch, kept for the session (8 answers at most) and dropped on
     * leaving the server. A screen shows what it has at once and refreshes quietly on
     * each open; the first open shows a skeleton (ADR-0023, rule 7).
     */
    public static final class Remote {
        private Remote() {}

        private static final Map<String, JsonObject> CACHE = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, JsonObject> eldest) { return size() > 8; }
        };
        private static final Set<String> LOADING = new HashSet<>();
        private static final Set<String> FAILED = new HashSet<>();

        static JsonObject get(String path) { return CACHE.get(path); }

        static boolean failed(String path) { return FAILED.contains(path) && !CACHE.containsKey(path); }

        static void load(String path) {
            if (!LOADING.add(path)) return;
            String token = Config.get().token(Minecraft.getInstance().getUser().getProfileId());
            Worker.run(() -> {
                Api.Reply r = null;
                try {
                    r = Api.call("GET", path, null, token, null);
                } catch (IOException ignored) {
                    // Shown as Can't reach SSC.
                }
                Api.Reply reply = r;
                Worker.toGame(() -> {
                    LOADING.remove(path);
                    // An empty answer is no answer: it never replaces what the screen has.
                    if (reply != null && reply.ok() && reply.body().size() > 0) {
                        CACHE.put(path, reply.body());
                        FAILED.remove(path);
                    } else FAILED.add(path);
                });
            });
        }

        /** The dev preview's sample answers. */
        public static void seed(String path, JsonObject body) { CACHE.put(path, body); }

        public static void clear() {
            CACHE.clear();
            FAILED.clear();
        }

        /** The server address the player joined, so SSC knows which locations are here. */
        static String host() {
            ServerData s = Minecraft.getInstance().getCurrentServer();
            return URLEncoder.encode(s == null || s.ip == null ? "none" : s.ip, StandardCharsets.UTF_8);
        }
    }

    /** 110000 cents to "1,100", 1750 to "17.50". */
    static String coins(long cents) {
        long abs = Math.abs(cents);
        String whole = (cents < 0 ? "-" : "") + String.format("%,d", abs / 100);
        return abs % 100 == 0 ? whole : whole + String.format(".%02d", abs % 100);
    }

    // ---------- Logistics ----------

    /** Every location the player can see, this server's first, as the website's location table. */
    public static final class Logistics extends SscScreen {
        private final String path = "/locations?host=" + Remote.host();

        Logistics(Screen parent) { super("Logistics", parent, true); }

        @Override
        protected void init() { Remote.load(path); }

        @Override
        protected void body(Ui ui) {
            if (ownsAny())
                ui.action(RegisterMode.on()
                        ? new Ui.Btn("Stop registering", RegisterMode::stop)
                        : new Ui.Btn("Start registering", () -> minecraft.gui.setScreen(new Picker(this))));
            List<String> head = List.of("Location", "Server", "Spawn command");
            JsonObject data = Remote.get(path);
            if (data == null) {
                if (Remote.failed(path)) ui.empty("Can't reach SSC. Try again in a minute.");
                else {
                    ui.sub("Loading");
                    ui.skeleton(head, 4);
                }
                return;
            }
            JsonArray locs = data.getAsJsonArray("locations");
            ui.sub(locs.size() + (locs.size() == 1 ? " location" : " locations"));
            if (locs.isEmpty()) {
                ui.empty("No locations in your servers yet.");
                return;
            }
            List<List<Ui.Cell>> rows = new ArrayList<>();
            List<Runnable> open = new ArrayList<>();
            for (JsonElement e : locs) {
                JsonObject l = e.getAsJsonObject();
                String name = l.get("name").getAsString();
                String spawn = l.get("spawn").isJsonNull() ? null : l.get("spawn").getAsString();
                rows.add(List.of(
                        Ui.Cell.chip(Sk.t(name, Sk.BOLD), l.get("yours").getAsBoolean() ? Sk.t("Yours", Sk.SMALL_BOLD) : null),
                        Ui.Cell.of(Sk.t(l.get("server").getAsString(), Sk.SMALL)),
                        spawn == null ? Ui.Cell.of(Sk.t("", Sk.SMALL)) : Ui.Cell.copy(Sk.t(spawn, Sk.SMALL), () -> copy(spawn))));
                String id = l.get("id").getAsString();
                open.add(() -> minecraft.gui.setScreen(new Location(this, id, name)));
            }
            maxScroll = ui.table(head, rows, open, 6, scroll);
        }
    }

    // ---------- A location ----------

    /**
     * A location's chest shops, as the website's Chest shops card: Item, Buy and Sell
     * ("64 for 300", the price in money green), Stock and Full for its own people, Where
     * (copies), and Show waypoint for locations on the server the player is on.
     */
    public static final class Location extends SscScreen {
        private final String path;
        private final String name;

        Location(Screen parent, String id, String name) {
            super("Logistics", parent, true);
            this.path = "/locations/" + id + "/chests?host=" + Remote.host();
            this.name = name;
        }

        @Override
        protected void init() { Remote.load(path); }

        @Override
        protected void body(Ui ui) {
            ui.title(name);
            JsonObject data = Remote.get(path);
            if (data == null) {
                if (Remote.failed(path)) ui.empty("Can't reach SSC. Try again in a minute.");
                else {
                    ui.sub("Loading");
                    ui.skeleton(List.of("Item"), 4);
                }
                return;
            }
            JsonArray chests = data.getAsJsonArray("chests");
            boolean stock = data.get("stock").getAsBoolean();
            boolean here = data.get("here").getAsBoolean();
            ui.sub(data.get("server").getAsString() + ", " + chests.size() + (chests.size() == 1 ? " chest" : " chests"));
            if (stock && !chests.isEmpty())
                ui.sub("A ~ means filler isn't counted yet. If you put other items in a shop chest to limit how much it holds, open it once and close it.");
            if (chests.isEmpty()) {
                ui.empty("No chest shops yet.");
                return;
            }
            List<String> head = new ArrayList<>(List.of("Item", "Buy", "Sell"));
            if (stock) head.addAll(List.of("Stock", "Full"));
            head.add("Where");
            if (here) head.add("");
            List<List<Ui.Cell>> rows = new ArrayList<>();
            for (JsonElement e : chests) {
                JsonObject c = e.getAsJsonObject();
                String item = c.get("item").getAsString();
                List<Ui.Cell> row = new ArrayList<>();
                row.add(Ui.Cell.of(Sk.t(item, Sk.BOLD)));
                row.add(Ui.Cell.of(deal(c.get("buy"))));
                row.add(Ui.Cell.of(deal(c.get("sell"))));
                if (stock) {
                    row.add(Ui.Cell.of(Sk.t(String.format("%,d", c.get("stock").getAsInt()), Sk.SMALL)));
                    boolean counted = !c.has("counted") || c.get("counted").getAsBoolean();
                    row.add(Ui.Cell.meter(c.get("full").getAsInt(), !counted));
                }
                int x = c.get("x").getAsInt(), y = c.get("y").getAsInt(), z = c.get("z").getAsInt();
                String where = x + " " + y + " " + z;
                row.add(Ui.Cell.copy(Sk.t(where, Sk.SMALL), () -> copy(where)));
                if (here) {
                    String dim = c.get("dim").getAsString();
                    row.add(Ui.Cell.button("Show waypoint", () -> {
                        Waypoint.show(new BlockPos(x, y, z), dim, item);
                        minecraft.gui.setScreen(null);
                    }));
                }
                rows.add(row);
            }
            maxScroll = ui.table(head, rows, null, 5, scroll);
        }

        /** "64 for 300" as on the sign, the price in money green; empty when the sign has no such side. */
        private static Component deal(JsonElement d) {
            if (d == null || d.isJsonNull()) return Sk.t("", Sk.SMALL);
            JsonObject o = d.getAsJsonObject();
            return Component.literal(o.get("amount").getAsInt() + " for ").setStyle(Sk.SMALL.withColor(Sk.MUTED))
                    .append(Component.literal(coins(o.get("cents").getAsLong())).setStyle(Sk.SMALL.withColor(Sk.MONEY)));
        }
    }

    // ---------- Market board ----------

    /**
     * Market board in game (design doc, Market board in game): three pills pick High
     * demand, Low demand or Scan. An item row unfolds to its shops, the best price first;
     * a Scan row unfolds to the location's due chests. Shops on this server sort first
     * and get Show waypoint; shops elsewhere show their spawn command to copy.
     */
    public static final class Market extends SscScreen {
        private static final List<String> TABS = List.of("High demand", "Low demand", "Scan");
        private final String path = "/market?host=" + Remote.host();
        String tab = "High demand";
        String open;

        Market(Screen parent) { super("Market board", parent, true); }

        @Override
        protected void init() { Remote.load(path); }

        private void pick(String t) {
            tab = t;
            open = null;
            scroll = 0;
        }

        private void toggle(String key) {
            open = key.equals(open) ? null : key;
        }

        @Override
        protected void body(Ui ui) {
            ui.pills(TABS, tab, this::pick);
            boolean scan = tab.equals("Scan");
            boolean high = tab.equals("High demand");
            ui.sub(scan ? "Shops paying for scans. Click their chests or barrels to scan them; the owner approves your pay."
                    : high ? "Shops running low on something they buy, the best price first."
                    : "Shops with plenty of something they sell, the lowest price first.");
            JsonObject data = Remote.get(path);
            if (data == null) {
                if (Remote.failed(path)) ui.empty("Can't reach SSC. Try again in a minute.");
                else ui.skeleton(List.of(scan ? "Location" : "Item"), 4);
                return;
            }
            List<List<Ui.Cell>> rows = new ArrayList<>();
            List<Runnable> clicks = new ArrayList<>();
            Set<Integer> sub = new HashSet<>(), opened = new HashSet<>();
            if (scan) scanRows(data.getAsJsonArray("scans"), rows, clicks, sub, opened);
            else demandRows(data.getAsJsonArray("requests"), high, rows, clicks, sub, opened);
            if (rows.isEmpty()) {
                ui.empty(scan ? "No shop is paying for scans right now."
                        : high ? "No shop is short of anything right now." : "No shop is overstocked right now.");
                return;
            }
            List<String> head = scan ? List.of("Location", "Pays", "Oldest scan", "")
                    : List.of("Item", "Best price", high ? "Wants" : "Has", "");
            maxScroll = ui.table(head, rows, clicks, sub, opened, 6, scroll);
        }

        /** High or Low demand: one row per item, unfolding to its shops. */
        private void demandRows(JsonArray requests, boolean high, List<List<Ui.Cell>> rows,
                                List<Runnable> clicks, Set<Integer> sub, Set<Integer> opened) {
            String kind = high ? "wanted" : "plenty";
            Map<String, List<JsonObject>> byItem = new TreeMap<>();
            for (JsonElement e : requests) {
                JsonObject r = e.getAsJsonObject();
                if (kind.equals(r.get("kind").getAsString()))
                    byItem.computeIfAbsent(r.get("item").getAsString(), k -> new ArrayList<>()).add(r);
            }
            // The best price first (highest a shop pays, or lowest it asks), then this server's shops.
            Comparator<JsonObject> order = Comparator.comparingDouble((JsonObject r) -> high ? -unit(r) : unit(r))
                    .thenComparing(r -> !r.get("here").getAsBoolean());
            for (Map.Entry<String, List<JsonObject>> item : byItem.entrySet()) {
                List<JsonObject> shops = item.getValue();
                shops.sort(order);
                int n = shops.size();
                long total = 0;
                for (JsonObject r : shops) total += r.get("amount").getAsLong();
                String note = n + (n == 1 ? " shop " : " shops ") + (high ? (n == 1 ? "wants it" : "want it") : (n == 1 ? "has plenty" : "have plenty"));
                String key = item.getKey();
                rows.add(List.of(
                        Ui.Cell.of(named(key, note)),
                        Ui.Cell.of(deal(shops.get(0).get("deal"))),
                        Ui.Cell.of(Sk.t(String.format("%,d", total), Sk.BOLD)),
                        Ui.Cell.of(Sk.t("", Sk.SMALL))));
                clicks.add(() -> toggle(key));
                if (!key.equals(open)) continue;
                opened.add(rows.size() - 1);
                for (JsonObject r : shops) {
                    JsonObject loc = r.getAsJsonObject("location");
                    JsonObject chest = r.getAsJsonObject("chest");
                    sub.add(rows.size());
                    rows.add(List.of(
                            Ui.Cell.of(named(loc.get("name").getAsString(), r.get("server").getAsString())),
                            Ui.Cell.of(deal(r.get("deal"))),
                            Ui.Cell.of(Sk.t(String.format("%,d", r.get("amount").getAsLong()), Sk.BOLD)),
                            goThere(r.get("here").getAsBoolean(), loc, chest, key)));
                    clicks.add(null);
                }
            }
        }

        /** Scan: one row per paying location, unfolding to its due chests. */
        private void scanRows(JsonArray scans, List<List<Ui.Cell>> rows, List<Runnable> clicks,
                              Set<Integer> sub, Set<Integer> opened) {
            List<JsonObject> list = new ArrayList<>();
            for (JsonElement e : scans) list.add(e.getAsJsonObject());
            list.sort(Comparator.comparing((JsonObject s) -> !s.get("here").getAsBoolean())
                    .thenComparing(s -> s.getAsJsonObject("location").get("name").getAsString()));
            for (JsonObject s : list) {
                JsonObject loc = s.getAsJsonObject("location");
                JsonArray chests = s.getAsJsonArray("chests");
                String name = loc.get("name").getAsString();
                String oldest = null;
                for (JsonElement c : chests) {
                    String at = c.getAsJsonObject().get("lastScannedAt").getAsString();
                    if (oldest == null || at.compareTo(oldest) < 0) oldest = at;
                }
                int n = chests.size();
                long rewardCents = Math.round(Double.parseDouble(s.get("reward").getAsString()) * 100);
                rows.add(List.of(
                        Ui.Cell.of(named(name, s.get("server").getAsString() + ", " + n + (n == 1 ? " chest due" : " chests due"))),
                        Ui.Cell.of(Component.literal(coins(rewardCents)).setStyle(Sk.BOLD.withColor(Sk.MONEY))
                                .append(Component.literal(" a chest").setStyle(Sk.SMALL.withColor(Sk.MUTED)))),
                        Ui.Cell.of(Sk.t(oldest == null ? "" : ago(oldest), Sk.SMALL)),
                        Ui.Cell.of(Sk.t("", Sk.SMALL))));
                clicks.add(() -> toggle(name));
                if (!name.equals(open)) continue;
                opened.add(rows.size() - 1);
                for (JsonElement e : chests) {
                    JsonObject c = e.getAsJsonObject();
                    String item = c.get("item").getAsString();
                    String pos = c.get("x").getAsInt() + " " + c.get("y").getAsInt() + " " + c.get("z").getAsInt();
                    sub.add(rows.size());
                    rows.add(List.of(
                            Ui.Cell.of(named(item, pos)),
                            Ui.Cell.of(Sk.t("", Sk.SMALL)),
                            Ui.Cell.of(Sk.t(ago(c.get("lastScannedAt").getAsString()), Sk.SMALL)),
                            goThere(s.get("here").getAsBoolean(), loc, c, item)));
                    clicks.add(null);
                }
            }
        }

        /** Show waypoint for a shop on this server, its spawn command for one elsewhere. */
        private Ui.Cell goThere(boolean here, JsonObject loc, JsonObject chest, String item) {
            if (here) {
                int x = chest.get("x").getAsInt(), y = chest.get("y").getAsInt(), z = chest.get("z").getAsInt();
                String dim = chest.get("dim").getAsString();
                return Ui.Cell.button("Show waypoint", () -> {
                    Waypoint.show(new BlockPos(x, y, z), dim, item);
                    minecraft.gui.setScreen(null);
                });
            }
            JsonElement spawn = loc.get("spawn");
            if (spawn == null || spawn.isJsonNull()) return Ui.Cell.of(Sk.t("", Sk.SMALL));
            String cmd = spawn.getAsString();
            return Ui.Cell.copy(Sk.t(cmd, Sk.SMALL), () -> copy(cmd));
        }

        /** A bold name and a muted note after it. */
        private static Component named(String name, String note) {
            return Component.literal(name).setStyle(Sk.BOLD.withColor(Sk.TEXT))
                    .append(Component.literal("  " + note).setStyle(Sk.SMALL.withColor(Sk.MUTED)));
        }

        /** The website's deal, {amount, price: "900.00"}, as "64 for 900" with the price in money green. */
        private static Component deal(JsonElement d) {
            if (d == null || d.isJsonNull()) return Sk.t("", Sk.SMALL);
            JsonObject o = d.getAsJsonObject();
            long cents = Math.round(Double.parseDouble(o.get("price").getAsString()) * 100);
            return Component.literal(o.get("amount").getAsInt() + " for ").setStyle(Sk.SMALL.withColor(Sk.MUTED))
                    .append(Component.literal(coins(cents)).setStyle(Sk.SMALL.withColor(Sk.MONEY)));
        }

        /** Price per single item, to rank shops. */
        private static double unit(JsonObject r) {
            JsonElement d = r.get("deal");
            if (d == null || d.isJsonNull()) return 0;
            JsonObject o = d.getAsJsonObject();
            return Double.parseDouble(o.get("price").getAsString()) / o.get("amount").getAsInt();
        }

        /** "8 days ago", "3 hours ago". */
        private static String ago(String iso) {
            Duration d = Duration.between(Instant.parse(iso), Instant.now());
            long days = d.toDays();
            if (days >= 1) return days + (days == 1 ? " day ago" : " days ago");
            long hours = Math.max(1, d.toHours());
            return hours + (hours == 1 ? " hour ago" : " hours ago");
        }
    }

    // ---------- Register picker ----------

    /** Register mode starts with a pick of your locations; picking one closes the screen and starts it. */
    public static final class Picker extends SscScreen {
        Picker(Screen parent) { super("Register", parent, true); }

        @Override
        protected String taskApp() { return "Logistics"; }

        @Override
        protected void body(Ui ui) {
            ui.title("Pick a location to register chest shops");
            ui.sub("Click a shop's chest or barrel to add it. Ctrl+click removes one.");
            List<Chests.Location> locs = Chests.locations();
            List<String> names = new ArrayList<>(), servers = new ArrayList<>();
            List<Integer> index = new ArrayList<>();
            for (int i = 0; i < locs.size(); i++) {
                if (!locs.get(i).mine()) continue;
                names.add(locs.get(i).name());
                servers.add(locs.get(i).server());
                index.add(i);
            }
            if (names.isEmpty()) {
                ui.empty("You don't own or manage a location on this server.");
                return;
            }
            ui.picks(names, servers, -1, i -> {
                RegisterMode.start(index.get(i));
                minecraft.gui.setScreen(null);
            });
        }
    }
}
