package gg.ssc.desktop;

import com.google.gson.JsonElement;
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
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * The website in SSC Browser (ADR-0078), Discord (ADR-0079) or Watch together (ADR-0080).
 * Websites refuse to load in a frame, so each is a Chromium page of its own,
 * drawn under the desktop's: the app paints the place for it in one colour, and
 * the website shows through there. Windows and menus over the app then cover
 * the website by themselves. It has no game bridge. Render thread.
 */
final class WebPage {
    static final WebPage BROWSER = new WebPage("browser", "SSC Browser", McefWebPage.Site.ANY);
    static final WebPage DISCORD = new WebPage("discord", "Discord in game", McefWebPage.Site.DISCORD);
    static final WebPage WATCH = new WebPage("watch", "YouTube in game", McefWebPage.Site.YOUTUBE);
    private static final List<WebPage> ALL = List.of(BROWSER, DISCORD, WATCH);

    /** The website the keyboard goes to: the one clicked last, or null. */
    private static WebPage typing;
    /** The website a mouse button went down on and is not up yet, or null. */
    private static WebPage held;

    private final String app, name;
    private final McefWebPage.Site site;
    private McefWebPage page;
    /** The address to open once the app has a place for it. */
    private String wanted;
    /** The place, in shares of the desktop's page: x, y, width, height. Null while the app is hidden. */
    private double[] place;
    /** How high its window is in the pile: a higher one covers a lower one. */
    private double layer;
    private int width, height, lastWidth, lastHeight;

    private WebPage(String app, String name, McefWebPage.Site site) {
        this.app = app;
        this.name = name;
        this.site = site;
    }

    /** The website of an app; SSC Browser's when it doesn't say which. */
    static WebPage of(String app) {
        return ALL.stream().filter(p -> p.app.equals(app)).findFirst().orElse(BROWSER);
    }

    /** The websites that show, the lowest first. */
    static List<WebPage> shown() {
        return ALL.stream().filter(p -> p.at() != null).sorted(Comparator.comparingDouble(p -> p.layer)).toList();
    }

    private static Stream<McefWebPage> pages() {
        return ALL.stream().map(p -> p.page).filter(java.util.Objects::nonNull);
    }

    // ---------- what the app asks for (Bridge) ----------

    /** Goes to a website. False when it is not an address of one. */
    boolean open(String url) {
        if (!site.allows(url)) return false;
        if (page != null) page.loadURL(url);
        else {
            wanted = url;
            make();
        }
        return true;
    }

    void place(double x, double y, double w, double h, double layer) {
        boolean shown = w > 0 && h > 0, change = shown == (place == null);
        place = shown ? new double[]{x, y, w, h} : null;
        this.layer = layer;
        if (change) seeThrough();
        if (!shown && typing == this) typing = null;
        make();
    }

    private static void seeThrough() {
        if (Desktop.browser() != null) Desktop.browser().seeThrough(ALL.stream().anyMatch(p -> p.place != null));
    }

    private void make() {
        Rectangle at = at();
        if (page != null || wanted == null || at == null) return;
        width = lastWidth = at.width;
        height = lastHeight = at.height;
        page = Mcef.createWebPage(site, wanted, width, height, new McefWebPage.Listener() {
            @Override
            public void changed() {
                tell();
            }

            @Override
            public void loaded() {
                // Chromium keeps the zoom by site, so each new one needs it again.
                if (page != null) Desktop.zoom(page);
                if (page != null && WebPage.this == WATCH) page.executeJavaScript(Watch.FOLLOW, "", 0);
            }

            @Override
            public void download() {
                Toasts.show("browser", Toasts.Kind.WARN, name + " can't save files", "Open the site in your own browser");
            }

            @Override
            public void outside(String url) {
                JsonObject to = new JsonObject();
                to.addProperty("app", app);
                to.addProperty("url", url);
                event("ssc-visit", to);
            }

            @Override
            public void said(String line) {
                if (WebPage.this == WATCH) Watch.said(line);
            }
        });
        page.pointed(false);
        wanted = null;
    }

    void go(String where) {
        if (page == null) return;
        switch (where) {
            case "back" -> page.goBack();
            case "forward" -> page.goForward();
            case "stop" -> page.stopLoad();
            default -> page.reload();
        }
    }

