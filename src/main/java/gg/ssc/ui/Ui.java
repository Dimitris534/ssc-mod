package gg.ssc.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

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
        boolean left, confirm, disabled;

        public Btn(String label, Runnable action) {
            this.label = label;
            this.action = action;
        }

        public Btn left() { left = true; return this; }
        public Btn confirm() { confirm = true; return this; }
        public Btn disabled(boolean d) { disabled = d; return this; }
    }

    static int buttonWidth(String label) {
        return Sk.width(Sk.t(label, Sk.BOLD)) + 20;
    }

    void button(Btn b, int bx, int by) {
        int bw = buttonWidth(b.label);
        boolean on = !b.disabled && hit(bx, by, bw, 16, b.action, true);
        if (!drawing()) return;
        int bg = b.confirm ? Sk.CONFIRM : Sk.RAISED;
        if (on) bg = b.confirm ? 0xFF2B8C5D : Sk.HOVER;
        if (b.disabled) bg = (bg & 0x00FFFFFF) | 0x73000000;
        Sk.round(c, 5, bx, by, bw, 16, bg);
        Sk.text(c, Sk.t(b.label, Sk.BOLD), bx + 10, by, 16, b.disabled ? Sk.MUTED : Sk.TEXT);
    }

    /** One button, left-aligned (Start registering above a table). */
    public void action(Btn b) {
        int top = next(16);
        button(b, x, top);
    }

    /** The footer: left buttons at the left, the rest at the right. */
    public void footer(Btn... buttons) {
        int top = next(16);
        int lx = x;
        for (Btn b : buttons) {
            if (!b.left) continue;
            button(b, lx, top);
            lx += buttonWidth(b.label) + GAP;
        }
        int total = 0;
        for (Btn b : buttons) if (!b.left) total += buttonWidth(b.label) + GAP;
        int rx = x + w - total + GAP;
        for (Btn b : buttons) {
            if (b.left) continue;
            button(b, rx, top);
            rx += buttonWidth(b.label) + GAP;
        }
    }

    /** A few options as pills, the picked one in the accent (the website's Choice). */
    public void pills(List<String> options, String value, java.util.function.Consumer<String> pick) {
        int h = 12;
        int top = next(h);
        int px = x;
        for (String o : options) {
            Component t = Sk.t(o, Sk.SMALL_BOLD);
            int pw = Sk.width(t) + 16;
            boolean sel = o.equals(value);
            boolean hot = hit(px, top, pw, h, () -> pick.accept(o), true);
            if (drawing()) {
                Sk.round(c, 6, px, top, pw, h, sel ? Sk.ACCENT : hot ? Sk.HOVER : Sk.RAISED);
                Sk.text(c, t, px + 8, top, h, sel ? Sk.ACCENT_TEXT : hot ? Sk.TEXT : Sk.MUTED);
            }
            px += pw + 2;
        }
    }

    /**
     * A text field that always has the keyboard (a screen has one at most): a small
     * label, then the value on the bar surface with a caret, or a muted placeholder.
     */
    public void field(String label, String value, String placeholder) {
        Component l = Sk.t(label, Sk.SMALL_BOLD);
        int top = next(9 + 2 + 16);
        if (!drawing()) return;
        Sk.text(c, l, x, top, 9, Sk.MUTED);
        int fy = top + 11;
        Sk.round(c, 5, x, fy, w, 16, Sk.BAR);
        Sk.round(c, 5, x, fy + 15, w, 1, Sk.ACCENT);
        boolean empty = value.isEmpty();
        Component t = Sk.t(empty ? placeholder : value, Sk.REG);
        // The caret sits before a placeholder and after typed text.
        Sk.text(c, t, x + (empty ? 9 : 6), fy, 16, empty ? Sk.MUTED : Sk.TEXT);
        if (net.minecraft.util.Util.getMillis() / 500 % 2 == 0) {
            int cx = empty ? x + 6 : x + 6 + Sk.width(t) + 1;
            c.fill(cx, fy + 4, cx + 1, fy + 12, Sk.TEXT);
        }
    }

    /** One line saying what went wrong, in the danger colour. */
    public void error(String s) {
        wrapped(Sk.t(s, Sk.SMALL), 9, Sk.DANGER);
    }

    // ---------- rows ----------

    /** A list of rows to pick from, on the bar surface: label, a muted note, a chevron. */
    public void picks(List<String> labels, List<String> notes, int selected, IntConsumer pick) {
        int rowH = 16;
        int top = next(labels.size() * rowH);
        if (drawing()) Sk.round(c, 5, x, top, w, labels.size() * rowH, Sk.BAR);
        for (int i = 0; i < labels.size(); i++) {
            int ry = top + i * rowH;
            int index = i;
            boolean hot = hit(x, ry, w, rowH, () -> pick.accept(index), true);
            if (!drawing()) continue;
            boolean sel = i == selected;
            if (sel || hot) Sk.round(c, 5, x, ry, w, rowH, sel ? Sk.ACCENT : Sk.RAISED);
            int fg = sel ? Sk.ACCENT_TEXT : Sk.TEXT;
            Component label = Sk.t(labels.get(i), Sk.BOLD);
            Sk.text(c, label, x + 4, ry, rowH, fg);
            String note = notes == null ? null : notes.get(i);
            if (note != null && !note.isEmpty())
                Sk.text(c, Sk.t(note, Sk.SMALL), x + 4 + Sk.width(label) + 6, ry, rowH, sel ? Sk.ACCENT_TEXT : Sk.MUTED);
            Sk.icon(c, "chevron_right", x + w - 13, ry + 3, 10, sel ? Sk.ACCENT_TEXT : Sk.MUTED);
        }
    }

    /** One muted line on a card, as the website's Empty. */
    public void empty(String s) {
        List<FormattedCharSequence> lines = font().split(Sk.t(s, Sk.SMALL), w - 12);
        int h = 12 + lines.size() * 9;
        int top = next(h);
        if (!drawing()) return;
        Sk.round(c, 5, x, top, w, h, Sk.BAR);
        for (int i = 0; i < lines.size(); i++)
            c.text(font(), lines.get(i), x + 6, top + 5 + i * 9, Sk.MUTED, false);
    }

    /**
     * A cell of a table row: its text, an optional chip after it, an optional click
     * (copy, or a quiet button), and an optional meter (how full, 0 to 100).
     */
    public record Cell(Component text, Component chip, Runnable click, Integer meter, boolean button) {
        public static Cell of(Component t) { return new Cell(t, null, null, null, false); }
        public static Cell chip(Component t, Component chip) { return new Cell(t, chip, null, null, false); }
        public static Cell copy(Component t, Runnable copy) { return new Cell(t, null, copy, null, false); }
        public static Cell meter(int percent) { return meter(percent, false); }
        /** guess: the filler slots aren't counted yet, so the text starts with a ~. */
        public static Cell meter(int percent, boolean guess) { return new Cell(Sk.t((guess ? "~" : "") + percent + "%", Sk.SMALL), null, null, percent, false); }
        public static Cell button(String label, Runnable action) { return new Cell(Sk.t(label, Sk.SMALL_BOLD), null, action, null, true); }

        int width() {
            int w = Sk.width(text);
            if (chip != null) w += Sk.width(chip) + 10;
            if (meter != null) w += 24;
            if (button) w += 12;
            return w;
        }
    }

    public void table(List<String> head, List<List<Cell>> rows) {
        table(head, rows, null, rows.size(), 0);
    }

    /**
     * A website table: a raised header row in small bold muted text, every second row
     * a shade darker, numbers right-aligned by the caller's cell text, columns sized to
     * their content with the first taking the rest. Rows with an action light up and
     * open on click, with a chevron. A long list shows maxRows rows under its header
     * and scrolls with the wheel; returns how far it can scroll.
     */
    public int table(List<String> head, List<List<Cell>> rows, List<Runnable> rowClick, int maxRows, int scroll) {
        return table(head, rows, rowClick, null, null, maxRows, scroll);
    }

    /**
     * As above, with folding: rows in sub are a parent row's children, indented on the
     * raised shade; rows in open are unfolded parents, their chevron turned down. A row
     * whose rowClick entry is null can't be clicked.
     */
    public int table(List<String> head, List<List<Cell>> rows, List<Runnable> rowClick,
                     java.util.Set<Integer> sub, java.util.Set<Integer> open, int maxRows, int scroll) {
        int cols = head.size();
        boolean chevron = rowClick != null;
        int[] colW = new int[cols];
        for (int i = 0; i < cols; i++) colW[i] = head.get(i).isEmpty() ? 0 : Sk.width(Sk.t(head.get(i), Sk.SMALL_BOLD));
        for (List<Cell> r : rows) for (int i = 0; i < cols; i++) colW[i] = Math.max(colW[i], r.get(i).width());
        int fixed = chevron ? 14 : 0;
        for (int i = 1; i < cols; i++) fixed += colW[i];
        colW[0] = Math.max(colW[0], w - 8 - (cols - 1) * 4 - fixed);
        int shown = Math.min(rows.size(), maxRows);
        int maxScroll = Math.max(0, rows.size() - shown);
        scroll = Math.max(0, Math.min(scroll, maxScroll));
        int headH = 12, rowH = 14;
        int top = next(headH + shown * rowH);
        if (drawing()) {
            Sk.round(c, 5, x, top, w, headH + shown * rowH, Sk.BAR);
            Sk.round(c, 5, x, top, w, headH, Sk.RAISED);
            c.fill(x, top + headH - 5, x + w, top + headH, Sk.RAISED);
            int cx = x + 4;
            for (int i = 0; i < cols; i++) {
                Sk.text(c, Sk.t(head.get(i), Sk.SMALL_BOLD), cx, top, headH, Sk.MUTED);
                cx += colW[i] + 4;
            }
        }
        for (int r = 0; r < shown; r++) {
            int row = r + scroll;
            int ry = top + headH + r * rowH;
            boolean clickable = chevron && rowClick.get(row) != null;
            boolean isSub = sub != null && sub.contains(row);
            boolean rowHot = clickable && hit(x, ry, w, rowH, rowClick.get(row), true);
            if (drawing()) {
                if (rowHot || isSub) c.fill(x, ry, x + w, ry + rowH, Sk.RAISED);
                else if (row % 2 == 1) c.fill(x, ry, x + w, ry + rowH, Sk.WINDOW);
            }
            int cx = x + 4 + (isSub ? 6 : 0);
            for (int i = 0; i < cols; i++) {
                Cell cell = rows.get(row).get(i);
                drawCell(cell, cx, ry, rowH, rowHot);
                cx += colW[i] + 4 - (i == 0 && isSub ? 6 : 0);
            }
            if (clickable && drawing()) {
                boolean down = open != null && open.contains(row);
                Sk.icon(c, down ? "chevron" : "chevron_right", x + w - 13, ry + 2, 10, rowHot ? Sk.TEXT : Sk.MUTED);
            }
        }
        // A thin bar shows where a long list is scrolled to.
        if (drawing() && maxScroll > 0) {
            int trackH = shown * rowH - 4;
            int barH = Math.max(6, trackH * shown / rows.size());
            int barY = top + headH + 2 + (trackH - barH) * scroll / maxScroll;
            c.fill(x + w - 3, barY, x + w - 1, barY + barH, Sk.RAISED);
        }
        return maxScroll;
    }

    private void drawCell(Cell cell, int cx, int ry, int rowH, boolean rowHot) {
        int tw = Sk.width(cell.text());
        if (cell.button()) {
            int bw = tw + 12;
            boolean hot = hit(cx, ry + 1, bw, rowH - 2, cell.click(), false);
            if (!drawing()) return;
            if (hot || rowHot) Sk.round(c, 4, cx, ry + 1, bw, rowH - 2, Sk.RAISED);
            Sk.text(c, cell.text(), cx + 6, ry, rowH, hot || rowHot ? Sk.TEXT : Sk.MUTED);
            return;
        }
        boolean copy = cell.click() != null;
        boolean hot = copy && hit(cx, ry, tw, rowH, cell.click(), false);
        if (!drawing()) return;
        int tx = cx;
        if (cell.meter() != null) {
            int p = cell.meter();
            // Empty in the danger colour, under a fifth in the warning colour, the rest neutral.
            int color = p == 0 ? Sk.DANGER : p < 20 ? 0xFFD9C46A : Sk.MUTED;
            Sk.round(c, 3, cx, ry + 6, 20, 4, Sk.RAISED);
            if (p > 0) Sk.round(c, 3, cx, ry + 6, Math.max(4, 20 * p / 100), 4, color);
            tx = cx + 24;
        }
        Sk.text(c, cell.text(), tx, ry, rowH, copy && !hot ? Sk.MUTED : Sk.TEXT);
        // Copy-on-click text is underlined, as on the website.
        if (copy) c.fill(tx, ry + rowH - 3, tx + tw, ry + rowH - 2, hot ? Sk.TEXT : Sk.RAISED);
        if (cell.chip() != null) {
            int chipX = tx + tw + 4;
            int chipW = Sk.width(cell.chip()) + 6;
            Sk.round(c, 3, chipX, ry + 3, chipW, rowH - 6, Sk.RAISED);
            Sk.text(c, cell.chip(), chipX + 3, ry + 2, rowH - 6, Sk.TEXT);
        }
    }

    /** Loading: the table's header and placeholder bars that keep its shape (the website's Skeleton). */
    public void skeleton(List<String> head, int rows) {
        int headH = 12, rowH = 14;
        int top = next(headH + rows * rowH);
        if (!drawing()) return;
        Sk.round(c, 5, x, top, w, headH + rows * rowH, Sk.BAR);
        Sk.round(c, 5, x, top, w, headH, Sk.RAISED);
        c.fill(x, top + headH - 5, x + w, top + headH, Sk.RAISED);
        Sk.text(c, Sk.t(head.get(0), Sk.SMALL_BOLD), x + 4, top, headH, Sk.MUTED);
        int[] widths = {72, 56, 80, 62};
        for (int r = 0; r < rows; r++) {
            int ry = top + headH + r * rowH;
            Sk.round(c, 3, x + 4, ry + 4, widths[r % 4], 6, Sk.RAISED);
            Sk.round(c, 3, x + w / 2, ry + 4, 30 + (r * 7) % 14, 6, Sk.RAISED);
        }
    }

    // ---------- SSC home ----------

    public record Tile(String label, String icon, Runnable open) {}

    public record Switch(String label, String note, boolean on, boolean disabled, Runnable toggle) {}

    /** SSC home's body: the app tiles (icons, the name on hover), and the Show in world sidebar. */
    public void home(List<Tile> tiles, String sideTitle, List<Switch> switches, Btn action) {
        int sideW = 120;
        int sideH = 5 + 9 + 5 + switches.size() * 25;
        int appsW = w - sideW - 6;
        int tilesH = 6 + 32 + 4 + (action == null ? 0 : GAP + 16);
        int top = next(Math.max(sideH, tilesH));
        int tw = tiles.size() * 56 + (tiles.size() - 1) * 10;
        int tx = x + (appsW - tw) / 2;
        Component tooltip = null;
        for (Tile t : tiles) {
            int ix = tx + 12;
            boolean hot = hit(ix, top + 6, 32, 32, t.open(), true);
            if (drawing()) {
                int lift = hot ? -1 : 0;
                Sk.round(c, 8, ix, top + 6 + lift, 32, 32, hot ? Sk.ACCENT : Sk.RAISED);
                Sk.icon(c, t.icon(), ix + 8, top + 14 + lift, 16, hot ? Sk.ACCENT_TEXT : Sk.TEXT);
                if (mx >= ix && mx < ix + 32 && my >= top + 6 && my < top + 38) tooltip = Sk.t(t.label(), Sk.REG);
            }
            tx += 66;
        }
        if (action != null) button(action, x + (appsW - buttonWidth(action.label)) / 2, top + 6 + 32 + 4 + GAP);
        int sx = x + w - sideW;
        if (drawing()) {
            Sk.round(c, 5, sx, top, sideW, sideH, Sk.BAR);
            Sk.text(c, Sk.t(sideTitle, Sk.SMALL_BOLD), sx + 6, top + 5, 9, Sk.MUTED);
        }
        int ry = top + 5 + 9 + 5;
        for (Switch s : switches) {
            boolean hot = !s.disabled() && hit(sx + 6, ry, sideW - 12, 20, s.toggle(), true);
            if (drawing()) {
                Sk.text(c, Sk.t(s.label(), Sk.REG), sx + 6, ry, 11, s.disabled() ? Sk.MUTED : hot ? Sk.ACCENT : Sk.TEXT);
                Sk.text(c, Sk.t(s.note(), Sk.SMALL), sx + 6, ry + 11, 9, Sk.MUTED);
                int swx = sx + sideW - 6 - 18, swy = ry + 5;
                int track = s.on() && !s.disabled() ? Sk.ACCENT : Sk.RAISED;
                Sk.round(c, 5, swx, swy, 18, 10, s.disabled() ? (track & 0x00FFFFFF) | 0x73000000 : track);
                Sk.round(c, 3, swx + (s.on() ? 10 : 2), swy + 2, 6, 6, s.disabled() ? Sk.MUTED : Sk.TEXT);
            }
            ry += 25;
        }
        if (tooltip != null) c.setTooltipForNextFrame(tooltip, mx, my);
    }
}
