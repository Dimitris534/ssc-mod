package gg.ssc.desktop;

import com.mojang.blaze3d.platform.InputConstants;
import gg.ssc.SscClient;
import gg.ssc.mcef.McefWebPage;
import net.minecraft.client.input.KeyEvent;

import java.util.function.Consumer;

import static gg.ssc.desktop.WallPreview.Y;
import static gg.ssc.desktop.WallPreview.await;
import static gg.ssc.desktop.WallPreview.check;
import static gg.ssc.desktop.WallPreview.fps;
import static gg.ssc.desktop.WallPreview.look;
import static gg.ssc.desktop.WallPreview.mc;
import static gg.ssc.desktop.WallPreview.rightClick;
import static gg.ssc.desktop.WallPreview.shot;
import static gg.ssc.desktop.WallPreview.size;
import static gg.ssc.desktop.WallPreview.sneakKey;
import static gg.ssc.desktop.WallPreview.stand;
import static gg.ssc.desktop.WallPreview.then;

/**
 * Dev builds only: Watch together, both sides in one game. This player hosts a
 * real YouTube video on their own screen, and the stand-in API gives Riley's
 * screen on the left the same video, which this player then watches too.
 */
final class WatchPreview {
    private WatchPreview() {}

    /** Notes what YouTube's player says about itself. */
    private static final String LISTEN = "window.addEventListener('message',e=>{try{const i=JSON.parse(e.data).info;window.y={...window.y,...i};if(i.currentTime!==undefined)window.y.read=performance.now()}catch{}})";
    private static final String TIME = "(y.currentTime+(y.playerState===1?(performance.now()-y.read)/1000:0)).toFixed(2)+' '+y.playerState+' '+y.volume+' '+(y.videoData?.video_id??'')";

    private static McefWebPage viewer() {
        return WallSharePreview.field(Watch.class, null, "page");
    }

    /** The host's player on YouTube's own page. */
    private static final String PLAYER = "document.getElementById('movie_player')";

    /** The host's video: what the page itself says, next to what the mod heard. */
    private static void hostTruth(String what) {
        WebPreview.ask(what, PLAYER + ".getCurrentTime().toFixed(2)+' '+" + PLAYER + ".getVideoData().video_id", a -> {
            String[] v = a.split(" ");
            var heard = Watch.state();
            check(what + ": the mod heard " + heard, heard != null && v.length == 2 && heard.get("video").getAsString().equals(v[1])
                    && Math.abs(heard.get("at").getAsDouble() - Double.parseDouble(v[0])) < 1.2);
        });
    }

    /** The viewer's player: seconds, state, volume, video. */
    private static void viewer(String what, Consumer<String[]> then) {
        then(2, () -> viewer().executeJavaScript("document.title='watching '+" + TIME, "", 0));
        WallPreview.then(8, () -> {
            String t = viewer().title();
            SscClient.LOG.info("[WALL] viewer {}: {}; host: {}", what, t, Watch.state());
            then.accept((t + " - - - -").split(" "));
        });
    }

    private static void inSync(String what, String state, double most) {
        viewer(what, v -> {
            double off;
            try {
                // The title was set 8 ticks ago, and a playing host moved on since.
                off = Double.parseDouble(v[1]) - Watch.state().get("at").getAsDouble() + ("1".equals(state) ? 0.4 : 0);
            } catch (NumberFormatException e) {
                off = 999;
            }
            check(what + ": off by " + String.format("%.2f", off) + " s, state " + v[2], Math.abs(off) <= most && v[2].equals(state));
        });
    }

    private static String before = "";

    /** Back to the host's own screen, cursor on the page. */
    private static void onHost() {
        then(2, () -> look(3, Y + 4));
        rightClick(() -> check("cursor on the host's page", mc.gui.screen() instanceof WallScreen));
        then(20, () -> {});
    }

