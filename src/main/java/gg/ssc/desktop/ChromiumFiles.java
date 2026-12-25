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
     * no pin is UNSUPPORTED.
     */
    private static final String HOST = "https://home-pc.tailbac3d7.ts.net/chromium/158.0.8127.108/";
    static final Map<McefPlatform, McefDownloader.Pin> PINS = Map.of(
            McefPlatform.WINDOWS_AMD64, new McefDownloader.Pin(HOST + "windows_amd64.tar.gz",
                    "30ed0ff81aa3586eae73ffdf3aff8430a531dc2ab5d6847e9db8728802139198"),
            McefPlatform.LINUX_AMD64, new McefDownloader.Pin(HOST + "linux_amd64.tar.gz",
                    "9237eb3ea53555ebeca376b60f8404ff75a96a03fef073c0e2d389d81ded38f1"),
            McefPlatform.MACOS_ARM64, new McefDownloader.Pin(HOST + "macos_arm64.tar.gz",
                    "dd61eafa36317e58b32e39cf91a0b77b03547c99c695b726d836a3f073eb76ea"),
            McefPlatform.MACOS_AMD64, new McefDownloader.Pin(HOST + "macos_amd64.tar.gz",
                    "93ffb0becf8c44fc06b3ce208215c84b198281be2eb159c65b2da71bccc802f0"));

    public enum State { OFF, DOWNLOADING, READY, FAILED, UNSUPPORTED }

    private static volatile State state = State.OFF;
    private static volatile float progress;
    private static volatile boolean unpacking;

    public static State state() { return state; }

    /** 0 to 1 while downloading, then 0 to 1 again while unpacking. */
    public static float progress() { return progress; }

    public static boolean unpacking() { return unpacking; }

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
            state = State.UNSUPPORTED;
            return;
        }
        McefDownloader.Pin chosen = pin;
        if (McefDownloader.installed(chosen, dir())) {
            state = State.READY;
            return;
        }
        progress = 0;
        unpacking = false;
        state = State.DOWNLOADING;
        LOG.info("Downloading the SSC desktop's browser in the background");
        Thread t = new Thread(() -> {
            try {
                McefDownloader.ensure(chosen, dir(), (task, fraction) -> {
                    unpacking = task.equals("unpack");
                    progress = fraction;
                });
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

    /** Whether the desktop can open. */
    public static boolean ready() {
        return enabled() && state == State.READY;
    }
}
