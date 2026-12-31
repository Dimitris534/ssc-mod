package gg.ssc.desktop;

import com.google.gson.JsonObject;
import gg.ssc.mcef.Mcef;
import gg.ssc.mcef.McefBrowser;
import gg.ssc.mcef.McefTexture;
import gg.ssc.mcef.McefWebPage;
import gg.ssc.ui.Sk;
import gg.ssc.ui.Toasts;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;

import java.awt.Rectangle;

/**
 * The website in the SSC Browser app (ADR-0078). Websites refuse to load in a
 * frame, so it is a second Chromium page, drawn under the desktop's: the app
 * paints the place for it in one colour, and the website shows through there.
 * Windows and menus over the app then cover the website by themselves. It has
 * no game bridge and none of the player's SSC sign-in. Render thread.
 */
final class WebPage {
    private WebPage() {}

    private static McefWebPage page;
    /** The address to open once the app has a place for it. */
    private static String wanted;
    /** The place, in shares of the desktop's page: x, y, width, height. Null while the app is hidden. */
    private static double[] place;
    private static int width, height, lastWidth, lastHeight;
    /** Whether the keyboard is the website's: it was clicked last. */
    private static boolean typing;
    /** A mouse button went down on the website and is not up yet. */
    private static boolean held;

    // ---------- what the app asks for (Bridge) ----------

    /** Goes to a website. False when it is not an address of one. */
    static boolean open(String url) {
        if (!McefWebPage.allowed(url)) return false;
        if (page != null) page.loadURL(url);
        else {
            wanted = url;
            make();
        }
        return true;
    }

    static void place(double x, double y, double w, double h) {
        boolean shown = w > 0 && h > 0;
        if (shown == (place == null) && Desktop.browser() != null) Desktop.browser().seeThrough(shown);
        place = shown ? new double[]{x, y, w, h} : null;
        if (!shown) typing = false;
        make();
    }

    private static void make() {
        Rectangle at = at();
        if (page != null || wanted == null || at == null) return;
        width = lastWidth = at.width;
        height = lastHeight = at.height;
        page = Mcef.createWebPage(wanted, width, height, new McefWebPage.Listener() {
            @Override
            public void changed() {
                tell();
            }

            @Override
            public void loaded() {
                // Chromium keeps the zoom by site, so each new one needs it again.
                if (page != null) Desktop.zoom(page);
            }

            @Override
            public void download() {
                Toasts.show("browser", Toasts.Kind.WARN, "SSC Browser can't save files", "Open the site in your own browser");
            }
        });
        page.pointed(false);
        wanted = null;
    }

    static void go(String where) {
        if (page == null) return;
        switch (where) {
            case "back" -> page.goBack();
            case "forward" -> page.goForward();
            case "stop" -> page.stopLoad();
            default -> page.reload();
        }
    }

    static JsonObject state() {
        JsonObject o = new JsonObject();
        o.addProperty("open", page != null);
        if (page == null) return o;
        o.addProperty("url", page.getURL());
        o.addProperty("title", page.title());
        o.addProperty("loading", page.loading());
        o.addProperty("back", page.back());
        o.addProperty("forward", page.forward());
        o.addProperty("error", page.error());
        return o;
    }

    /**
     * Tells the app about the website. Not through {@link AppEvents}: java-cef
     * ends a subscription with its first answer.
     */
    private static void tell() {
        McefBrowser desktop = Desktop.browser();
        if (page == null || desktop == null) return;
        desktop.executeJavaScript("window.dispatchEvent(new CustomEvent('ssc-browser',{detail:" + state() + "}))", desktop.getURL(), 0);
    }

    /** The app closed, or the desktop's page went away or loads again. */
    static void close() {
        wanted = null;
        place = null;
        typing = held = false;
        if (Desktop.browser() != null) {
            Desktop.browser().seeThrough(false);
            Desktop.browser().pointed(true);
        }
        if (page == null) return;
        McefWebPage closing = page;
        page = null;
        closing.close();
    }

    // ---------- its place ----------

    /** Its place in the desktop page's pixels, or null while it has none. */
    static Rectangle at() {
        if (place == null || !Desktop.drawn()) return null;
        McefTexture desktop = Desktop.browser().texture();
        return at(place, desktop.width(), desktop.height());
    }

    static Rectangle at(double[] place, int width, int height) {
        int x = (int) Math.round(Math.clamp(place[0], 0, 1) * width), y = (int) Math.round(Math.clamp(place[1], 0, 1) * height);
        int right = (int) Math.round(Math.clamp(place[0] + place[2], 0, 1) * width);
        int bottom = (int) Math.round(Math.clamp(place[1] + place[3], 0, 1) * height);
        return right > x && bottom > y ? new Rectangle(x, y, right - x, bottom - y) : null;
    }

    /** END_CLIENT_TICK: takes on a new size once it stays the same for a tick, so dragging an edge doesn't lay the site out again each frame. */
    static void tick() {
        Rectangle at = page == null ? null : at();
        if (at == null) return;
        if ((at.width != width || at.height != height) && at.width == lastWidth && at.height == lastHeight) {
            width = at.width;
            height = at.height;
            page.resize(width, height);
            Desktop.zoom(page);
        }
        lastWidth = at.width;
        lastHeight = at.height;
    }

