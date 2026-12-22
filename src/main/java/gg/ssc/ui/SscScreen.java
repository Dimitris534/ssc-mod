package gg.ssc.ui;

import gg.ssc.Config;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.List;

/**
 * One SSC screen, laid out as the design doc's one screen layout: a title bar (logo,
 * where you are, a close X), Back at the top left below SSC home, the body, and the
 * bottom bar copying the website's taskbar. Arrows move, Enter picks, Esc goes back
 * one level, Back goes up and the X closes. It opens instantly, with no animation,
 * and draws no menu blur (ADR-0023).
 */
public abstract class SscScreen extends Screen {
    private static final int PAD = 8, HEAD = 18, BAR = 25, BACK = 11;
    /** Every SSC screen is one size, so switching apps never resizes the window. */
    private static final int PANEL_W = 380, PANEL_H = 178;

    protected final Screen parent;
    private final String app;
    private final boolean taskbar;
    /** Nothing is selected until an arrow key is pressed. */
    private int focus = -1;
    private List<Ui.Hit> hits = List.of();
    /** A long list's scroll position, and how far it can go; the body's table sets the limit. */
    protected int scroll;
    protected int maxScroll;
    private int focusCount;

    protected SscScreen(String app, Screen parent, boolean taskbar) {
        super(Component.literal(app));
        this.app = app;
        this.parent = parent;
        this.taskbar = taskbar;
    }

    protected abstract void body(Ui ui);

    /** The app the bottom bar lights up; Register counts as Logistics. */
    protected String taskApp() { return app; }

    @Override
    public boolean isPauseScreen() { return false; }

    /** The game dimmed behind the panel, without the menu blur. */
    @Override
    public void extractBackground(GuiGraphicsExtractor c, int mouseX, int mouseY, float delta) {
        c.fill(0, 0, width, height, Sk.DIM);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor c, int mx, int my, float delta) {
        int panelW = PANEL_W;
        int innerW = panelW - 2 * PAD;
        Ui measure = new Ui(null, 0, 0, innerW, mx, my, -1);
        body(measure);
        int backH = parent != null ? BACK + 2 : 0;
        // Content taller than the fixed size still fits; tables scroll, so that stays rare.
        int panelH = Math.max(PANEL_H, HEAD + 6 + backH + measure.y + (taskbar ? Ui.GAP + BAR : PAD));
        int px = (width - panelW) / 2, py = (height - panelH) / 2;

        Sk.round(c, 8, px, py, panelW, panelH, Sk.WINDOW);
        // Title bar: the bar surface across the top, square at its foot.
        Sk.round(c, 8, px, py, panelW, HEAD, Sk.BAR);
        c.fill(px, py + 8, px + panelW, py + HEAD, Sk.BAR);
        Sk.logo(c, px + 6, py + 3, 12);
        Sk.text(c, Sk.t(app, Sk.BOLD), px + 22, py, HEAD, Sk.TEXT);

        Ui ui = new Ui(c, px + PAD, py + HEAD + 6 + backH, innerW, mx, my, focus);
        int cx = px + panelW - 16, cy = py + 2;
        boolean closeHot = ui.hit(cx, cy, 13, 13, this::onClose, false);
        if (closeHot) Sk.round(c, 3, cx, cy, 13, 13, Sk.DANGER);
        Sk.icon(c, "close", cx + 2, cy + 2, 9, closeHot ? Sk.TEXT : Sk.MUTED);

        if (parent != null) {
            int bx = px + PAD - 1, by = py + HEAD + 6;
            Component back = Sk.t("Back", Sk.SMALL_BOLD);
            int bw = 1 + 9 + 1 + Sk.width(back) + 4;
            boolean hot = ui.hit(bx, by, bw, BACK, this::back, false);
            if (hot) Sk.round(c, 3, bx, by, bw, BACK, Sk.RAISED);
            Sk.icon(c, "chevron_left", bx + 1, by + 2, 9, hot ? Sk.TEXT : Sk.MUTED);
            Sk.text(c, back, bx + 11, by, BACK, hot ? Sk.TEXT : Sk.MUTED);
        }

        body(ui);
        if (taskbar) drawTaskbar(c, ui, px, py + panelH - BAR);
        hits = ui.hits;
        focusCount = ui.focusables;    }

