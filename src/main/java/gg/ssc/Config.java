package gg.ssc;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import gg.ssc.io.Worker;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * config/ssc.json: where SSC is and the player's settings. Read once at startup and
 * written on the ssc-io thread. It holds no secret: link tokens live in {@link Tokens},
 * one per Minecraft account, so a player who switches between alts stays linked on each.
 */
public final class Config {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Config current = new Config();

    /** The API root; the mod's routes are under /mod. Production by default (ADR-0027); dev sets its own in ssc.json. */
    public String apiUrl = "https://ssc-os-kappa.vercel.app";
    /** Where mods up to 0.3.9 kept the link tokens. Moved to {@link Tokens} at startup, then gone from the file. */
    private Map<String, String> tokens;
    /** The servers the mod works on (ADR-0044), as SSC last listed them; anywhere else it does nothing. */
    public java.util.List<String> serverHosts = new java.util.ArrayList<>(java.util.List.of("play.stoneworks.gg"));
    /**
     * Turns the in-game SSC desktop off, its browser download included (ADR-0043).
     * Named apart from "desktop", the switch until 0.3.4: every config saved then holds
     * "desktop": false, which nobody chose.
     */
    public boolean desktopOff;
    /** Where the in-game desktop sits: x, y, width, height as shares of the screen (0 to 1). Null means full screen. */
    public float[] desktopRect;
    /** The in-game desktop stays on screen while playing; the cursor key (/) uses it. */
    public boolean desktopPinned;
    /** Sites the player let use the game bridge in the SSC desktop: origin to levels ("read", "world"). ADR-0043. */
    public Map<String, java.util.List<String>> bridgeGrants = new HashMap<>();
    /**
     * Money third-party apps spent through commands today, by app origin:
     * "YYYY-MM-DD amount". Counts toward the player's daily limit in Auto mode.
     */
    public Map<String, String> appSpend = new HashMap<>();
    /** What the player agreed to in the game for each third-party app, by the app's origin (ADR-0072). */
    public Map<String, AppConsent> appConsents = new HashMap<>();
    /** The Scannable chests switch: off hides the yellow and green outlines and the Scan me tags. */
    public boolean showScannable = true;
    /** SSC home's Waypoint switch: off hides the marker without removing it. */
    public boolean showWaypoint = true;
    /** Most pixels the in-game desktop's page is drawn with, top to bottom (Personalization). */
    public int desktopResolution = 720;
    /** How often a shared block screen sends its picture, in milliseconds: one of WallShare.SPEEDS. */
    public int shareEvery = 2000;
    /** How many pixels high that picture is: one of Tiles.QUALITIES. */
    public int shareHeight = 480;
    /** SSC home's Stock alerts switch, for owners and managers. */
    public boolean stockAlerts = true;
    /** The welcome screen's Never show this again. */
    public boolean welcomeHidden;
    /** Testing only: every shop sign on a container shows as due; a click on the container clears it (Chests). */
    public boolean testOutlines;
    /** The player's Personalization from SSC, kept so screens match before SSC answers (Look). */
    public String lookAccent = "ocean";
    public String lookWallpaper = "night";
    public String lookTint;
    /** Research tool, off by default: gg.ssc.dev.Recorder. */
    public boolean recorder;
    /** Commands the recorder may run from ssc-run.txt: read-only ones only. */
    public java.util.List<String> recorderAllow = new java.util.ArrayList<>(java.util.List.of(
            "help", "la help", "la bank", "lands help", "bal", "balance", "csn help", "csn history", "pay help"));
    /** Menu items the recorder may click: ones that only show things. */
    public java.util.List<String> recorderClickAllow = new java.util.ArrayList<>(java.util.List.of(
            "History", "Open bank", "Next page", "Previous page", "Back", "Close"));

    public static Config get() { return current; }

    public static void load() {
        Path p = path();
        try {
            if (Files.exists(p)) {
                Config c = GSON.fromJson(Files.readString(p, StandardCharsets.UTF_8), Config.class);
                if (c != null) {
                    if (c.appConsents == null) c.appConsents = new HashMap<>();
                    if (c.bridgeGrants == null) c.bridgeGrants = new HashMap<>();
                    if (c.serverHosts == null || c.serverHosts.isEmpty())
                        c.serverHosts = new java.util.ArrayList<>(java.util.List.of("play.stoneworks.gg"));
                    current = c;
                }
            }
        } catch (Exception e) {
            // Its own logger: SscClient registers keys, too early before launch.
            LoggerFactory.getLogger("ssc").error("[SSC] config/ssc.json unreadable, using defaults", e);
        }
    }

    public static String key(UUID uuid) {
        return uuid == null ? "" : uuid.toString().replace("-", "").toLowerCase();
    }

    public String token(UUID uuid) {
        return Tokens.get().token(Tokens.key(apiUrl, uuid));
    }

    public void setToken(UUID uuid, String token) {
        try {
            Tokens.get().put(Tokens.key(apiUrl, uuid), token);
        } catch (IOException e) {
            // Linked until the game closes; the player links again after that.
            LoggerFactory.getLogger("ssc").error("[SSC] could not save the link: {}", e.getMessage());
        }
    }

    /** SSC refused {@code refused}: forgets it, unless a newer token took its place meanwhile. True when forgotten. */
    public boolean dropToken(UUID uuid, String refused) {
        return Tokens.get().drop(Tokens.key(apiUrl, uuid), refused);
    }

    /** Whether this account's token was once in config/ssc.json, so SSC should replace it. */
    public boolean replaceDue(UUID uuid) {
        return Tokens.get().replaceDue(Tokens.key(apiUrl, uuid));
    }

    /** Moves the tokens an older mod left in config/ssc.json out of the game folder, and rewrites the file without them. */
    public void moveTokens() {
        if (tokens == null) return;
        try {
            Tokens.get().adopt(apiUrl, tokens);
        } catch (IOException e) {
            LoggerFactory.getLogger("ssc").error("[SSC] could not move the saved links: {}", e.getMessage());
            return;
        }
        tokens = null;
        save();
    }

    /** What a player agreed to for one app: never less than what the app is allowed to do. */
    public static final class AppConsent {
        public java.util.List<String> permissions = new java.util.ArrayList<>();
        public java.util.List<String> commands = new java.util.ArrayList<>();
        public boolean auto;
        public long moneyPerCall;
        public long moneyPerDay;
    }

    /** Written to a temp file, then moved, so a crash never leaves half a config. */
    public void save() {
        String json = GSON.toJson(this);
        Worker.run(() -> {
            Path p = path();
            Path tmp = p.resolveSibling("ssc.json.tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        });
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("ssc.json");
    }
}
