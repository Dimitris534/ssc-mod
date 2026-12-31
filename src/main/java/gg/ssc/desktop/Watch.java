package gg.ssc.desktop;

import com.google.gson.JsonObject;
import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import gg.ssc.mcef.Mcef;
import gg.ssc.mcef.McefWebPage;
import gg.ssc.ui.Toasts;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Watch together (ADR-0080): a YouTube video on a block screen. Each player's
 * game plays the video itself. The host's tells SSC which one and how far it is;
 * a viewer who right-clicked the screen follows that. Game thread.
 */
final class Watch {
    private Watch() {}

    private static final Pattern VIDEO = Pattern.compile("[A-Za-z0-9_-]{11}");

    static boolean video(String id) {
        return VIDEO.matcher(id).matches();
    }

    // ---------- the host ----------

    private static String video;
    private static double at;
    private static boolean playing;
    /** When {@link #at} was true. */
    private static long since;

    private static final String SAYS = "ssc-watch ";
    /** Off by more than this many seconds, the host jumped, and viewers hear at once. */
    private static final double JUMP = 1;
    /** Nothing said for this long: the page shows no video any more. */
    private static final double SILENCE = 10;

    /**
     * Runs in YouTube's page and says twice a second what its player plays. The
     * small previews of its lists are other players. During an ad the video waits.
     */
    static final String FOLLOW = """
            (() => {
              if (window.__sscWatch) return;
              window.__sscWatch = true;
              let video = '', at = 0;
              setInterval(() => {
                const short = location.pathname.match(/^\\/shorts\\/([^/]+)/);
                const player = document.getElementById(short ? 'shorts-player' : 'movie_player');
                if (!player?.getPlayerState || !player.offsetWidth) return;
                const state = player.getPlayerState(), ad = player.classList.contains('ad-showing');
                const address = short?.[1] || new URLSearchParams(location.search).get('v');
                const id = ad ? address : player.getVideoData?.().video_id || address;
                if (!id) return;
                if (id !== video) { video = id; at = 0; }
                if (!ad) at = player.getCurrentTime();
                console.debug('ssc-watch ' + id + ' ' + at.toFixed(2) + ' ' + (!ad && (state === 1 || state === 3)));
              }, 500);
            })();""";

    /** A line of the page's console: from {@link #FOLLOW}, or none of ours. */
    static void said(String line) {
        if (!line.startsWith(SAYS)) return;
        String[] part = line.substring(SAYS.length()).split(" ");
        if (part.length != 3 || !video(part[0]) || !part[1].matches("\\d{1,6}\\.\\d{2}")) return;
        double seconds = Double.parseDouble(part[1]);
        boolean plays = part[2].equals("true");
        boolean news = !part[0].equals(video) || plays != playing || Math.abs(seconds - now(at, playing, since)) > JUMP;
        video = part[0];
        at = seconds;
        playing = plays;
        since = System.nanoTime();
        if (news) WallShare.changed();
    }

    static void stop() {
        if (video == null) return;
        video = null;
        WallShare.changed();
    }

    static boolean hosting() {
        return video != null && System.nanoTime() - since < SILENCE * 1e9;
    }

    static boolean playing() {
        return hosting() && playing;
    }

    /** For SSC, or null when nothing plays. */
    static JsonObject state() {
        if (!hosting()) return null;
        JsonObject o = new JsonObject();
        o.addProperty("video", video);
        o.addProperty("at", now(at, playing, since));
        o.addProperty("playing", playing);
        return o;
    }

    static double now(double at, boolean playing, long since) {
        return playing ? at + (System.nanoTime() - since) / 1e9 : at;
    }

    // ---------- a viewer ----------

    /** The video is laid out this high at most: YouTube then sends 720p. */
    private static final int HIGH = 720;
    private static final int FPS = 30;
    private static final int ASK_TICKS = 20, SEND_TICKS = 5, CLICK_TICKS = 20, GONE_TICKS = 60;
    /** Full sound this near, none this far, in blocks. */
    private static final double LOUD = 8, SILENT = 40;

    /** The screen this player watches, or null. */
    private static WallShare.Other on;
    private static McefWebPage page;
    private static JsonObject heard;
    private static long heardAt;
    private static int askIn, sendIn, clickIn, gone;
    private static boolean asking;

    /** Whether Chromium has work to do for it. */
    static boolean open() {
        return page != null;
    }

