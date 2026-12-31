package gg.ssc.desktop;

import com.mojang.blaze3d.platform.InputConstants;
import gg.ssc.ui.Sk;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * The cursor over the SSC desktop's page, wherever the page is drawn: on the
 * panel (DesktopScreen) or on a block screen (WallScreen). Passes the mouse and
 * the keyboard to the page, and asks the game bridge's questions over it.
 */
abstract class PageScreen extends Screen {
    // The question's buttons, left edge and width each, as last drawn.
    private int buttonY;
    private int[] buttonXs = new int[0], buttonWs = new int[0];
    private static final int BUTTON_W = 60, BUTTON_H = 16;

    PageScreen() {
        super(Component.literal("SSC"));
    }

    /** The page's pixel under a GUI point, or null when the point is off the page. {@code anywhere}: a drag that left the page still counts. */
    protected abstract int[] page(double x, double y, boolean anywhere);

    /** The cursor went away. {@code keep}: something in the game took over for a moment, so the page stays. */
    protected abstract void left(boolean keep);

    /** The player did something on the page. */
    protected void used() {}

    @Override
    public void added() {
        super.added();
        // 26.3 reads keys through SDL, which sends typed characters only while text
        // input is on; Minecraft turns it on for its own text boxes. The page needs it too.
        Minecraft.getInstance().textInputManager().startTextInput(this);
        // What changed in game while the desktop was away (chests scanned, money moved) shows at once.
        Desktop.refreshPage();
    }

    @Override
    public void removed() {
        Minecraft.getInstance().textInputManager().stopTextInput(this);
        Desktop.answer(false);
        boolean keep = Desktop.keepOpen;
        Desktop.keepOpen = false;
        left(keep);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor c, int mouseX, int mouseY, float delta) {
        // The game stays visible around the page: no blur, no dimming.
    }

    // ---------- bridge questions ----------

    protected final void drawAsk(GuiGraphicsExtractor c, int mx, int my) {
        Desktop.Ask ask = Desktop.pendingAsk();
        if (ask == null) return;
        c.fill(0, 0, width, height, Sk.DIM);
        var title = Sk.t(ask.title(), Sk.BOLD);
        var detail = Sk.t(ask.detail(), Sk.SMALL);
        int n = ask.options().size();
        int[] ws = new int[n];
        int buttons = 0;
        for (int i = 0; i < n; i++) {
            ws[i] = Math.max(BUTTON_W, Sk.width(Sk.t(ask.options().get(i), Sk.BOLD)) + 16);
            buttons += ws[i] + (i > 0 ? 6 : 0);
        }
        int w = Math.max(220, Math.max(Sk.width(title), Sk.width(detail)) + 24);
        for (String line : ask.lines()) w = Math.max(w, Sk.width(Sk.t(line, Sk.SMALL)) + 24);
        w = Math.min(Math.max(w, buttons + 24), width - 16);
        int h = 70 + ask.lines().size() * 11;
        int x = (width - w) / 2;
        int y = (height - h) / 2;
        Sk.round(c, 10, x, y, w, h, Sk.WINDOW);
        Sk.text(c, title, x + 12, y + 10, 11, Sk.TEXT);
        Sk.text(c, detail, x + 12, y + 24, 9, Sk.MUTED);
        for (int i = 0; i < ask.lines().size(); i++)
            Sk.text(c, Sk.t(ask.lines().get(i), Sk.SMALL), x + 12, y + 37 + i * 11, 9, Sk.TEXT);
        buttonY = y + h - BUTTON_H - 10;
        buttonXs = new int[n];
        buttonWs = ws;
        int bx = x + w - 12;
        for (int i = n - 1; i >= 0; i--) {
            bx -= ws[i];
            buttonXs[i] = bx;
            button(c, ask.options().get(i), bx, ws[i], mx, my, i == 0 ? Sk.CONFIRM : Sk.RAISED);
            bx -= 6;
        }
    }

    private void button(GuiGraphicsExtractor c, String label, int bx, int bw, int mx, int my, int color) {
        boolean hot = onButton(mx, my, bx, bw);
        Sk.round(c, 5, bx, buttonY, bw, BUTTON_H, hot && color == Sk.RAISED ? Sk.HOVER : color);
        var t = Sk.t(label, Sk.BOLD);
        Sk.text(c, t, bx + (bw - Sk.width(t)) / 2, buttonY, BUTTON_H, Sk.TEXT);
    }

    private boolean onButton(double mx, double my, int bx, int bw) {
        return mx >= bx && mx < bx + bw && my >= buttonY && my < buttonY + BUTTON_H;
    }

    // ---------- input ----------

    @Override
    public void mouseMoved(double x, double y) {
        if (Desktop.pendingAsk() != null) return;
        used();
        var b = Desktop.browser();
        int[] at = page(x, y, false);
        if (b != null && at != null) WebPage.move(at[0], at[1]);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubled) {
        used();
        if (Desktop.pendingAsk() != null) {
            for (int i = 0; i < buttonXs.length; i++)
                if (onButton(e.x(), e.y(), buttonXs[i], buttonWs[i])) {
                    Desktop.answer(i);
                    break;
                }
            return true;
        }
        // Without this, 26.3 never calls mouseDragged on this screen.
        setDragging(true);
        var b = Desktop.browser();
        int[] at = page(e.x(), e.y(), false);
        if (b != null && at != null) WebPage.press(at[0], at[1], e.button());
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        used();
        var b = Desktop.browser();
        int[] at = page(e.x(), e.y(), true);
        if (Desktop.pendingAsk() == null && b != null && at != null) WebPage.move(at[0], at[1]);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        setDragging(false);
        var b = Desktop.browser();
        int[] at = page(e.x(), e.y(), true);
        if (Desktop.pendingAsk() == null && b != null && at != null) WebPage.release(at[0], at[1], e.button());
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        used();
        var b = Desktop.browser();
        int[] at = page(x, y, false);
        if (Desktop.pendingAsk() == null && b != null && at != null) WebPage.wheel(at[0], at[1], vertical);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        used();
        if (e.key() == InputConstants.KEY_ESCAPE) {
            // Esc answers no to a question first, and leaves the desktop after.
            if (Desktop.pendingAsk() != null) Desktop.answer(false);
            else onClose();
            return true;
        }
        var b = Desktop.browser();
        if (Desktop.pendingAsk() == null && b != null) WebPage.keys().sendKeyPress(e.key(), e.modifiers());
        return true;
    }

    @Override
    public boolean keyReleased(KeyEvent e) {
        var b = Desktop.browser();
        if (Desktop.pendingAsk() == null && b != null) WebPage.keys().sendKeyRelease(e.key(), e.modifiers());
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        var b = Desktop.browser();
        if (Desktop.pendingAsk() == null && b != null) WebPage.keys().sendKeyTyped(e.codepoint(), 0);
        return true;
    }
}
