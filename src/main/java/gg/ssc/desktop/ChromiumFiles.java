package gg.ssc.desktop;

import gg.ssc.Config;
import gg.ssc.mcef.McefDownloader;
import gg.ssc.mcef.McefPlatform;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/**
 * Chromium's files for the in-game desktop: which build, where it goes, and its
 * download. Runs before Minecraft starts (gg.ssc.PreLaunch), so nothing here may
 * use a net.minecraft class.
 */
public final class ChromiumFiles {
    private ChromiumFiles() {}

    private static final Logger LOG = LoggerFactory.getLogger("ssc");

    /**
     * On for every player (ADR-0043), unless config/ssc.json has "desktopOff": true.
     */
    public static boolean enabled() {
        return !Config.get().desktopOff;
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

    static Path dir() {
        return FabricLoader.getInstance().getGameDir().resolve("ssc").resolve("chromium");
    }

    /**
     * Fetches Chromium if this machine lacks the pinned build. Its own thread, so
     * the download never holds up the game or ssc-io's uploads. Called when the
     * game launches and again on joining, which retries a download that failed.
     */
    public static synchronized void prepare() {
        if (!enabled() || state == State.DOWNLOADING || state == State.READY) return;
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
        LOG.info("Downloading the SSC desktop's browser in the background");
        Thread t = new Thread(() -> {
            try {
                McefDownloader.ensure(chosen, dir(), (task, fraction) -> progress = fraction);
                state = State.READY;
                LOG.info("The SSC desktop's browser is ready");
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
}
