package gg.ssc.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * The SSC skin, from mod/ui-preview's tokens (ADR-0021): surfaces a shade apart
 * (window, bar, raised), no outlines or shadows, rounded corners, the accent only
 * on what is selected, Nunito at 8, 6.5, 10 and 18 GUI pixels. Surfaces, muted
 * text and the accent follow the player's Personalization (Look); these are the
 * defaults until it loads.
 */
public final class Sk {
    private Sk() {}

    public static final int DIM = 0xBF101010;
    public static int WINDOW = 0xFF141923;
    public static int BAR = 0xFF202835;
    public static int RAISED = 0xFF2D3749;
    /** A raised part under the pointer. */
    public static int HOVER = 0xFF384458;
    public static final int TEXT = 0xFFF2F6F5;
    public static int MUTED = 0xFF99A5B7;
    public static int ACCENT = 0xFF56BCE8;
    public static int ACCENT_TEXT = 0xFFFFFFFF;
    public static final int CONFIRM = 0xFF23784F;
    public static final int DANGER = 0xFFC63E41;
    public static final int MONEY = 0xFF65D6A0;
    /** A negative amount, the website's --money-loss. */
    public static final int MONEY_LOSS = 0xFFF07C7C;

    public static final Style REG = font("nunito");
    public static final Style BOLD = font("nunito_bold");
    public static final Style SMALL = font("nunito_small");
    public static final Style SMALL_BOLD = font("nunito_small_bold");
    public static final Style TITLE = font("nunito_title");
    public static final Style BIG = font("nunito_big");

    private static final int[] RADII = {3, 4, 5, 6, 8, 10};
    private static final Identifier[] ROUND = new Identifier[11];

    static {
        for (int r : RADII) ROUND[r] = Identifier.fromNamespaceAndPath("ssc", "round_" + r);
    }

    private static Style font(String name) {
        return Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("ssc", name)));
    }

    public static Component t(String s, Style style) {
        return Component.literal(s).setStyle(style);
    }

    public static int width(Component t) {
        return Minecraft.getInstance().font.width(t);
    }

    /** A rounded surface: r is one of 3, 4, 5, 6, 8, 10. */
    public static void round(GuiGraphicsExtractor c, int r, int x, int y, int w, int h, int color) {
        c.blitSprite(RenderPipelines.GUI_TEXTURED, ROUND[r], x, y, w, h, color);
    }

    /** A coolicon, white in the sprite, drawn in color. */
    public static void icon(GuiGraphicsExtractor c, String name, int x, int y, int size, int color) {
        c.blitSprite(RenderPipelines.GUI_TEXTURED, Identifier.fromNamespaceAndPath("ssc", "icon/" + name), x, y, size, size, color);
    }

    public static void logo(GuiGraphicsExtractor c, int x, int y, int size) {
        c.blitSprite(RenderPipelines.GUI_TEXTURED, Identifier.fromNamespaceAndPath("ssc", "logo"), x, y, size, size);
    }

    /** Text with no shadow, centred in a line of lineH pixels. */
    public static void text(GuiGraphicsExtractor c, Component t, int x, int y, int lineH, int color) {
        int glyph = Minecraft.getInstance().font.lineHeight;
        c.text(Minecraft.getInstance().font, t, x, y + (lineH - glyph) / 2 + 1, color, false);
    }
}