    static void freeze(boolean on) {
        if (page != null) page.freeze(on);
    }

    static void rate(int fps) {
        if (page != null) page.setWindowlessFrameRate(fps);
    }

    static void smooth(boolean on) {
        if (page != null) page.texture().smooth(on);
    }

    static void zoom() {
        if (page != null) Desktop.zoom(page);
    }

    // ---------- drawing ----------

    /** Its picture, or null before the first. */
    static McefTexture picture() {
        return page != null && page.texture().ready() ? page.texture() : null;
    }

    /** Draws it on the panel, before the desktop's page goes over it. */
    static void draw(GuiGraphicsExtractor c, int x, int y, int w, int h) {
        Rectangle at = at();
        if (at == null) return;
        c.fill(x, y, x + w, y + h, Sk.WINDOW);
        McefTexture t = picture();
        if (t == null) return;
        McefTexture desktop = Desktop.browser().texture();
        c.pose().pushMatrix();
        c.pose().translate(x, y);
        c.pose().scale((float) w / desktop.width(), (float) h / desktop.height());
        int tw = Math.min(at.width, t.width()), th = Math.min(at.height, t.height());
        c.blit(RenderPipelines.GUI_TEXTURED, t.id(), at.x, at.y, 0f, 0f, tw, th, tw, th, t.width(), t.height());
        c.pose().popMatrix();
    }

    /** Puts it into a piece of the desktop's picture, where it shows through, for others to see. */
    static void fill(int[] pixels, int x, int y, int w, int h) {
        Rectangle at = at();
        McefTexture t = picture();
        Rectangle part = at == null || t == null ? null
                : at.intersection(new Rectangle(at.x, at.y, t.width(), t.height())).intersection(new Rectangle(x, y, w, h));
        if (part == null || part.isEmpty()) return;
        int[] from = t.read(part.x - at.x, part.y - at.y, part.width, part.height);
        for (int row = 0; row < part.height; row++)
            for (int col = 0; col < part.width; col++) {
                int to = (part.y - y + row) * w + part.x - x + col;
                if (pixels[to] == 0) pixels[to] = from[row * part.width + col];
            }
    }

    /** The tiles of the desktop's picture it painted in since last asked, a bit each. */
    static long takePainted(Tiles.Grid grid) {
        Rectangle at = at();
        Rectangle r = page == null ? null : page.takeDirty();
        if (r == null || at == null) return 0;
        McefTexture desktop = Desktop.browser().texture();
        return tiles(new Rectangle(at.x + r.x, at.y + r.y, r.width, r.height).intersection(at), desktop.width(), desktop.height(), grid);
    }

    static long tiles(Rectangle r, int width, int height, Tiles.Grid grid) {
        long out = 0;
        if (r.isEmpty()) return out;
        for (int row = r.y * grid.rows() / height; row <= (r.y + r.height - 1) * grid.rows() / height; row++)
            for (int col = r.x * grid.columns() / width; col <= (r.x + r.width - 1) * grid.columns() / width; col++)
                out |= 1L << row * grid.columns() + col;
        return out;
    }

    // ---------- input, at a pixel of the desktop's page ----------

    /** Its place when the website is what the player sees there, or null. */
    private static Rectangle under(int x, int y) {
        Rectangle at = page == null ? null : at();
        return at != null && (held || at.contains(x, y) && Desktop.browser().texture().clear(x, y)) ? at : null;
    }

    static void move(int x, int y) {
        McefBrowser desktop = Desktop.browser();
        // The desktop hears of it too: its own buttons have to stop being hovered.
        desktop.sendMouseMove(x, y);
        if (page == null) return;
        Rectangle at = under(x, y);
        desktop.pointed(at == null);
        page.pointed(at != null);
        if (at == null) page.sendMouseMove(-1, -1);
        else page.sendMouseMove(x - at.x, y - at.y);
    }

    static void press(int x, int y, int button) {
        Rectangle at = under(x, y);
        // The desktop gets the click as well, to bring the app's window forward and shut open menus.
        if (at == null || button == 1) Desktop.browser().sendMousePress(x, y, button);
        typing = at != null;
        if (page != null && at == null) page.setFocus(false);
        if (at == null) return;
        held = true;
        page.sendMousePress(x - at.x, y - at.y, button);
    }

    static void release(int x, int y, int button) {
        Rectangle at = held ? under(x, y) : null;
        if (at == null || button == 1) Desktop.browser().sendMouseRelease(x, y, button);
        held = false;
        if (at != null) page.sendMouseRelease(x - at.x, y - at.y, button);
    }

    static void wheel(int x, int y, double amount) {
        Rectangle at = under(x, y);
        if (at == null) Desktop.browser().sendMouseWheel(x, y, amount, 0);
        else page.sendMouseWheel(x - at.x, y - at.y, amount, 0);
    }

    /** The page the keyboard goes to. */
    static McefBrowser keys() {
        return typing && page != null ? page : Desktop.browser();
    }
}
