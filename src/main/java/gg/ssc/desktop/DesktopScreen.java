package gg.ssc.desktop;

import com.mojang.blaze3d.platform.InputConstants;
import gg.ssc.ui.Sk;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * The cursor layer over the in-game desktop (ADR-0043). The page itself lives
 * in Desktop. Here the player uses it: drag the title bar to move the panel,
 * the bottom-right grip to resize it, double-click the bar to fill the screen,
 * and Pin to keep it on screen while playing. Esc leaves: a pinned desktop
 * stays on the HUD, an unpinned one closes.
 */
public final class DesktopScreen extends Screen {
    private static final int GRIP = 8;
    private static final int EDGE = 4;      // how far in from an edge a resize can start
    private static final int SNAP = 6;
    private static final int BAR = Desktop.BAR;

    // The panel, title bar included, in GUI pixels.
    private int px, py, pw, ph;
    private enum Drag { NONE, MOVE, RESIZE }
    private Drag drag = Drag.NONE;
    private double grabX, grabY;
    // Which edges a resize moves, and the panel when it started.
    private boolean dl, dr, dt, db;
    private int sx, sy, sw, sh;
    private int[] beforeFull;

    private int buttonY;
    // The question's buttons, left edge and width each, as last drawn.
    private int[] buttonXs = new int[0], buttonWs = new int[0];
    private static final int BUTTON_W = 60, BUTTON_H = 16;

    DesktopScreen() {
        super(Component.literal("SSC"));
    }

    @Override
    protected void init() {
        int[] r = Desktop.rect(width, height);
        px = r[0];
        py = r[1];
        pw = r[2];
        ph = r[3];
        Desktop.resizePage(pw, ph);
        Desktop.rate(Desktop.ACTIVE_FPS);
    }

    @Override
    public void added() {
        super.added();
        // 26.3 reads keys through SDL, which sends typed characters only while text
        // input is on; Minecraft turns it on for its own text boxes. The page needs it too.
        net.minecraft.client.Minecraft.getInstance().textInputManager().startTextInput(this);
        // What changed in game while the desktop was away (chests scanned, money moved) shows at once.
        Desktop.refreshPage();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor c, int mouseX, int mouseY, float delta) {
        // The game stays visible around the panel: no blur, no dimming.
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor c, int mx, int my, float delta) {
        Desktop.draw(c, px, py, pw, ph, true);
        int gx = px + pw - GRIP, gy = py + ph - GRIP;
        boolean hot = drag == Drag.RESIZE || inGrip(mx, my);
        c.fill(gx + 4, gy + 6, gx + 7, gy + 7, hot ? Sk.TEXT : Sk.MUTED);
        c.fill(gx + 6, gy + 4, gx + 7, gy + 7, hot ? Sk.TEXT : Sk.MUTED);
        if (Desktop.pendingAsk() != null) drawAsk(c, mx, my, Desktop.pendingAsk());
    }

    @Override
    public void removed() {
        net.minecraft.client.Minecraft.getInstance().textInputManager().stopTextInput(this);
        Desktop.answer(false);
        boolean keep = Desktop.keepOpen;
        Desktop.keepOpen = false;
        if (!keep && !Desktop.pinned()) Desktop.close();
        else Desktop.rate(Desktop.IDLE_FPS);
    }

    // ---------- the panel ----------

    private void clamp() {
        pw = Math.min(Math.max(pw, Desktop.MIN_W), width);
        ph = Math.min(Math.max(ph, Desktop.MIN_H), height);
        px = Math.max(0, Math.min(px, width - pw));
        py = Math.max(0, Math.min(py, height - ph));
    }

    private boolean full() {
        return px == 0 && py == 0 && pw == width && ph == height;
    }

    private void toggleFull() {
        if (full() && beforeFull != null) {
            px = beforeFull[0];
            py = beforeFull[1];
            pw = beforeFull[2];
            ph = beforeFull[3];
            clamp();
        } else {
            beforeFull = new int[]{px, py, pw, ph};
            px = 0;
            py = 0;
            pw = width;
            ph = height;
        }
        Desktop.resizePage(pw, ph);
        Desktop.saveRect(px, py, pw, ph, width, height);
    }

    private boolean inBar(double x, double y) {
        return x >= px && x < px + pw && y >= py && y < py + BAR;
    }

    private boolean inPin(double x, double y) {
        int[] s = Desktop.pinSpan(px, pw);
        return inBar(x, y) && x >= s[0] && x < s[1];
    }

    private boolean inGrip(double x, double y) {
        return x >= px + pw - GRIP && x < px + pw && y >= py + ph - GRIP && y < py + ph;
    }

    /** Edges under the pointer, for a resize: left, right, top, bottom. */
    private boolean[] edges(double x, double y) {
        if (x < px || x >= px + pw || y < py || y >= py + ph) return new boolean[4];
        boolean grip = inGrip(x, y);
        return new boolean[]{x < px + EDGE, x >= px + pw - EDGE || grip, y < py + 2, y >= py + ph - EDGE || grip};
    }

    private static boolean any(boolean[] e) {
        return e[0] || e[1] || e[2] || e[3];
    }

    private void cursorFor(boolean[] e) {
        var window = minecraft.getWindow();
        boolean h = e[0] || e[1], v = e[2] || e[3];
        if (h && v) window.selectCursor(com.mojang.blaze3d.platform.cursor.CursorTypes.RESIZE_ALL);
        else if (h) window.selectCursor(com.mojang.blaze3d.platform.cursor.CursorTypes.RESIZE_EW);
        else if (v) window.selectCursor(com.mojang.blaze3d.platform.cursor.CursorTypes.RESIZE_NS);
        else window.selectCursor(com.mojang.blaze3d.platform.cursor.CursorTypes.ARROW);
    }

