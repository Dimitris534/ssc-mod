package gg.ssc.dev;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;

/**
 * Hooks for the dev tools. This source set is only on the runClient classpath, so the
 * release jar has none of it; SscClient calls init() by name and skips it when absent.
 */
public final class Dev {
    private Dev() {}

    // A chat command runs while chat is open; open the screen once chat has closed.
    private static void open(String url) {
        net.minecraft.client.Minecraft.getInstance().execute(() -> gg.ssc.desktop.Chromium.openUrl(url));
    }

    /** Dev runs with SSC_PREVIEW set screenshot every screen and quit (Preview). */
    private static final boolean PREVIEW = System.getenv("SSC_PREVIEW") != null;
    /** With SSC_WALL_PREVIEW set, a block screen is put through its paces in a world (WallPreview). */
    private static final boolean WALL_PREVIEW = System.getenv("SSC_WALL_PREVIEW") != null;

    public static void init() {
        // /sscdesktop [url]: the in-game desktop's Chromium on any page, no sign-in (ADR-0043).
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                literal("sscdesktop")
                        .executes(ctx -> {
                            open(gg.ssc.Config.get().apiUrl);
                            return 1;
                        })
                        .then(argument("url", StringArgumentType.greedyString()).executes(ctx -> {
                            open(StringArgumentType.getString(ctx, "url"));
                            return 1;
                        }))));
        // Research tool, off unless config says "recorder": true.
        ClientReceiveMessageEvents.GAME.register(Recorder::message);
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> Recorder.screen(screen));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> Recorder.joined());
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            Recorder.tick(mc);
            if (PREVIEW) Preview.tick(mc);
            if (WALL_PREVIEW) gg.ssc.desktop.WallPreview.tick();
        });
    }
}
