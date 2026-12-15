package gg.ssc.io;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.ssc.Config;
import gg.ssc.ui.Toasts;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;

import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * Tells the player when a newer SSC mod is out (ADR-0036): one GET of
 * {apiUrl}/api/mod/latest per game session, on the ssc-io thread, after the
 * first join. A toast names the new version; anything that goes wrong stays
 * silent. No per-tick work (ADR-0023).
 */
public final class UpdateCheck {
    private UpdateCheck() {}

    private static final int TIMEOUT_MS = 15_000;
    // Game thread only.
    private static boolean asked;

    /** On joining a world. Only the session's first join asks. */
    public static void joined() {
        if (asked) return;
        asked = true;
        Worker.run(UpdateCheck::check);
    }

    private static void check() {
        try {
            Version mine = FabricLoader.getInstance().getModContainer("ssc")
                    .map(m -> m.getMetadata().getVersion()).orElse(null);
            if (mine == null) return;
            String latest = latest();
            if (latest != null && SemanticVersion.parse(latest).compareTo(mine) > 0)
                Toasts.show("update", Toasts.Kind.WARN, "SSC " + latest + " is out",
                        "Get it on the website or /panel in Discord");
        } catch (Exception e) {
            // Silent: an update check never bothers the player.
        }
    }

    /** The newest release's version, or null when there is none. */
    private static String latest() throws Exception {
        URI uri = URI.create(Config.get().apiUrl.replaceAll("/+$", "") + "/api/mod/latest");
        HttpURLConnection c = (HttpURLConnection) uri.toURL().openConnection();
        try {
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestProperty("Accept", "application/json");
            if (c.getResponseCode() != 200) return null;
            try (InputStreamReader r = new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8)) {
                JsonObject body = JsonParser.parseReader(r).getAsJsonObject();
                return body.has("version") ? body.get("version").getAsString() : null;
            }
        } finally {
            c.disconnect();
        }
    }
}