    private boolean inPage(double x, double y) {
        return x >= px && x < px + pw && y >= py + BAR && y < py + ph;
    }

    // ---------- bridge questions ----------

    private void drawAsk(GuiGraphicsExtractor c, int mx, int my, Desktop.Ask ask) {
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

    private int pageX(double guiX) {
        return (int) ((guiX - px) * Desktop.pageScale());
    }

    private int pageY(double guiY) {
        return (int) ((guiY - py - BAR) * Desktop.pageScale());
    }

    @Override
    public void mouseMoved(double x, double y) {
        if (Desktop.pendingAsk() != null || drag != Drag.NONE) return;
        boolean[] e = edges(x, y);
        if (any(e) || inBar(x, y)) {
            cursorFor(e);
            return;
        }
        var b = Desktop.browser();
        if (b != null && inPage(x, y)) b.sendMouseMove(pageX(x), pageY(y));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubled) {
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
        boolean left = e.button() == InputConstants.MOUSE_BUTTON_LEFT;
        if (left && inPin(e.x(), e.y())) {
            Desktop.setPinned(!Desktop.pinned());
            return true;
        }
        if (left && inBar(e.x(), e.y())) {
            int[] r = Desktop.refreshSpan(px, pw);
            if (e.x() >= r[0] && e.x() < r[1]) {
                Desktop.refreshPage();
                return true;
            }
        }
        boolean[] edge = edges(e.x(), e.y());
        if (left && any(edge)) {
            drag = Drag.RESIZE;
            dl = edge[0];
            dr = edge[1];
            dt = edge[2];
            db = edge[3];
            grabX = e.x();
            grabY = e.y();
            sx = px;
            sy = py;
            sw = pw;
            sh = ph;
            return true;
        }
        if (left && inBar(e.x(), e.y())) {
            if (doubled) {
                toggleFull();
                return true;
            }
            drag = Drag.MOVE;
            grabX = e.x() - px;
            grabY = e.y() - py;
            return true;
        }
        var b = Desktop.browser();
        if (b != null && inPage(e.x(), e.y())) b.sendMousePress(pageX(e.x()), pageY(e.y()), e.button());
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (drag == Drag.MOVE) {
            if (full()) {
                // Dragging a full-screen panel restores it under the pointer, as windows do.
                double share = grabX / pw;
                pw = beforeFull != null ? beforeFull[2] : Math.round(width * 0.7f);
                ph = beforeFull != null ? beforeFull[3] : Math.round(height * 0.8f);
                grabX = share * pw;
                Desktop.resizePage(pw, ph);
            }
            px = (int) Math.round(e.x() - grabX);
            py = (int) Math.round(e.y() - grabY);
            clamp();
            if (px < SNAP) px = 0;
            if (py < SNAP) py = 0;
            if (width - (px + pw) < SNAP) px = width - pw;
            if (height - (py + ph) < SNAP) py = height - ph;
            return true;
        }
        if (drag == Drag.RESIZE) {
            int mx = (int) Math.round(e.x() - grabX);
            int my = (int) Math.round(e.y() - grabY);
            int left = sx, top = sy, right = sx + sw, bottom = sy + sh;
            if (dl) left = Math.max(0, Math.min(sx + mx, right - Desktop.MIN_W));
            if (dr) right = Math.min(width, Math.max(right + mx, left + Desktop.MIN_W));
            if (dt) top = Math.max(0, Math.min(sy + my, bottom - Desktop.MIN_H));
            if (db) bottom = Math.min(height, Math.max(bottom + my, top + Desktop.MIN_H));
            if (left < SNAP) left = 0;
            if (top < SNAP) top = 0;
            if (width - right < SNAP) right = width;
            if (height - bottom < SNAP) bottom = height;
            px = left;
            py = top;
            pw = right - left;
            ph = bottom - top;
            return true;
        }
        var b = Desktop.browser();
        if (Desktop.pendingAsk() == null && b != null) b.sendMouseMove(pageX(e.x()), pageY(e.y()));
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        setDragging(false);
        if (drag != Drag.NONE) {
            if (drag == Drag.RESIZE) Desktop.resizePage(pw, ph);
            drag = Drag.NONE;
            Desktop.saveRect(px, py, pw, ph, width, height);
            return true;
        }
        var b = Desktop.browser();
        if (Desktop.pendingAsk() == null && b != null) b.sendMouseRelease(pageX(e.x()), pageY(e.y()), e.button());
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        var b = Desktop.browser();
        if (Desktop.pendingAsk() == null && b != null && inPage(x, y)) b.sendMouseWheel(pageX(x), pageY(y), vertical, 0);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (e.key() == InputConstants.KEY_ESCAPE) {
            // Esc answers no to a question first, and leaves the desktop after.
            if (Desktop.pendingAsk() != null) Desktop.answer(false);
            else onClose();
            return true;
        }
        var b = Desktop.browser();
        if (Desktop.pendingAsk() == null && b != null) b.sendKeyPress(e.key(), e.modifiers());
        return true;
    }

    @Override
    public boolean keyReleased(KeyEvent e) {
        var b = Desktop.browser();
        if (Desktop.pendingAsk() == null && b != null) b.sendKeyRelease(e.key(), e.modifiers());
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        var b = Desktop.browser();
        if (Desktop.pendingAsk() == null && b != null) b.sendKeyTyped(e.codepoint(), 0);
        return true;
    }
}
