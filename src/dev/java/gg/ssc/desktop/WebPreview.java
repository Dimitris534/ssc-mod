package gg.ssc.desktop;

import com.mojang.blaze3d.platform.InputConstants;
import gg.ssc.SscClient;
import gg.ssc.mcef.McefBrowser;
import gg.ssc.mcef.McefTexture;
import gg.ssc.mcef.McefWebPage;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

import java.awt.Rectangle;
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
import static gg.ssc.desktop.WallPreview.then;

/**
 * Dev builds only: SSC Browser on the panel and on a block screen, through the
 * game's own mouse and keys. It searches Google for real, and uses a test site at
 * localhost:8788 for what a website may not do. The SSC site and a stand-in API
 * have to be at apiUrl.
 */
final class WebPreview {
    private WebPreview() {}

    private static final String SITE = "http://localhost:8788/";
    /** The website the steps look at. */
    static WebPage now = WebPage.BROWSER;
    private static String said = "";
    private static int asked;

    static McefWebPage site() {
        return WallSharePreview.field(WebPage.class, now, "page");
    }

    static String url() {
        return site() == null || site().getURL() == null ? "" : site().getURL();
    }

    /** Runs JavaScript in the website. Its answer comes back through the title. */
    static void ask(String what, String js, Consumer<String> then) {
        then(2, () -> {
            said = "";
            asked++;
            site().executeJavaScript("(()=>{let r;try{r=" + js + "}catch(e){r='threw '+e}document.title='#" + asked + "#'+r})()", "", 0);
        });
        WallPreview.then(8, () -> {
            String t = site().title(), mark = "#" + asked + "#";
            said = t.startsWith(mark) ? t.substring(mark.length()) : "no answer";
            SscClient.LOG.info("[WALL] {}: {}", what, said);
            then.accept(said);
        });
    }

    /** The middle of an element of the website, in the website's own pixels. */
    private static String middle(String element) {
        return "(()=>{const b=(" + element + ").getBoundingClientRect();return (b.x+b.width/2)*devicePixelRatio+','+(b.y+b.height/2)*devicePixelRatio})()";
    }

    /** Clicks an element of the website with the game's own cursor. */
    static void clickOn(String what, String element) {
        ask("where " + what + " is", middle(element), at -> {
            if (!at.matches("[\\d.]+,[\\d.]+")) {
                check("found " + what, false);
                return;
            }
            Rectangle place = now.at();
            click(place.x + Double.parseDouble(at.split(",")[0]), place.y + Double.parseDouble(at.split(",")[1]));
        });
    }