    /** The bottom bar: help at the left, the apps in the middle, Open SSC website at the right. */
    private void drawTaskbar(GuiGraphicsExtractor c, Ui ui, int px, int ty) {
        int panelW = PANEL_W;
        Sk.round(c, 10, px, ty, panelW, BAR, Sk.BAR);
        Sk.round(c, 8, px, ty + BAR - 16, panelW, 16, Sk.BAR);
        int hx = px + 6, hy = ty + 2;
        boolean helpHot = ui.hit(hx, hy, 20, 20, () -> open(webRoot() + "/guide/mod"), false);
        Sk.round(c, 6, hx, hy - (helpHot ? 1 : 0), 20, 20, Sk.RAISED);
        Component q = Sk.t("?", Sk.TITLE);
        Sk.text(c, q, hx + (20 - Sk.width(q)) / 2, hy - (helpHot ? 1 : 0), 20, Sk.TEXT);

        String[][] apps = {{"Logistics", "box"}, {"Banking", "bank"}, {"Market board", "cart"}};
        String web = "Open SSC website";
        int webX = px + panelW - 6 - Ui.buttonWidth(web);
        int tasksW = apps.length * 20 + (apps.length - 1) * 2;
        // Centred on the panel, or in the room between help and the website button when that's tighter.
        int tx = px + (panelW - tasksW) / 2;
        if (tx + tasksW > webX - 4) tx = (hx + 24 + webX - 4 - tasksW) / 2;
        Component tooltip = null;
        for (String[] a : apps) {
            boolean active = a[0].equals(taskApp());
            String name = a[0];
            boolean hot = ui.hit(tx + 1, ty + 2, 18, 18, () -> Screens.openApp(name, this), false);
            int lift = hot ? -1 : 0;
            Sk.round(c, 6, tx + 1, ty + 2 + lift, 18, 18, active ? Sk.ACCENT : Sk.RAISED);
            Sk.icon(c, a[1], tx + 5, ty + 6 + lift, 10, active ? Sk.ACCENT_TEXT : Sk.TEXT);
            if (active) c.fill(tx + 6, ty + 21, tx + 14, ty + 23, Sk.ACCENT);
            if (hot) tooltip = Sk.t(name, Sk.REG);
            tx += 22;
        }
        ui.button(new Ui.Btn(web, () -> open(webRoot())), webX, ty + 4);
        if (tooltip != null) c.setTooltipForNextFrame(tooltip, ui.mx, ui.my);
    }

    /** The website is served from the same address as the API. */
    static String webRoot() {
        return Config.get().apiUrl.replaceAll("/+$", "");
    }

    static void open(String url) {
        com.mojang.blaze3d.Blaze3D.openUri(java.net.URI.create(url));
    }

    protected void back() {
        if (minecraft != null) minecraft.gui.setScreen(parent);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (maxScroll > 0 && vertical != 0) {
            scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(vertical)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        // 26.3 numbers the left button 1, not GLFW's 0.
        if (click.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            for (int i = hits.size() - 1; i >= 0; i--) {
                Ui.Hit h = hits.get(i);
                if (click.x() >= h.x() && click.x() < h.x() + h.w() && click.y() >= h.y() && click.y() < h.y() + h.h()) {
                    h.action().run();
                    return true;
                }
            }
        }
        return super.mouseClicked(click, doubled);
    }

    /** A screen with a text field takes typed characters here; true when it used one. */
    protected boolean typed(int codepoint) { return false; }

    /** A screen with a text field takes Backspace and Enter here before the arrows do; true when it used the key. */
    protected boolean edit(int key) { return false; }

    /** True on a screen with a text field, so the SSC key types instead of closing. */
    protected boolean takesText() { return false; }

    // 26.3 reads keys through SDL, which sends typed characters only while text input
    // is on. Minecraft turns it on for its own text boxes; screens with a field need it too.
    @Override
    public void added() {
        super.added();
        // added() runs before init(), so the minecraft field may not be set yet.
        if (takesText()) net.minecraft.client.Minecraft.getInstance().textInputManager().startTextInput(this);
    }

    @Override
    public void removed() {
        net.minecraft.client.Minecraft.getInstance().textInputManager().stopTextInput(this);
        super.removed();
    }

    @Override
    public boolean charTyped(CharacterEvent input) {
        if (typed(input.codepoint())) return true;
        return super.charTyped(input);
    }

    @Override
    public boolean keyPressed(KeyEvent input) {
        int key = input.key();
        if (key != InputConstants.KEY_ESCAPE && edit(key)) return true;
        // The SSC key closes SSC the way it opened it, except where it would be typed.
        if (!takesText() && gg.ssc.SscClient.isSscKey(input)) {
            onClose();
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE) {
            if (parent != null) back();
            else onClose();
            return true;
        }
        if (focusCount > 0) {
            if (key == InputConstants.KEY_UP || key == InputConstants.KEY_LEFT) {
                focus = (focus - 1 + focusCount) % focusCount;
                return true;
            }
            if (key == InputConstants.KEY_DOWN || key == InputConstants.KEY_RIGHT || key == InputConstants.KEY_TAB) {
                focus = (focus + 1) % focusCount;
                return true;
            }
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER || key == InputConstants.KEY_SPACE) {
                if (focus < 0) focus = 0;
                int n = 0;
                for (Ui.Hit h : hits) {
                    if (!h.focusable()) continue;
                    if (n++ == focus) {
                        h.action().run();
                        break;
                    }
                }
                return true;
            }
        }
        return super.keyPressed(input);
    }
}
