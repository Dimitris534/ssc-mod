package gg.ssc.desktop;

import com.mojang.blaze3d.platform.InputConstants;
import gg.ssc.ui.Sk;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * The cursor layer over the in-game desktop (ADR-0043). The page itself lives
 * in Desktop. Here the player uses it: drag the title bar to move the panel,
 * the bottom-right grip to resize it, double-click the bar to fill the screen,
 * and Pin to keep it on screen while playing. Esc leaves: a pinned desktop
 * stays on the HUD, an unpinned one closes.
 */
public final class DesktopScreen extends PageScreen {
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
    public void extractRenderState(GuiGraphicsExtractor c, int mx, int my, float delta) {
        Desktop.draw(c, px, py, pw, ph, true);
        int gx = px + pw - GRIP, gy = py + ph - GRIP;
        boolean hot = drag == Drag.RESIZE || inGrip(mx, my);
        c.fill(gx + 4, gy + 6, gx + 7, gy + 7, hot ? Sk.TEXT : Sk.MUTED);
        c.fill(gx + 6, gy + 4, gx + 7, gy + 7, hot ? Sk.TEXT : Sk.MUTED);
        drawAsk(c, mx, my);
    }

    @Override
    protected void left(boolean keep) {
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

    // ---------- input ----------

    @Override
    protected int[] page(double x, double y, boolean anywhere) {
        if (!anywhere && !inPage(x, y)) return null;
        return new int[]{(int) ((x - px) * Desktop.pageScale()), (int) ((y - py - BAR) * Desktop.pageScale())};
    }

    @Override
    public void mouseMoved(double x, double y) {
        if (Desktop.pendingAsk() != null || drag != Drag.NONE) return;
        boolean[] e = edges(x, y);
        if (any(e) || inBar(x, y)) {
            cursorFor(e);
            return;
        }
        super.mouseMoved(x, y);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubled) {
        if (Desktop.pendingAsk() != null) return super.mouseClicked(e, doubled);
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
                Desktop.reloadPage();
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
        return super.mouseClicked(e, doubled);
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
        return super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        if (drag != Drag.NONE) {
            if (drag == Drag.RESIZE) Desktop.resizePage(pw, ph);
            setDragging(false);
            drag = Drag.NONE;
            Desktop.saveRect(px, py, pw, ph, width, height);
            return true;
        }
        return super.mouseReleased(e);
    }
}
