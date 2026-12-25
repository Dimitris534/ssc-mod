package gg.ssc.dev;

import gg.ssc.desktop.ChromiumFiles;
import gg.ssc.ui.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.Screenshot;

import java.util.List;
import java.util.function.Supplier;

/**
 * Dev builds only, with SSC_PREVIEW set: opens each SSC screen over the title screen,
 * saves a screenshot of it to run/screenshots, then quits. A way to see the screens
 * without a server or a world. Players never reach this.
 */
public final class Preview {
    private Preview() {}

    private record Shot(String name, Supplier<Screen> screen) {}

    private static final List<Shot> SHOTS = List.of(
            new Shot("welcome", Screens.Welcome::new),
            new Shot("link", Screens.LinkAccount::new),
            new Shot("desktop-download", () -> Screens.DesktopStatus.sample(ChromiumFiles.State.DOWNLOADING)),
            new Shot("desktop-failed", () -> Screens.DesktopStatus.sample(ChromiumFiles.State.FAILED)),
            new Shot("desktop-unsupported", () -> Screens.DesktopStatus.sample(ChromiumFiles.State.UNSUPPORTED)),
            new Shot("desktop-problem", () -> new Screens.DesktopStatus("Can't reach SSC. Check your internet connection and try again.")));

    private static int step = -1;
    private static int wait;

    public static void tick(Minecraft mc) {
        if (step == -1) {
            if (!(mc.gui.screen() instanceof TitleScreen)) return;
            step = 0;
            // SSC_PREVIEW_LOOK=amber,forest shows the screens in that Personalization.
            String look = System.getenv("SSC_PREVIEW_LOOK");
            if (look != null && look.contains(",")) {
                String[] p = look.split(",", 2);
                gg.ssc.ui.Look.apply(p[0], p[1], null);
            }
            // Past the resource reload overlay.
            wait = 160;
        }
        if (wait-- > 0) return;
        int shot = step / 2;
        if (shot >= SHOTS.size()) {
            // Last, a deposit proof as the mod sends it, to check its colours and size.
            if (step == SHOTS.size() * 2) {
                step++;
                wait = 40;
                gg.ssc.capture.Proof.take(b64 -> {
                    try {
                        java.nio.file.Files.write(mc.gameDirectory.toPath().resolve("screenshots/ssc-proof.jpg"),
                                java.util.Base64.getDecoder().decode(b64));
                    } catch (Exception e) {
                        gg.ssc.SscClient.LOG.warn("[SSC] preview proof failed", e);
                    }
                });
                return;
            }
            mc.stop();
            return;
        }
        if (step % 2 == 0) mc.gui.setScreen(SHOTS.get(shot).screen().get());
        else Screenshot.grab(mc.gameDirectory, "ssc-" + SHOTS.get(shot).name() + ".png", mc.gameRenderer.mainRenderTarget(), 1, t -> {});
        step++;
        wait = 10;
    }
}
