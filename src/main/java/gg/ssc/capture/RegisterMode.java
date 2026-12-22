package gg.ssc.capture;

import gg.ssc.io.Worker;
import gg.ssc.world.Chests;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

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
    private static int added;
    private static ScheduledFuture<?> repeat;

    public static boolean on() { return loc >= 0; }

    /** The location's index in the chest list, or -1. Read every frame by the outlines. */
    public static int locationIndex() { return loc; }

    public static String locationId() {
        Chests.Location l = Chests.location(loc);
        return l == null ? null : l.id();
    }

    public static void start(int locationIndex) {
        stop();
        loc = locationIndex;
        added = 0;
        show();
    }

    public static void stop() {
        // Leaving register mode ends the session: its chests upload in one call now.
        if (loc >= 0) ShopScan.endNow();
        loc = -1;
        if (repeat != null) repeat.cancel(false);
        repeat = null;
    }

    static void addedOne() {
        added++;
        show();
    }

    private static void show() {
        Chests.Location l = Chests.location(loc);
        if (l == null) {
            stop();
            return;
        }
        String line = added == 0
                ? "Registering to " + l.name() + ". Click a shop's chest or barrel to add it"
                : "Registering to " + l.name() + ", " + added + " added. Ctrl+click one to remove it";
        Minecraft.getInstance().gui.hud.setOverlayMessage(Component.literal(line), false);
        if (repeat != null) repeat.cancel(false);
        repeat = Worker.later(REPEAT_MS, () -> Worker.toGame(() -> {
            if (on()) show();
        }));
    }
}
