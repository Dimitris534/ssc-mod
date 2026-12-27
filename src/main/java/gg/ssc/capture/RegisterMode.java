package gg.ssc.capture;

import gg.ssc.io.Worker;
import gg.ssc.world.Chests;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;

/**
 * Register mode (ADR-0020): while it's on, a click on an unregistered shop's container adds its
 * chest to the picked location, and Ctrl+click removes a registered one. The action
 * bar line says what to do; it fades on its own, so an ssc-io timer sends it again
 * every 2 s, and only while the mode is on. Game thread only.
 */
public final class RegisterMode {
    private RegisterMode() {}

    private static final long REPEAT_MS = 2_000;

    private static int loc = -1;
    private static String id;
    /** Chests registered and opened, and the signs of those still to open. */
    private static int done;
    private static final Set<Long> toOpen = new HashSet<>();
    private static ScheduledFuture<?> repeat;

    public static boolean on() { return loc >= 0; }

    /** The location's index in the chest list, or -1. Read every frame by the outlines. */
    public static int locationIndex() { return loc; }

    public static String locationId() { return id; }

    /** A new chest list came: the picked location may have moved in it, or be gone. */
    public static void listChanged() {
        if (!on()) return;
        int at = Chests.indexOf(id);
        if (at < 0) stop();
        else loc = at;
    }

    public static void start(int locationIndex) {
        stop();
        Chests.Location l = Chests.location(locationIndex);
        if (l == null) return;
        loc = locationIndex;
        id = l.id();
        done = 0;
        toOpen.clear();
        show();
    }

    public static void stop() {
        // Leaving register mode ends the session: its chests upload in one call now.
        if (loc >= 0) ShopScan.endNow();
        loc = -1;
        id = null;
        if (repeat != null) repeat.cancel(false);
        repeat = null;
    }

    static void registered(long sign) {
        toOpen.add(sign);
        show();
    }

    static void removed(long sign) {
        if (toOpen.remove(sign)) show();
    }

    /** A chest of the picked location was opened and closed: its filler is counted. */
    static void opened(Chests.Chest c, boolean first) {
        toOpen.remove(c.sign);
        if (!first) return;
        done++;
        c.flash(Component.literal("Done").setStyle(gg.ssc.ui.Sk.SMALL_BOLD), 3_000);
        show();
    }

    private static void show() {
        Chests.Location l = Chests.location(loc);
        if (l == null) {
            stop();
            return;
        }
        String line = "Registering to " + l.name() + (done == 0 && toOpen.isEmpty()
                ? ". Left-click a shop's chest, then press Enter"
                : ", " + done + " done" + (toOpen.isEmpty() ? "" : ", " + toOpen.size() + " to open"))
                + ". Press " + gg.ssc.SscClient.keyName() + " when finished";
        Minecraft.getInstance().gui.hud.setOverlayMessage(Component.literal(line), false);
        if (repeat != null) repeat.cancel(false);
        repeat = Worker.later(REPEAT_MS, () -> Worker.toGame(() -> {
            if (on()) show();
        }));
    }
}
