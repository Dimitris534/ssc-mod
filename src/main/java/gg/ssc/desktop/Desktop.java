package gg.ssc.desktop;

import gg.ssc.Config;
import gg.ssc.mcef.Mcef;
import gg.ssc.mcef.McefBrowser;
import gg.ssc.mcef.McefTexture;
import gg.ssc.ui.Sk;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import org.cef.browser.CefMessageRouter;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * The in-game SSC desktop's page (ADR-0043): one Chromium browser, its place on
 * the screen, and whether it is pinned. Pinned, it stays on the HUD while the
 * player plays, and the cursor key (/ unless rebound) opens DesktopScreen over
 * it to use it. Unpinned, it lives only while DesktopScreen is open. The same
 * page can sit on the side of a block instead (Walls, ADR-0075). WebPage is
 * the website in its SSC Browser app.
 */
public final class Desktop {
    private Desktop() {}

    static final int BAR = 12;      // title bar height, GUI pixels
    static final int MIN_W = 160, MIN_H = 100;

    private static McefBrowser browser;
    // Set while a deposit's screenshot is taken: nothing of the desktop may be on screen.
    private static boolean hidden;
    // The next DesktopScreen close keeps the page even when unpinned.
    static boolean keepOpen;
    private static CefMessageRouter router;
    // When the page was last asked for, for the cover shown until its first picture.
    private static long askedAt;
    private static final long SLOW_NANOS = 15_000_000_000L;

    /**
     * A question from the game bridge, answered in DesktopScreen: extra lines
     * under the detail (a plan's steps), and buttons left to right. The first
     * is the green one; the last means no, and Esc picks it.
     */
    record Ask(String title, String detail, List<String> lines, List<String> options, IntConsumer answer) {}
    private static Ask ask;

    public static boolean alive() {
        return browser != null;
    }

    public static boolean pinned() {
        return Config.get().desktopPinned;
    }

    static void setPinned(boolean pinned) {
        Config c = Config.get();
        c.desktopPinned = pinned;
        c.save();
    }

    static McefBrowser browser() {
        return browser;
    }

    /** Whether the cursor is over the page now, on the panel or on a block screen. */
    static boolean inUse() {
        return Minecraft.getInstance().gui.screen() instanceof PageScreen;
    }

    /** Gives the player the cursor over the page, where the page is now. */
    static void show() {
        Minecraft.getInstance().gui.setScreen(Walls.on() ? new WallScreen() : new DesktopScreen());
    }

    /** Whether a deposit's screenshot is being taken, so nothing of SSC may be in view. */
    static boolean hidden() {
        return hidden;
    }

    /** Opens the page at {@code url} (or keeps the open one) and shows it with the cursor. Render thread. */
    static void open(String url) {
        Minecraft mc = Minecraft.getInstance();
        if (browser == null) {
            int[] size = Walls.on() ? new int[]{wallPage(Walls.wall()).width(), wallPage(Walls.wall()).height()} : panelSize(mc);
            Bridge.newPage();
            router = Mcef.addQueryHandler(new Bridge());
            Mcef.onPageLoaded(() -> { if (browser != null) WebPage.closeAll(); }, () -> { if (browser != null) zoom(); });
            browser = Mcef.createBrowser(url, size[0], size[1]);
            browser.setFocus(true);
            askedAt = System.nanoTime();
        }
        if (Walls.on()) {
            Walls.opened();
            return;
        }
        // The screen this one replaces would close the page as it goes (Refresh on a page that never loaded).
        if (inUse()) keepOpen = true;
        show();
    }

