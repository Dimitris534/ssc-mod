package gg.ssc.ui;

import com.google.gson.JsonObject;
import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import gg.ssc.link.Link;
import net.minecraft.client.Minecraft;

import java.util.Map;

/**
 * The player's Personalization in game (ADR-0021): the accent, and the wallpaper's
 * tint mixed into the surfaces and muted text, as the website does. The presets and
 * percentages copy apps/web/src/index.css (--accent-*-to and -text, --wall-*-tint,
 * --base-*, and the color-mix shares of --surface-* and --text-muted); keep them in
 * step. The wallpaper image itself stays on the website.
 */
public final class Look {
    private Look() {}

    private static final Map<String, int[]> ACCENTS = Map.of(
            "ocean", new int[] {0x56BCE8, 0xFFFFFF},
            "emerald", new int[] {0x3CC48A, 0xFFFFFF},
            "teal", new int[] {0x36C2B9, 0xFFFFFF},
            "amber", new int[] {0xF2B844, 0x1B1305},
            "coral", new int[] {0xEF7B62, 0xFFFFFF});
    private static final Map<String, Integer> TINTS = Map.of(
            "graphite", 0x6B7A80,
            "deep-sea", 0x2878BE,
            "forest", 0x2E8B62,
            "dusk", 0xC86A50,
            "night", 0x4A5AC8);
    private static final int BASE_WINDOW = 0x101417, BASE_BAR = 0x1B2225, BASE_RAISED = 0x293236,
            BASE_MUTED = 0xAAB6B3;

    /** The saved look, before SSC answers. */
    public static void fromConfig() {
        Config c = Config.get();
        apply(c.lookAccent, c.lookWallpaper, c.lookTint);
    }

    /** Asks SSC for the player's look and applies it; on join and when SSC home opens. */
    public static void refresh() {
        if (!Link.linked()) return;
        String token = Config.get().token(Minecraft.getInstance().getUser().getProfileId());
        Worker.run(() -> {
            Api.Reply r = Api.call("GET", "/look", null, token, null);
            if (!r.ok()) return;
            JsonObject b = r.body();
            String accent = b.get("accent").getAsString(), wallpaper = b.get("wallpaper").getAsString();
            String tint = b.has("tint") && !b.get("tint").isJsonNull() ? b.get("tint").getAsString() : null;
            Worker.toGame(() -> {
                apply(accent, wallpaper, tint);
                Config c = Config.get();
                if (accent.equals(c.lookAccent) && wallpaper.equals(c.lookWallpaper) && java.util.Objects.equals(tint, c.lookTint)) return;
                c.lookAccent = accent;
                c.lookWallpaper = wallpaper;
                c.lookTint = tint;
                c.save();
            });
        });
    }

    /** Sets Sk's surfaces, muted text and accent. tint is "#rrggbb" for a custom wallpaper, else null. */
    public static void apply(String accent, String wallpaper, String tint) {
        int[] a = ACCENTS.getOrDefault(accent, ACCENTS.get("ocean"));
        int t = tint != null && tint.matches("#[0-9a-fA-F]{6}")
                ? Integer.parseInt(tint.substring(1), 16)
                : TINTS.getOrDefault(wallpaper, TINTS.get("night"));
        Sk.WINDOW = opaque(mix(t, BASE_WINDOW, 0.07));
        Sk.BAR = opaque(mix(t, BASE_BAR, 0.10));
        Sk.RAISED = opaque(mix(t, BASE_RAISED, 0.13));
        Sk.HOVER = opaque(mix(0xFFFFFF, Sk.RAISED & 0xFFFFFF, 0.08));
        Sk.MUTED = opaque(mix(t, BASE_MUTED, 0.18));
        Sk.ACCENT = opaque(a[0]);
        Sk.ACCENT_TEXT = opaque(a[1]);
    }

    private static int opaque(int rgb) { return 0xFF000000 | rgb; }

    /** CSS color-mix(in oklab, a share, b): share of a, the rest b. */
    static int mix(int a, int b, double share) {
        double[] x = oklab(a), y = oklab(b);
        double[] m = new double[3];
        for (int i = 0; i < 3; i++) m[i] = x[i] * share + y[i] * (1 - share);
        return rgb(m);
    }

    private static double lin(int c) {
        double v = c / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static int srgb(double v) {
        double c = v <= 0.0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
        return (int) Math.round(Math.max(0, Math.min(1, c)) * 255);
    }

    private static double[] oklab(int rgb) {
        double r = lin(rgb >> 16 & 0xFF), g = lin(rgb >> 8 & 0xFF), b = lin(rgb & 0xFF);
        double l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
        double m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
        double s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
        return new double[] {
                0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
                1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
                0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s};
    }

    private static int rgb(double[] lab) {
        double l = lab[0] + 0.3963377774 * lab[1] + 0.2158037573 * lab[2];
        double m = lab[0] - 0.1055613458 * lab[1] - 0.0638541728 * lab[2];
        double s = lab[0] - 0.0894841775 * lab[1] - 1.2914855480 * lab[2];
        l = l * l * l;
        m = m * m * m;
        s = s * s * s;
        int r = srgb(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s);
        int g = srgb(-1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s);
        int b = srgb(-0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s);
        return r << 16 | g << 8 | b;
    }
}
