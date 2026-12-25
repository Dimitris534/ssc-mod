package gg.ssc.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Lays out one screen's body top to bottom, as mod/ui-preview's renderBody: the same
 * calls run once to measure and once to draw, so the panel is exactly as tall as
 * its content. Draw mode records what can be clicked, and which parts the arrow
 * keys move between (the first is selected, as the design doc's menus are).
 */
public final class Ui {
    static final int GAP = 4;

    record Hit(int x, int y, int w, int h, Runnable action, boolean focusable) {}

    final GuiGraphicsExtractor c;
    final int x, w, mx, my;
    final int focus;
    int y;
    private boolean first = true;
    final List<Hit> hits = new ArrayList<>();
    int focusables;

    /** c is null when measuring. */
    Ui(GuiGraphicsExtractor c, int x, int y, int w, int mx, int my, int focus) {
        this.c = c;
        this.x = x;
        this.y = y;
        this.w = w;
        this.mx = mx;
        this.my = my;
        this.focus = focus;
    }

    boolean drawing() { return c != null; }

    private int next(int h) {
        if (!first) y += GAP;
        first = false;
        int top = y;
        y += h;
        return top;
    }

    /** Registers a clickable area; returns whether it is hovered or keyboard-selected. */
    boolean hit(int hx, int hy, int hw, int hh, Runnable action, boolean focusable) {
        boolean selected = focusable && focusables++ == focus;
        hits.add(new Hit(hx, hy, hw, hh, action, focusable));
        boolean hover = mx >= hx && mx < hx + hw && my >= hy && my < hy + hh;
        return hover || selected;
    }

    static Font font() {
        return Minecraft.getInstance().font;
    }

    // ---------- text ----------

    public void title(String s) {
        int top = next(13);
        if (drawing()) Sk.text(c, Sk.t(s, Sk.TITLE), x, top, 13, Sk.TEXT);
    }

    /** Muted small text, wrapped to the width. */
    public void sub(String s) {
        wrapped(Sk.t(s, Sk.SMALL), 9, Sk.MUTED);
    }

    private void wrapped(Component t, int lineH, int color) {
        List<FormattedCharSequence> lines = font().split(t, w);
        int top = next(lines.size() * lineH);
        if (!drawing()) return;
        for (int i = 0; i < lines.size(); i++)
            c.text(font(), lines.get(i), x, top + i * lineH + (lineH - font().lineHeight) / 2 + 1, color, false);
    }

    /** The link code: big, centred. */
    public void big(String s, boolean muted) {
        int top = next(25);
        if (!drawing()) return;
        Component t = Sk.t(s, Sk.BIG);
        Sk.text(c, t, x + (w - Sk.width(t)) / 2, top, 25, muted ? Sk.MUTED : Sk.TEXT);
    }

    /** A keycap with the player's SSC key, centred: the raised face set into a darker base. */
    public void keycap(String key) {
        int size = 22;
        int top = next(size);
        if (!drawing()) return;
        int kx = x + (w - size) / 2;
        Sk.round(c, 5, kx, top, size, size, Sk.BAR);
        Sk.round(c, 5, kx + 2, top + 1, size - 4, size - 5, Sk.RAISED);
        Component t = Sk.t(key, Sk.BOLD);
        Sk.text(c, t, kx + (size - Sk.width(t)) / 2, top + 1, size - 5, Sk.TEXT);
    }

    // ---------- buttons ----------

    public static final class Btn {
        final String label;
        final Runnable action;

        public Btn(String label, Runnable action) {
            this.label = label;
            this.action = action;
        }
    }

    static int buttonWidth(String label) {
        return Sk.width(Sk.t(label, Sk.BOLD)) + 20;
    }

    void button(Btn b, int bx, int by) {
        int bw = buttonWidth(b.label);
        boolean on = hit(bx, by, bw, 16, b.action, true);
        if (!drawing()) return;
        Sk.round(c, 5, bx, by, bw, 16, on ? Sk.HOVER : Sk.RAISED);
        Sk.text(c, Sk.t(b.label, Sk.BOLD), bx + 10, by, 16, Sk.TEXT);
    }

    /** The buttons, at the right. */
    public void footer(Btn... buttons) {
        int top = next(16);
        int total = 0;
        for (Btn b : buttons) total += buttonWidth(b.label) + GAP;
        int rx = x + w - total + GAP;
        for (Btn b : buttons) {
            button(b, rx, top);
            rx += buttonWidth(b.label) + GAP;
        }
    }

    /** A bar filled with the accent, done from 0 to 1. */
    public void progress(float done) {
        int h = 8;
        int top = next(h);
        if (!drawing()) return;
        Sk.round(c, 4, x, top, w, h, Sk.RAISED);
        int filled = Math.round(w * Math.max(0, Math.min(1, done)));
        // The rounded sprite needs both its corners.
        if (filled > 0) Sk.round(c, 4, x, top, Math.max(h, filled), h, Sk.ACCENT);
    }
}