    JsonObject state() {
        JsonObject o = new JsonObject();
        o.addProperty("app", app);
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
    private void tell() {
        if (page != null) event("ssc-browser", state());
    }

    private static void event(String name, JsonElement detail) {
        McefBrowser desktop = Desktop.browser();
        if (desktop != null) desktop.executeJavaScript("window.dispatchEvent(new CustomEvent('" + name + "',{detail:" + detail + "}))", desktop.getURL(), 0);
    }

    /** The desktop's page went away or loads again. */
    static void closeAll() {
        ALL.forEach(WebPage::close);
    }

    /** The app closed. */
    void close() {
        if (this == WATCH) Watch.stop();
        wanted = null;
        place = null;
        if (typing == this) typing = null;
        if (held == this) held = null;
        seeThrough();
        if (Desktop.browser() != null) Desktop.browser().pointed(true);
        if (page == null) return;
        McefWebPage closing = page;
        page = null;
        closing.close();
    }

    // ---------- its place ----------

    /** Its place in the desktop page's pixels, or null while it has none. */
    Rectangle at() {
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
        ALL.forEach(WebPage::fit);
    }

    private void fit() {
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
        pages().forEach(p -> p.freeze(on));
    }

    static void rate(int fps) {
        pages().forEach(p -> p.setWindowlessFrameRate(fps));
    }

    static void smooth(boolean on) {
        pages().forEach(p -> p.texture().smooth(on));
    }

    static void zoom() {
        pages().forEach(Desktop::zoom);
    }

    // ---------- drawing ----------

    /** Its picture, or null before the first. */
    McefTexture picture() {
        return page != null && page.texture().ready() ? page.texture() : null;
    }

    /** Draws them on the panel, before the desktop's page goes over them. */
    static void draw(GuiGraphicsExtractor c, int x, int y, int w, int h) {
        List<WebPage> shown = shown();
        if (shown.isEmpty()) return;
        c.fill(x, y, x + w, y + h, Sk.WINDOW);
        for (WebPage p : shown) p.drawOne(c, x, y, w, h);
    }

    private void drawOne(GuiGraphicsExtractor c, int x, int y, int w, int h) {
        Rectangle at = at();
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

    /** Puts them into a piece of the desktop's picture, where they show through, for others to see. */
    static void fill(int[] pixels, int x, int y, int w, int h) {
        // The top one first: the ones under it get only what it leaves clear.
        for (WebPage p : shown().reversed()) p.fillOne(pixels, x, y, w, h);
    }

    private void fillOne(int[] pixels, int x, int y, int w, int h) {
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

    /** The tiles of the desktop's picture they painted in since last asked, a bit each. */
    static long takePainted(Tiles.Grid grid) {
        long out = 0;
        for (WebPage p : ALL) out |= p.painted(grid);
        return out;
    }

    private long painted(Tiles.Grid grid) {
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

    /** The website the player sees there, or null when it is the desktop. */
    private static WebPage under(int x, int y) {
        if (held != null && held.at() != null) return held;
        if (Desktop.browser().texture().clear(x, y))
            for (WebPage p : shown().reversed())
                if (p.at().contains(x, y)) return p.page == null ? null : p;
        return null;
    }

    static void move(int x, int y) {
        McefBrowser desktop = Desktop.browser();
        // The desktop hears of it too: its own buttons have to stop being hovered.
        desktop.sendMouseMove(x, y);
        WebPage under = under(x, y);
        desktop.pointed(under == null);
        for (WebPage p : ALL) {
            if (p.page == null) continue;
            Rectangle at = p == under ? p.at() : null;
            p.page.pointed(at != null);
            if (at == null) p.page.sendMouseMove(-1, -1);
            else p.page.sendMouseMove(x - at.x, y - at.y);
        }
    }

    static void press(int x, int y, int button) {
        WebPage under = under(x, y);
        // The desktop gets the click as well, to bring the app's window forward and shut open menus.
        if (under == null || button == 1) Desktop.browser().sendMousePress(x, y, button);
        typing = under;
        for (WebPage p : ALL) if (p != under && p.page != null) p.page.setFocus(false);
        if (under == null) return;
        held = under;
        Rectangle at = under.at();
        under.page.sendMousePress(x - at.x, y - at.y, button);
    }

    static void release(int x, int y, int button) {
        WebPage was = held;
        held = null;
        Rectangle at = was == null ? null : was.at();
        if (at == null || button == 1) Desktop.browser().sendMouseRelease(x, y, button);
        if (at != null) was.page.sendMouseRelease(x - at.x, y - at.y, button);
    }

    static void wheel(int x, int y, double amount) {
        WebPage under = under(x, y);
        Rectangle at = under == null ? null : under.at();
        if (at == null) Desktop.browser().sendMouseWheel(x, y, amount, 0);
        else under.page.sendMouseWheel(x - at.x, y - at.y, amount, 0);
    }

    /** The page the keyboard goes to. */
    static McefBrowser keys() {
        return typing != null && typing.page != null ? typing.page : Desktop.browser();
    }
}
