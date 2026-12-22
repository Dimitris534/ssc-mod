package gg.ssc.desktop;

import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import gg.ssc.mcef.Mcef;
import gg.ssc.mcef.McefDownloader;
import gg.ssc.mcef.McefPlatform;
import gg.ssc.ui.Toasts;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

/**
 * The in-game SSC desktop's Chromium (ADR-0043, docs/design/ingame-desktop.md):
 * fetched in the background on launch, started when the desktop first opens.
 */
public final class Chromium {
    private Chromium() {}

    private static final Logger LOG = LoggerFactory.getLogger("ssc");

    /**
     * Off unless the game runs with -Dssc.desktop=true or config/ssc.json has
     * "desktop": true, until the desktop ships to every player (ADR-0043).
     */
    public static boolean enabled() {
        return Boolean.getBoolean("ssc.desktop") || Config.get().desktop;
    }

    /**
     * SSC's own Chromium builds (.github/workflows/chromium.yml), served by the old
     * PC and published by scripts/publish-chromium.ps1, which prints these pins. The
     * Java in apps/mod/mcef/java-cef must come from the same build. A platform with
     * no pin keeps the mod's own screens.
     */
    private static final String HOST = "https://home-pc.tailbac3d7.ts.net/chromium/152.0.7977.169-r2/";
    private static final Map<McefPlatform, McefDownloader.Pin> PINS = Map.of(
            McefPlatform.WINDOWS_AMD64, new McefDownloader.Pin(HOST + "windows_amd64.tar.gz",
                    "43b8457bd082c72efeff116699e78ebdd3fe25dcbfde93bf434503f5f96f559b"));

    public enum State { OFF, DOWNLOADING, READY, FAILED }

    private static volatile State state = State.OFF;
    private static volatile float progress;

    public static State state() { return state; }

    /** 0 to 1 while downloading. */
    public static float progress() { return progress; }

    private static Path dir() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("ssc").resolve("chromium");
    }

    /**
     * On launch: fetch Chromium if this machine lacks the pinned build. Its own
     * thread, so a 100 MB download never holds up ssc-io's uploads.
     */
    public static void prepare() {
        if (!enabled()) return;
        McefDownloader.Pin pin;
        try {
            pin = PINS.get(McefPlatform.getPlatform());
        } catch (RuntimeException unsupported) {
            pin = null;
        }
        if (pin == null) {
            state = State.FAILED;
            return;
        }
        McefDownloader.Pin chosen = pin;
        if (McefDownloader.installed(chosen, dir())) {
            state = State.READY;
            return;
        }
        state = State.DOWNLOADING;
        Thread t = new Thread(() -> {
            try {
                McefDownloader.ensure(chosen, dir(), (task, fraction) -> progress = fraction);
                state = State.READY;
            } catch (IOException e) {
                LOG.warn("SSC desktop download failed", e);
                state = State.FAILED;
            }
        }, "ssc-chromium-download");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** Whether the SSC key should open the desktop instead of the native screens. */
    public static boolean ready() {
        return enabled() && state == State.READY;
    }

    /** Opens a page in the desktop screen with no sign-in. Dev builds only (gg.ssc.dev.Dev). */
    public static void openUrl(String url) {
        if (state != State.READY) {
            String what = state == State.DOWNLOADING ? "Chromium is downloading, " + Math.round(progress * 100) + "%" : "Chromium is " + state.name().toLowerCase();
            Toasts.show("desktop", Toasts.Kind.INFO, "SSC desktop not ready", what);
            return;
        }
        if (!Mcef.init(dir(), dir().resolve("cache"))) {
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
                if (!Mcef.init(dir(), dir().resolve("cache"))) {
                    Toasts.show("desktop", Toasts.Kind.ERR, "Can't start the SSC desktop", "SSC opened its own screens instead");
                    gg.ssc.ui.Screens.openNative();
                    return;
                }
                Desktop.open(url);
            });
        });
    }
}
