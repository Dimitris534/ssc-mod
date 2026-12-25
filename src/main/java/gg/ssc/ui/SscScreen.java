package gg.ssc.ui;

import gg.ssc.Config;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.List;

/**
 * One SSC screen: a title bar (logo, title, a close X) over the body. Arrows move,
 * Enter picks, Esc and the X close. It opens instantly, with no animation, and draws
 * no menu blur (ADR-0023).
 */
public abstract class SscScreen extends Screen {
    private static final int PAD = 8, HEAD = 18, PANEL_W = 300;

    /** Nothing is selected until an arrow key is pressed. */
    private int focus = -1;
    private List<Ui.Hit> hits = List.of();
    private int focusCount;

    protected SscScreen(String title) {
        super(Component.literal(title));
    }

    protected abstract void body(Ui ui);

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
        int panelH = HEAD + 6 + measure.y + PAD;
        int px = (width - panelW) / 2, py = (height - panelH) / 2;

        Sk.round(c, 8, px, py, panelW, panelH, Sk.WINDOW);
        // Title bar: the bar surface across the top, square at its foot.
        Sk.round(c, 8, px, py, panelW, HEAD, Sk.BAR);
        c.fill(px, py + 8, px + panelW, py + HEAD, Sk.BAR);
        Sk.logo(c, px + 6, py + 3, 12);
        Sk.text(c, title.copy().setStyle(Sk.BOLD), px + 22, py, HEAD, Sk.TEXT);

        Ui ui = new Ui(c, px + PAD, py + HEAD + 6, innerW, mx, my, focus);
        int cx = px + panelW - 16, cy = py + 2;
        boolean closeHot = ui.hit(cx, cy, 13, 13, this::onClose, false);
        if (closeHot) Sk.round(c, 3, cx, cy, 13, 13, Sk.DANGER);
        Sk.icon(c, "close", cx + 2, cy + 2, 9, closeHot ? Sk.TEXT : Sk.MUTED);

        body(ui);
        hits = ui.hits;
        focusCount = ui.focusables;
    }

    /** The website is served from the same address as the API. */
    static String webRoot() {
        return Config.get().apiUrl.replaceAll("/+$", "");
    }

    static void openUrl(String url) {
        com.mojang.blaze3d.Blaze3D.openUri(java.net.URI.create(url));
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

    @Override
    public boolean keyPressed(KeyEvent input) {
        int key = input.key();
        // The SSC key closes SSC the way it opened it.
        if (gg.ssc.SscClient.isSscKey(input)) {
            onClose();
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