    static void steps() {
        WallPreview.build();
        then(0, () -> {
            WallSharePreview.leftWall();
            WallSharePreview.addRiley();
        });
        sneakKey("put up", () -> size(1, 1));
        then(20, () -> look(5.5, Y + 6.5));
        rightClick(() -> size(5, 6));
        await(400, "desktop drawn", Desktop::drawn);
        then(20, () -> look(3, Y + 4));
        rightClick(() -> check("cursor on the page", mc.gui.screen() instanceof WallScreen));
        then(60, () -> {
            WebPreview.now = WebPage.WATCH;
            WebPreview.button("Watch together");
        });
        await(600, "YouTube loaded", () -> WebPreview.loaded() && WebPreview.url().contains("youtube.com"));
        await(100, "YouTube shows through", WebPreview::through);
        then(60, () -> {
            SscClient.LOG.info("[WALL] at {}", WebPreview.url());
            shot("watch-youtube");
            check("nothing plays yet", !Watch.hosting());
        });
        // Its consent page, in the countries that have one.
        WebPreview.ask("consent", "(()=>{const b=[...document.querySelectorAll('button')].find(e=>e.offsetParent&&/^(Reject all|Απόρριψη όλων)$/.test((e.innerText||e.ariaLabel||'').trim()));b?.click();return !!b})()", a -> {});
        then(100, () -> {});
        await(300, "YouTube's home", () -> WebPreview.loaded() && WebPreview.url().startsWith("https://www.youtube.com/"));
        WebPreview.clickOn("the search box", "document.querySelector('input[name=search_query]')");
        then(10, () -> WebPreview.type("big buck bunny 60fps official blender foundation"));
        then(6, () -> WebPreview.key(InputConstants.KEY_RETURN));
        await(300, "results", () -> WebPreview.url().contains("/results"));
        then(80, () -> shot("watch-results"));
        WebPreview.clickOn("a video", "(document.querySelector('ytd-video-renderer a[href*=\"aqz-KE-bpKQ\"]')||document.querySelector('ytd-video-renderer a[href*=\"/watch\"]'))");
        await(1200, "the host's video plays", Watch::playing);
        then(100, () -> shot("watch-host"));
        hostTruth("playing");
        then(2, () -> mc.gui.screen().keyPressed(new KeyEvent(InputConstants.KEY_ESCAPE, 0, 0)));
        fps("the host's video, left alone");
        then(2, WallSharePreview::lookLeft);
        await(300, "Riley's screen has the video", () -> WallShare.watchable(mc) != null);
        then(10, () -> shot("watch-cover"));
        rightClick(() -> check("watching", Watch.open()));
        await(200, "its picture", () -> Watch.picture(WallShare.nearest().getFirst()) != null);
        then(10, () -> viewer().executeJavaScript(LISTEN, "", 0));
        then(200, () -> shot("watch-viewer"));
        inSync("playing", "1", 1.5);
        viewer("near", v -> check("sound on: " + v[3], Integer.parseInt(v[3].replaceAll("\\D", "0")) > 50));
        fps("host and viewer at once");
        onHost();
        WebPreview.clickOn("the player", PLAYER);
        then(80, () -> {});
        inSync("paused", "2", 0.8);
        WebPreview.ask("jump", PLAYER + ".seekTo(200,true)", a -> {});
        WebPreview.clickOn("the player", PLAYER);
        then(200, () -> {});
        hostTruth("after a jump");
        inSync("after a jump", "1", 1.5);
        then(2, () -> WebPreview.key(InputConstants.KEY_ESCAPE));
        then(0, () -> stand(9.5, 30.5));
        then(40, () -> {});
        viewer("far", v -> check("quieter far away: " + v[3], Integer.parseInt(v[3].replaceAll("\\D", "0")) < 60));
        then(0, () -> stand(0.5, 7.5));
        onHost();
        then(20, () -> before = Watch.state() == null ? "" : Watch.state().get("video").getAsString());
        WebPreview.clickOn("the next video", "[...document.querySelectorAll('#related a[href*=\"/watch\"]')].find(e=>e.offsetWidth>40)");
        then(300, () -> shot("watch-next"));
        hostTruth("next video");
        viewer("next video", v -> check("follows from " + before + " to the next video", Watch.hosting() && !v[4].equals(before) && v[4].equals(Watch.state().get("video").getAsString())));
        then(2, () -> WebPreview.key(InputConstants.KEY_ESCAPE));
        then(2, WallSharePreview::lookLeft);
        rightClick(() -> check("a second click stops", !Watch.open()));
        rightClick(() -> check("and a third watches again", Watch.open()));
        then(100, () -> look(3, Y + 4));
        rightClick(() -> check("the host's own screen still takes clicks", mc.gui.screen() instanceof WallScreen));
        WebPreview.ask("YouTube's home", "document.querySelector('a#logo').click()", a -> {});
        then(260, () -> {
            SscClient.LOG.info("[WALL] at {}, {}", WebPreview.url(), Watch.state());
            shot("watch-home");
        });
        then(10, () -> WebPreview.button("Close"));
        then(80, () -> check("the host closing the app ends it for all", !Watch.hosting() && !Watch.open()));
        then(2, () -> mc.gui.setScreen(null));
        then(2, () -> Walls.close(null));
    }
}