    /** A click at a pixel of the desktop's page, on the panel or on the block screen. */
    private static void click(double x, double y) {
        var screen = mc.gui.screen();
        double gx, gy;
        if (screen instanceof WallScreen) {
            McefTexture t = Desktop.browser().texture();
            double[] g = WallPreview.gui(x / t.width(), y / t.height());
            gx = g[0];
            gy = g[1];
        } else {
            int[] r = Desktop.rect(screen.width, screen.height);
            gx = r[0] + x / Desktop.pageScale();
            gy = r[1] + Desktop.BAR + y / Desktop.pageScale();
        }
        var e = new MouseButtonEvent(gx, gy, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        screen.mouseMoved(gx, gy);
        screen.mouseClicked(e, false);
        screen.mouseReleased(e);
    }

    static void type(String text) {
        for (char c : text.toCharArray()) mc.gui.screen().charTyped(new CharacterEvent(c));
    }

    static void key(int key) {
        mc.gui.screen().keyPressed(new KeyEvent(key, 0, 0));
        // Esc has shut the screen by now.
        if (mc.gui.screen() != null) mc.gui.screen().keyReleased(new KeyEvent(key, 0, 0));
    }

    /** Presses a button of the SSC desktop by its name. */
    static void button(String name) {
        McefBrowser b = Desktop.browser();
        b.executeJavaScript("[...document.querySelectorAll('button')].filter(e=>e.offsetParent&&(e.ariaLabel||e.title||e.innerText).trim()==='" + name + "').pop()?.click()", "", 0);
    }

    private static void address(String url) {
        then(2, () -> {
            Rectangle at = now.at();
            click(at.x + at.width / 2.0, at.y - 26 * Desktop.pageScale() / mc.getWindow().getGuiScale());
        });
        then(10, () -> type(url));
        then(6, () -> shot("web-typing"));
        then(4, () -> key(InputConstants.KEY_RETURN));
    }

    /** Whether the website shows through at its corners and middle. */
    static boolean through() {
        Rectangle r = now.at();
        if (r == null) return false;
        McefTexture t = Desktop.browser().texture();
        return t.clear(r.x + 4, r.y + 4) && t.clear(r.x + r.width / 2, r.y + r.height / 2) && t.clear(r.x + r.width / 2, r.y + r.height - 20);
    }

    static boolean loaded() {
        return site() != null && !site().loading() && now.picture() != null;
    }

    /** SSC_WALL_PREVIEW=discord: the Discord app, signed out. Run it twice: the second time finds what the first one stored. */
    static void discord() {
        WallPreview.build();
        now = WebPage.DISCORD;
        then(5, () -> KeyMapping.click(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_I)));
        await(600, "desktop drawn", Desktop::drawn);
        then(60, () -> button("Discord"));
        await(600, "Discord loaded", () -> loaded() && url().startsWith("https://discord.com/"));
        await(100, "Discord shows through", WebPreview::through);
        then(160, () -> {
            SscClient.LOG.info("[WALL] at {}, title {}", url(), site().title());
            shot("discord");
        });
        fps("Discord on the panel");
        ask("Discord's page", "document.body.innerText.replace(/\\s+/g,' ').slice(0,300)", a -> {});
        ask("stored before", "(()=>{const f=document.body.appendChild(document.createElement('iframe')),s=f.contentWindow.localStorage,"
                + "was=s.getItem('ssc_check')+' '+/ssc_check=1/.test(document.cookie);s.setItem('ssc_check','1');"
                + "document.cookie='ssc_check=1;path=/;secure;max-age=864000';f.remove();return was})()", a -> {});
        ask("game bridge", "(()=>{window.p='pending';window.cefQuery&&cefQuery({request:'{\"action\":\"browser.status\",\"args\":{}}',onSuccess:r=>p='ANSWERED '+r,onFailure:(c,m)=>p='refused '+c});return 'asked'})()", a -> {});
        ask("game bridge", "window.p", a -> check("Discord gets no answer from the game", !a.startsWith("ANSWERED")));
        ask("microphone", "(()=>{window.m='pending';navigator.mediaDevices.getUserMedia({audio:true}).then(s=>{s.getTracks().forEach(t=>t.stop());m='ALLOWED'},e=>m=e.name);return 'asked'})()", a -> {});
        then(40, () -> {});
        ask("microphone", "window.m", a -> check("the page gets no microphone", !a.equals("ALLOWED") && !a.equals("pending")));
        // Before any click: Chromium counts one from the last seconds as the player's wish.
        ask("a site without a click", "location.href='" + SITE + "'", a -> {});
        then(60, () -> check("stays on Discord", url().startsWith("https://discord.com/") && WebPage.BROWSER.at() == null));
        clickOn("a text box", "document.querySelector('input[name=email]')");
        then(6, () -> type("someone"));
        ask("typed", "document.querySelector('input[name=email]').value", a -> check("Discord takes typing", a.equals("someone")));
        ask("a link", "(()=>{const a=document.createElement('a');a.id='sscLink';a.target='_blank';a.href='" + SITE + "';a.textContent='link';"
                + "a.style='position:fixed;left:20px;top:20px;z-index:99999;padding:20px;background:#fff';document.body.append(a);return 'added'})()", a -> {});
        clickOn("a link to another site", "document.querySelector('#sscLink')");
        then(2, () -> now = WebPage.BROWSER);
        await(200, "SSC Browser opens it", () -> loaded() && url().equals(SITE));
        then(60, () -> check("over Discord", through() && WebPage.shown().size() == 2 && WebPage.shown().getLast() == WebPage.BROWSER));
        then(2, () -> button("Restore"));
        then(40, () -> {
            shot("discord-two");
            check("both show", WebPage.shown().size() == 2);
        });
        clickOn("a text box over Discord", "document.querySelector('#name')");
        then(6, () -> type("top"));
        ask("typed", "document.querySelector('#name').value", a -> check("the top website takes typing", a.equals("top")));
        then(2, () -> button("Close"));
        then(20, () -> {
            now = WebPage.DISCORD;
            check("Discord is still there", site() != null && through());
        });
        then(2, () -> button("Close"));
        then(10, () -> check("closed with its window", site() == null));
        then(2, () -> mc.gui.setScreen(null));
    }

    static void steps() {
        WallPreview.build();
        then(5, () -> KeyMapping.click(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_I)));
        await(600, "desktop drawn", Desktop::drawn);
        then(60, () -> {
            shot("web-home");
            button("SSC Browser");
        });
        await(100, "the app has a place", () -> now.at() != null);
        await(400, "Google loaded", () -> loaded() && url().contains("google"));
        await(40, "the website shows through", WebPreview::through);
        then(20, () -> shot("web-google"));
        ask("user agent", "navigator.userAgent", a -> {});
        // Its consent page, in the countries that have one.
        ask("consent", "(()=>{const b=document.querySelector('#W0wltc, button[jsname=tWT92d]');b?.click();return !!b})()", a -> {});
        then(40, () -> {});
        clickOn("Google's box", "document.querySelector('[name=q]')");
        then(10, () -> type("minecraft wiki"));
        ask("typed", "document.querySelector('[name=q]').value", a -> check("Google's box takes typing", a.equals("minecraft wiki")));
        then(2, () -> key(InputConstants.KEY_RETURN));
        await(300, "results", () -> loaded() && url().contains("/search"));
        then(40, () -> {
            SscClient.LOG.info("[WALL] at {}", url());
            shot("web-results");
        });
        clickOn("a result", "[...document.querySelectorAll('a h3')].find(e=>e.getBoundingClientRect().height>0)");
        await(300, "a result opened", () -> loaded() && !url().contains("google."));
        then(60, () -> {
            SscClient.LOG.info("[WALL] at {}", url());
            shot("web-result");
        });
        fps("a website on the panel");
        then(0, () -> button("Back"));
        await(200, "Back goes to the results", () -> loaded() && url().contains("/search"));