    private static int[] panelSize(Minecraft mc) {
        int[] r = rect(mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
        double scale = scale();
        return new int[]{Math.max(1, (int) Math.round(r[2] * scale)), Math.max(1, (int) Math.round((r[3] - BAR) * scale))};
    }

    /** Frames a second: full while the player uses the desktop, 1 while it only sits pinned on screen. */
    static final int ACTIVE_FPS = 30, IDLE_FPS = 1;
    private static int fps = ACTIVE_FPS;

    static void rate(int wanted) {
        if (browser == null || wanted == fps) return;
        fps = wanted;
        browser.setWindowlessFrameRate(wanted);
        WebPage.rate(wanted);
    }

    /** Closes the page. Render thread. */
    public static void close() {
        answer(false);
        if (router != null) {
            Mcef.removeQueryHandler(router);
            router = null;
        }
        if (browser != null) {
            WebPage.closeAll();
            browser.close();
            browser = null;
        }
        fps = ACTIVE_FPS;
    }

    static double scale() {
        Minecraft mc = Minecraft.getInstance();
        return (double) mc.getWindow().getWidth() / mc.getWindow().getGuiScaledWidth();
    }

    /** The panel, title bar included, in GUI pixels: x, y, width, height. */
    static int[] rect(int width, int height) {
        float[] r = Config.get().desktopRect;
        // Each open: centred, 3/4 of the screen. A pinned desktop stays where it was put.
        if (!pinned() || r == null || r.length != 4) r = new float[]{0.125f, 0.125f, 0.75f, 0.75f};
        int w = Math.min(width, Math.max(MIN_W, Math.round(r[2] * width)));
        int h = Math.min(height, Math.max(MIN_H, Math.round(r[3] * height)));
        int x = Math.max(0, Math.min(Math.round(r[0] * width), width - w));
        int y = Math.max(0, Math.min(Math.round(r[1] * height), height - h));
        return new int[]{x, y, w, h};
    }

    static void saveRect(int x, int y, int w, int h, int width, int height) {
        Config c = Config.get();
        c.desktopRect = new float[]{(float) x / width, (float) y / height, (float) w / width, (float) h / height};
        c.save();
    }

    // Personalization's resolution: the page is drawn with fewer pixels and zoomed
    // out to match, so the layout stays and only sharpness drops. Chromium zooms to 25% at most.
    public static final int[] RESOLUTIONS = {360, 480, 720, 1080};
    private static double factor = 1;
    private static int lastW, lastH;

    /** Page pixels per GUI pixel. */
    static double pageScale() {
        return scale() * factor;
    }

    static void resizePage(int w, int h) {
        lastW = w;
        lastH = h;
        if (browser == null) return;
        browser.texture().smooth(false);
        WebPage.smooth(false);
        double s = scale();
        double full = (h - BAR) * s;
        factor = Math.max(0.25, Math.min(1, Config.get().desktopResolution / full));
        browser.resize(Math.max(1, (int) Math.round(w * s * factor)), Math.max(1, (int) Math.round(full * factor)));
        zoom();
    }

    /** A block screen's page, drawn at the player's resolution. */
    static Wall.Page wallPage(Wall wall) {
        return wall.page(Config.get().desktopResolution);
    }

    /** Lays the page out for a block screen. */
    static void resizeForWall(Wall wall) {
        Wall.Page page = wallPage(wall);
        factor = page.factor();
        if (browser == null) return;
        browser.resize(page.width(), page.height());
        browser.texture().smooth(true);
        WebPage.smooth(true);
        zoom();
    }

    /** Holds the page's picture still while nobody uses the block screen it is on. */
    static void freeze(boolean on) {
        if (browser == null) return;
        browser.freeze(on);
        WebPage.freeze(on);
        rate(on ? IDLE_FPS : ACTIVE_FPS);
    }

    /** After Personalization changes the resolution. Render thread. */
    public static void resolutionChanged() {
        if (Walls.on()) resizeForWall(Walls.wall());
        else if (lastW > 0) resizePage(lastW, lastH);
    }

    private static void zoom() {
        zoom(browser);
        WebPage.zoom();
    }

    static void zoom(McefBrowser page) {
        // CEF zoom levels: 1.2 to the power of the level.
        page.setZoomLevel(Math.log(factor) / Math.log(1.2));
    }

    /** Title bar and page. Shared by the HUD and DesktopScreen. */
    static void draw(GuiGraphicsExtractor c, int x, int y, int w, int h, boolean interactive) {
        Sk.round(c, 5, x, y, w, BAR + 4, Sk.BAR);
        Sk.logo(c, x + 3, y + 2, 8);
        Sk.text(c, Sk.t("SSC", Sk.SMALL_BOLD), x + 14, y, BAR, Sk.TEXT);
        if (interactive) {
            var pin = Sk.t(pinned() ? "Unpin" : "Pin", Sk.SMALL_BOLD);
            Sk.text(c, pin, x + w - 6 - Sk.width(pin), y, BAR, pinned() ? Sk.ACCENT : Sk.MUTED);
            var refresh = Sk.t("Refresh", Sk.SMALL_BOLD);
            Sk.text(c, refresh, refreshSpan(x, w)[0] + 3, y, BAR, Sk.MUTED);
        } else {
            // Pinned while playing: say how to use it.
            var hint = Sk.t("Press " + gg.ssc.SscClient.keyName() + " to use", Sk.SMALL);
            Sk.text(c, hint, x + w - 6 - Sk.width(hint), y, BAR, Sk.MUTED);
        }
        if (!drawn()) {
            drawCover(c, x, y + BAR, w, h - BAR, interactive);
            return;
        }
        WebPage.draw(c, x, y + BAR, w, h - BAR);
        McefTexture t = browser.texture();
        c.blit(RenderPipelines.GUI_TEXTURED, t.id(), x, y + BAR, 0f, 0f, w, h - BAR,
                t.width(), t.height(), t.width(), t.height());
    }

    /** Whether the page has a picture. Chromium draws nothing until the site's first answer arrives. */
    static boolean drawn() {
        return browser != null && browser.texture().ready();
    }

    /** Fills the page's place until its first picture, so the panel is never see-through. */
    private static void drawCover(GuiGraphicsExtractor c, int x, int y, int w, int h, boolean interactive) {
        c.fill(x, y, x + w, y + h, Sk.WINDOW);
        boolean slow = slow();
        var title = Sk.t(slow ? "SSC is taking too long to load" : "Loading SSC", Sk.BOLD);
        int top = y + h / 2 - 11;
        Sk.text(c, title, x + (w - Sk.width(title)) / 2, top, 11, Sk.TEXT);
        if (!slow || !interactive) return;
        var hint = Sk.t("Press Refresh to try again", Sk.SMALL);
        Sk.text(c, hint, x + (w - Sk.width(hint)) / 2, top + 13, 9, Sk.MUTED);
    }

    /** Whether the page has been asked for so long that something is wrong. */
    static boolean slow() {
        return System.nanoTime() - askedAt > SLOW_NANOS;
    }

    /** Asks the page to fetch its data again (chests scanned, money moved in game), keeping open windows. */
    public static void refreshPage() {
        // The zoom set before the first page load does not stick; set it again here.
        if (browser != null) zoom();
        if (browser != null)
            browser.executeJavaScript("window.dispatchEvent(new Event('ssc-refresh'))", browser.getURL(), 0);
    }

    /** The title bar's Refresh: loads the page again from the server, so a new website build shows. Open windows close. */
    static void reloadPage() {
        if (browser == null) return;
        if (drawn()) {
            browser.reloadIgnoreCache();
            return;
        }
        // Nothing arrived yet, so there is no page to reload, and its sign-in code may have run out: start over.
        close();
        askedAt = System.nanoTime();
        Chromium.openDesktop();
    }

    /** Where the title bar's Refresh sits, left of Pin, for clicks: x from, x to. */
    static int[] refreshSpan(int x, int w) {
        int pin = pinSpan(x, w)[0];
        int tw = Sk.width(Sk.t("Refresh", Sk.SMALL_BOLD));
        return new int[]{pin - 10 - tw - 3, pin - 7};
    }

    /** Where the title bar's Pin or Unpin sits, for clicks: x from, x to. */
    static int[] pinSpan(int x, int w) {
        int tw = Sk.width(Sk.t(pinned() ? "Unpin" : "Pin", Sk.SMALL_BOLD));
        return new int[]{x + w - 6 - tw - 3, x + w - 3};
    }

    /** HudElementRegistry: the pinned desktop while the player plays. */
    public static void hud(GuiGraphicsExtractor c, DeltaTracker tick) {
        if (browser != null || Watch.open()) Mcef.pump();
        if (browser == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (hidden || !pinned() || Walls.on() || inUse()) return;
        int[] r = rect(c.guiWidth(), c.guiHeight());
        draw(c, r[0], r[1], r[2], r[3], false);
    }

    /** END_CLIENT_TICK: keeps Chromium's work moving while the HUD is hidden (F1). */
    public static void tick(Minecraft mc) {
        if (browser != null || Watch.open()) Mcef.pump();
        if (browser != null) WebPage.tick();
    }

    /** Clears the desktop off the screen for a deposit's screenshot, keeping the page. */
    public static void hideForProof() {
        hidden = true;
        Minecraft mc = Minecraft.getInstance();
        if (inUse()) {
            keepOpen = true;
            mc.gui.setScreen(null);
        }
    }

    /** Gives the game back to the player (Register mode), keeping the page; the cursor key or SSC key brings it back. */
    public static void stepAside() {
        Minecraft mc = Minecraft.getInstance();
        if (inUse()) {
            keepOpen = true;
            mc.gui.setScreen(null);
        }
    }

    /** Brings the desktop back after a screenshot. */
    public static void reshow() {
        if (!hidden) return;
        hidden = false;
        if (browser != null) show();
    }

    // ---------- bridge questions ----------

    static Ask pendingAsk() {
        return ask;
    }

    /** Asks the player over the page, opening the cursor layer if it is not open. One at a time. */
    static void ask(String title, String detail, Consumer<Boolean> answer) {
        ask(title, detail, List.of(), List.of("Allow", "Deny"), i -> answer.accept(i == 0));
    }

    /** A question with its own buttons; {@code answer} gets the index picked, the last one when another question is open. */
    static void ask(String title, String detail, List<String> lines, List<String> options, IntConsumer answer) {
        if (ask != null) {
            answer.accept(options.size() - 1);
            return;
        }
        ask = new Ask(title, detail, List.copyOf(lines), List.copyOf(options), answer);
        if (!inUse()) show();
    }

    static void answer(boolean yes) {
        Ask a = ask;
        if (a != null) answer(yes ? 0 : a.options().size() - 1);
    }

    static void answer(int option) {
        Ask a = ask;
        ask = null;
        if (a != null) a.answer().accept(option);
        // An app acting in the world keeps its turn after a question.
        if (ask == null && AppActions.acting() != null) stepAside();
    }
}
