package gg.ssc.desktop;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import org.cef.callback.CefQueryCallback;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Live events for pages in the desktop (docs/design/third-party-apps.md): a
 * page subscribes with a persistent cefQuery {"action": "events.subscribe",
 * "args": {"events": [...]}} and gets one success per event, as
 * {"event": name, "data": {...}}, until it leaves or cancels. Each event
 * reaches a page only while its app holds the permission for it. Game thread.
 */
public final class AppEvents {
    private AppEvents() {}

    /** Every event a page can listen for, and the permission it needs. Chat is not one of them (ADR-0072). */
    static final Map<String, String> EVENTS = Map.of(
            "position", "you.read",
            "inventory.changed", "you.read",
            "menu.opened", "menus.act",
            "menu.changed", "menus.act",
            "menu.closed", "menus.act",
            "desktop.returned", "world.act",
            // A third-party app needs setting up: SSC's page opens its wizard.
            "app.setup", Bridge.SSC_ONLY);

    /** All SSC's own page may listen for. */
    static final Set<String> SSC_PAGE = Set.of("app.setup");

    /** Which permission an event needs; null for an unknown event. */
    static String permissionOf(String event) {
        return EVENTS.get(event);
    }

    private record Sub(long queryId, String origin, boolean ssc, Set<String> events, CefQueryCallback cb) {}

    private static final List<Sub> subs = new ArrayList<>();

    /** Starts a subscription; answers 400 or 403 at once when it cannot. */
    static void subscribe(long queryId, String origin, boolean ssc, JsonObject args, CefQueryCallback cb) {
        Set<String> events = new HashSet<>();
        if (args.has("events") && args.get("events").isJsonArray())
            for (JsonElement e : args.getAsJsonArray("events")) events.add(e.getAsString());
        if (events.isEmpty() || events.stream().anyMatch(e -> permissionOf(e) == null)) {
            cb.failure(400, "Send the events to listen for, such as [\"position\", \"menu.opened\"]");
            return;
        }
        if (ssc) {
            if (!SSC_PAGE.containsAll(events)) {
                cb.failure(403, "SSC's own page can't listen for that");
                return;
            }
        } else {
            Grants.App app = Grants.of(origin);
            for (String e : events)
                if (app == null || !app.has(permissionOf(e))) {
                    cb.failure(403, "This app may not listen for " + e + ". The player can switch it on from the app's window.");
                    return;
                }
        }
        subs.add(new Sub(queryId, origin, ssc, Set.copyOf(events), cb));
    }

    static void cancel(long queryId) {
        subs.removeIf(s -> s.queryId() == queryId);
    }

    /** Sends an event to every page that listens for it and may see it. */
    static void fire(String event, JsonObject data) {
        if (subs.isEmpty()) return;
        String perm = permissionOf(event);
        JsonObject msg = new JsonObject();
        msg.addProperty("event", event);
        msg.add("data", data);
        String text = msg.toString();
        for (Sub s : new ArrayList<>(subs)) {
            if (!s.events().contains(event)) continue;
            if (!s.ssc()) {
                if (Bridge.SSC_ONLY.equals(perm)) continue;
                Grants.App app = Grants.of(s.origin());
                // Switched off since it subscribed: it hears nothing more.
                if (app == null || !app.has(perm) || !Consent.covers(s.origin(), app)) continue;
            }
            s.cb().success(text);
        }
    }

    // What the last tick saw, to send only changes.
    private static long lastPosition, lastPositionAt, lastInventoryAt, lastMenuAt;
    private static int lastInventory, lastMenu;
    private static boolean menuOpen;

    /** END_CLIENT_TICK: position, inventory and menu changes, at most four of each a second. */
    public static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (subs.isEmpty() || p == null) {
            menuOpen = false;
            return;
        }
        long now = System.currentTimeMillis();
        long pos = p.blockPosition().asLong();
        if (pos != lastPosition && now - lastPositionAt >= 250) {
            lastPosition = pos;
            lastPositionAt = now;
            JsonObject o = new JsonObject();
            o.addProperty("x", p.getBlockX());
            o.addProperty("y", p.getBlockY());
            o.addProperty("z", p.getBlockZ());
            o.addProperty("dimension", gg.ssc.world.Chests.dimOf(p.level()));
            fire("position", o);
        }
        int inv = hash(p.getInventory().getNonEquipmentItems());
        if (inv != lastInventory && now - lastInventoryAt >= 250) {
            lastInventory = inv;
            lastInventoryAt = now;
            fire("inventory.changed", AppActions.inventory(p));
        }
        boolean open = mc.gui.screen() instanceof AbstractContainerScreen<?>;
        if (open && !menuOpen) {
            menuOpen = true;
            lastMenu = hash(p.containerMenu.getItems());
            lastMenuAt = now;
            fire("menu.opened", AppActions.menu(mc, p));
        } else if (open) {
            int m = hash(p.containerMenu.getItems());
            if (m != lastMenu && now - lastMenuAt >= 250) {
                lastMenu = m;
                lastMenuAt = now;
                fire("menu.changed", AppActions.menu(mc, p));
            }
        } else if (menuOpen) {
            menuOpen = false;
            fire("menu.closed", new JsonObject());
        }
    }

    private static int hash(List<ItemStack> items) {
        int h = 1;
        for (ItemStack s : items) h = 31 * h + (s.isEmpty() ? 0 : s.getItem().hashCode() * 64 + s.getCount());
        return h;
    }
}