        address(SITE);
        await(200, "typed address opened", () -> loaded() && url().equals(SITE));
        then(20, () -> shot("web-site"));
        ask("game bridge", "window.probe", a -> check("a website gets no answer from the game", !a.startsWith("ANSWERED")));
        ask("cookies", "document.cookie", a -> check("no SSC cookie", !a.contains("ssc")));
        clickOn("a text box", "document.querySelector('#name')");
        then(6, () -> type("hello"));
        ask("typed", "document.querySelector('#name').value", a -> check("a text box takes typing", a.equals("hello")));
        clickOn("a new window link", "document.querySelector('#blank')");
        await(100, "a new window link opens here", () -> loaded() && url().endsWith("/two"));
        then(2, () -> button("Back"));
        await(100, "back", () -> loaded() && url().equals(SITE));
        clickOn("window.open", "document.querySelector('#open')");
        await(100, "window.open opens here", () -> loaded() && url().endsWith("/two"));
        then(2, () -> button("Back"));
        await(100, "back", () -> loaded() && url().equals(SITE));
        clickOn("alert", "document.querySelector('#alert')");
        ask("alert", "window.alerted", a -> check("an alert does not stop the page", a.equals("1")));
        clickOn("a file", "document.querySelector('#file')");
        clickOn("a download", "document.querySelector('#dl')");
        then(20, () -> {
            check("a download leaves the page", url().equals(SITE));
            shot("web-download");
        });
        clickOn("a link to a file", "document.querySelector('#js')");
        then(20, () -> check("files on this computer stay shut", url().equals(SITE)));
        then(0, () -> {
            now.open("http://localhost:8787/probe");
        });
        await(100, "SSC's own address", () -> loaded() && url().endsWith("/probe"));
        ask("game bridge", "window.probe+' '+document.body.innerText", a -> check("not even SSC's address gets an answer or the session", !a.contains("ANSWERED") && !a.contains("secret")));
        then(0, () -> now.open("https://no-such-site.invalid/"));
        then(40, () -> {
            SscClient.LOG.info("[WALL] error {}", site().error());
            check("an error takes the website away", now.at() == null);
            shot("web-error");
            now.open(SITE);
        });
        await(100, "back from the error", () -> loaded() && through());

        // Another window over it.
        then(2, () -> button("Personalization"));
        then(30, () -> {
            check("a window over it covers the website", !through());
            shot("web-covered");
            button("Personalization");
        });
        then(30, () -> check("shows again", through()));
        then(2, () -> button("Restore"));
        then(30, () -> {
            Rectangle at = now.at();
            check("a smaller window: " + at, through() && site().texture().width() == at.width && site().texture().height() == at.height);
            shot("web-window");
        });
        then(2, () -> button("Minimize"));
        then(10, () -> check("minimized, no website", now.at() == null));
        then(2, () -> button("SSC Browser"));
        await(40, "back from the taskbar", WebPreview::through);
        then(2, () -> button("Close"));
        then(10, () -> check("closed with its window", site() == null));
        then(2, () -> mc.gui.setScreen(null));

        // On a block screen, shared.
        then(10, () -> {
            look(0.5, Y + 2.5);
            WallSharePreview.addRiley();
        });
        sneakKey("put up", () -> size(1, 1));
        then(5, () -> look(3.5, Y + 4.5));
        rightClick(() -> SscClient.LOG.info("[WALL] {}", Walls.wall()));
        await(400, "desktop drawn on the wall", Desktop::drawn);
        then(20, () -> look(1.5, Y + 3.5));
        rightClick(() -> check("cursor on the page", mc.gui.screen() instanceof WallScreen));
        then(60, () -> button("SSC Browser"));
        await(200, "Google on the wall", () -> loaded() && through());
        then(20, () -> shot("web-wall-google"));
        then(0, () -> now.open(SITE));
        await(100, "the site on the wall", () -> loaded() && url().equals(SITE));
        clickOn("a text box on the wall", "document.querySelector('#name')");
        then(6, () -> type("wall"));
        ask("typed", "document.querySelector('#name').value", a -> check("typing on the wall", a.equals("wall")));
        then(2, WallSharePreview::clickShare);
        then(260, () -> shot("web-wall-shared"));
        fps("a website on the wall, shared");
        then(2, () -> key(InputConstants.KEY_ESCAPE));
        then(20, () -> {
            check("stays on the wall", now.at() != null && mc.gui.screen() == null);
            shot("web-wall-left");
        });
        fps("a website on the wall, left alone");
        sneakKey("closed", () -> check("closing the screen closes the website", site() == null));
    }
}
