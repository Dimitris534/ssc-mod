package gg.ssc.dev;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;

/**
 * Hooks for the dev tools. This source set is only on the runClient classpath, so the
 * release jar has none of it; SscClient calls init() by name and skips it when absent.
 */
public final class Dev {
    private Dev() {}

    /** Dev runs with SSC_PREVIEW set screenshot every screen and quit (Preview). */
    private static final boolean PREVIEW = System.getenv("SSC_PREVIEW") != null;

    public static void init() {
        // Research tool, off unless config says "recorder": true.
        ClientReceiveMessageEvents.GAME.register(Recorder::message);
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> Recorder.screen(screen));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> Recorder.joined());
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            Recorder.tick(mc);
            if (PREVIEW) Preview.tick(mc);
        });
    }
}