    /** A right-click on someone's screen with a video: watches it, or stops. */
    static void toggle(WallShare.Other o) {
        boolean stop = watches(o);
        leave();
        if (stop) return;
        if (!ChromiumFiles.ready() || !Chromium.start()) {
            Toasts.show("watch", Toasts.Kind.WARN, "Can't play videos yet", "SSC is still getting its browser");
            return;
        }
        on = o;
        Wall.Page size = size(o.wall);
        page = Mcef.createWebPage(McefWebPage.Site.ANY, Config.get().apiUrl.replaceAll("/+$", "") + "/watch", size.width(), size.height(), new McefWebPage.Listener() {
            @Override
            public void changed() {}

            @Override
            public void loaded() {}

            @Override
            public void download() {}

            @Override
            public void outside(String url) {}
        });
        page.pointed(false);
        page.setWindowlessFrameRate(FPS);
        page.texture().smooth(true);
        Toasts.show("watch", "Watching with " + o.owner, "Right-click the screen again to stop");
    }

    static void leave() {
        if (page != null) page.close();
        page = null;
        on = null;
        heard = null;
        asking = false;
        askIn = sendIn = clickIn = gone = 0;
    }

    private static Wall.Page size(Wall wall) {
        return wall.page(Math.min(HIGH, Config.get().desktopResolution));
    }

    static boolean watches(WallShare.Other o) {
        return on != null && on.id.equals(o.id);
    }

    /** The video's picture for this screen, or null when it is not watched or not there yet. */
    static Identifier picture(WallShare.Other o) {
        return watches(o) && heard != null && page.texture().ready() ? page.texture().id() : null;
    }

    static String cover(WallShare.Other o) {
        return watches(o) ? "Loading the video" : "Right-click to watch with " + o.owner;
    }

    static void tick(Minecraft mc, List<WallShare.Other> nearest) {
        if (on == null) return;
        WallShare.Other now = null;
        for (WallShare.Other o : nearest) if (watches(o) && o.video != null) now = o;
        if (now == null || !page.error().isEmpty()) {
            // The list is made anew now and then, so one look is not enough.
            if (++gone > GONE_TICKS) leave();
            return;
        }
        gone = 0;
        if (!now.wall.equals(on.wall)) page.resize(size(now.wall).width(), size(now.wall).height());
        on = now;
        if (--askIn <= 0 && !asking) {
            askIn = ASK_TICKS;
            ask();
        }
        if (heard == null || --sendIn > 0) return;
        sendIn = SEND_TICKS;
        // Browsers keep sound off until the page is clicked. Its title says it was.
        if (!page.title().startsWith("watching") && (clickIn -= SEND_TICKS) <= 0) {
            clickIn = CLICK_TICKS;
            int x = page.texture().width() / 2, y = page.texture().height() / 2;
            page.sendMousePress(x, y, 1);
            page.sendMouseRelease(x, y, 1);
            page.setFocus(false);
        }
        boolean plays = heard.get("playing").getAsBoolean();
        page.executeJavaScript(String.format(Locale.ROOT, "window.sscWatch&&sscWatch({video:'%s',at:%.2f,playing:%b,volume:%d})",
                heard.get("video").getAsString(), now(heard.get("at").getAsDouble(), plays, heardAt), plays, volume(mc)), "", 0);
    }

    /** By the game's Jukebox slider, and quieter farther away. */
    private static int volume(Minecraft mc) {
        double away = Math.sqrt(on.wall.distanceSq(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ()));
        return volume(mc.options.getFinalSoundSourceVolume(SoundSource.RECORDS), away);
    }

    static int volume(double slider, double away) {
        return (int) Math.round(100 * slider * Math.clamp((SILENT - away) / (SILENT - LOUD), 0, 1));
    }

    private static void ask() {
        String token = Config.get().token(Minecraft.getInstance().getUser().getProfileId()), path = "/walls/" + on.id + "/watch";
        McefWebPage about = page;
        asking = true;
        Worker.run(() -> {
            Api.Reply r = null;
            long before = System.nanoTime();
            try {
                r = Api.call(Api.live(), "GET", path, null, token, null);
            } catch (IOException ignored) {
                // Plays on; asked again in a second.
            }
            Api.Reply reply = r;
            // It was true about halfway through the call.
            long middle = before + (System.nanoTime() - before) / 2;
            Worker.toGame(() -> {
                if (about != page) return;
                asking = false;
                if (reply != null && reply.status() == 404) leave();
                else if (reply != null && reply.ok() && video(reply.body().get("video").getAsString())) {
                    heard = reply.body();
                    heardAt = middle;
                }
            });
        });
    }
}
