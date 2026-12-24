package gg.ssc.desktop;

import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import gg.ssc.mcef.Mcef;
import gg.ssc.ui.Toasts;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * The in-game SSC desktop's Chromium (ADR-0043, docs/design/ingame-desktop.md):
 * started when the desktop first opens. ChromiumFiles fetches it.
 */
public final class Chromium {
    private Chromium() {}

    /** Opens a page in the desktop screen with no sign-in. Dev builds only (gg.ssc.dev.Dev). */
    public static void openUrl(String url) {
        if (ChromiumFiles.state() != ChromiumFiles.State.READY) {
            String what = ChromiumFiles.state() == ChromiumFiles.State.DOWNLOADING ? "Chromium is downloading, " + Math.round(ChromiumFiles.progress() * 100) + "%" : "Chromium is " + ChromiumFiles.state().name().toLowerCase();
            Toasts.show("desktop", Toasts.Kind.INFO, "SSC desktop not ready", what);
            return;
        }
        if (!Mcef.init(ChromiumFiles.dir(), ChromiumFiles.dir().resolve("cache"))) {
            Toasts.show("desktop", Toasts.Kind.ERR, "Can't start the SSC desktop", "See the log");
            return;
        }
        Desktop.open(url);
    }

    /** Asks SSC for a one-time sign-in code, then opens the desktop with it. An open desktop just shows again. */
    public static void openDesktop() {
        Minecraft mc = Minecraft.getInstance();
        // What third-party apps may do for this player, fresh each time the desktop opens.
        Grants.refresh(null);
        if (Desktop.alive()) {
            mc.gui.setScreen(new DesktopScreen());
            return;
        }
        String token = Config.get().token(mc.getUser().getProfileId());
        Worker.run(() -> {
            Api.Reply r = null;
            try {
                r = Api.call("POST", "/desktop/code", null, token, null);
            } catch (IOException ignored) {
                // Shown below.
            }
            Api.Reply reply = r;
            Worker.toGame(() -> {
                if (reply != null && reply.status() == 401) {
                    // The link was removed on the website: forget it and show the link code, as uploads do.
                    Config.get().setToken(mc.getUser().getProfileId(), null);
                    Toasts.show("link", Toasts.Kind.WARN, "Link removed", "Link again to open the SSC desktop");
                    gg.ssc.ui.Screens.openNative();
                    return;
                }
                if (reply == null || !reply.ok() || !reply.body().has("code")) {
                    Toasts.show("desktop", Toasts.Kind.ERR, "Can't open the SSC desktop", "Try again in a moment");
                    gg.ssc.ui.Screens.openNative();
                    return;
                }
                String code = URLEncoder.encode(reply.body().get("code").getAsString(), StandardCharsets.UTF_8);
                String url = Config.get().apiUrl.replaceAll("/+$", "") + "/api/desktop/enter?code=" + code;
                if (!Mcef.init(ChromiumFiles.dir(), ChromiumFiles.dir().resolve("cache"))) {
                    Toasts.show("desktop", Toasts.Kind.ERR, "Can't start the SSC desktop", "SSC opened its own screens instead");
                    gg.ssc.ui.Screens.openNative();
                    return;
                }
                Desktop.open(url);
            });
        });
    }
}
