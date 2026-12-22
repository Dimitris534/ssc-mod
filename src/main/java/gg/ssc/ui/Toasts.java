package gg.ssc.ui;

import gg.ssc.io.Worker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.List;

/**
 * SSC toasts, never chat (ADR-0017), drawn as mod/ui-preview's renderToast: a
 * 160x32 card in the bar colour, rounded, no outline, the logo, a bold title and a
 * muted line in Nunito (docs/design/ingame-connection.md, In-game messages).
 *
 * - The kind gives the sound: success a soft chime, info silent, warning a low note
 *   and a yellow title, error an error sound and a red title.
 * - A toast with the same id changes in place instead of stacking.
 * - Toasts slide in over 200 ms and out over 150 ms with an ease-out, show for 5 s,
 *   and wait while a screen is open.
 * - The HUD element returns at once when there is no toast (ADR-0023).
 */
public final class Toasts {
    private Toasts() {}

    public enum Kind { OK, INFO, WARN, ERR }

    private static final long SHOW_MS = 5_000;
    private static final long IN_MS = 200;
    private static final long OUT_MS = 150;
    private static final int W = 160, H = 32, GAP = 2, EDGE = 2, PAD = 6, LOGO = 16;
    private static final int MAX = 4;

    // Surfaces, text and the accent come from Sk, which follows the player's look.
    private static final int WARN = 0xFFD9C46A;

    private static final Identifier CARD = Identifier.fromNamespaceAndPath("ssc", "toast");
    private static final Identifier LOGO_ID = Identifier.fromNamespaceAndPath("ssc", "logo");
    private static final Style REGULAR = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("ssc", "nunito")));
    private static final Style BOLD = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("ssc", "nunito_bold")));

    private static final class Toast {
        final String id;
        Kind kind;
        Component title;
        Component body;
        float progress = -1;
        /** Time on screen so far; frozen while a screen is open. */
        long shownMs;
        boolean sounded;

        Toast(String id) { this.id = id; }
    }

    // Game thread only.
    private static final List<Toast> TOASTS = new ArrayList<>(MAX);
    private static long lastFrameNanos;

    /** Safe from any thread. body may be null. */
    public static void show(String id, Kind kind, String title, String body) {
        // ADR-0044: off the servers SSC lists, the mod says nothing.
        if (!gg.ssc.Stoneworks.here()) return;
        Worker.toGame(() -> put(id, kind, title, body == null ? null : Component.literal(body).setStyle(REGULAR.withColor(Sk.MUTED)), -1));
    }

    /** Info: no sound, the title in the text colour. */
    public static void show(String id, String title, String body) {
        show(id, Kind.INFO, title, body);
    }

    /** With a progress bar along its foot, 0 to 1 (the history walk). */
    public static void progress(String id, String title, String body, float progress) {
        Worker.toGame(() -> put(id, Kind.INFO, title, Component.literal(body).setStyle(REGULAR.withColor(Sk.MUTED)), progress));
    }

    /** A success whose line ends in money, the only green on SSC surfaces: "3 so far, " then "+1.50 coins". */
    public static void money(String id, String title, String plain, String money) {
        Worker.toGame(() -> put(id, Kind.OK, title,
                Component.literal(plain).setStyle(REGULAR.withColor(Sk.MUTED)).append(Component.literal(money).setStyle(REGULAR.withColor(Sk.MONEY))), -1));
    }

    private static void put(String id, Kind kind, String title, Component body, float progress) {
        Toast t = null;
        for (Toast x : TOASTS) if (x.id.equals(id)) t = x;
        if (t == null) {
            if (TOASTS.size() == MAX) TOASTS.remove(0);
            t = new Toast(id);
            TOASTS.add(t);
        } else {
            // Changed in place: it stays up for another 5 s, without sliding in again.
            if (t.kind != kind) t.sounded = false;
            t.shownMs = Math.min(t.shownMs, IN_MS);
        }
        t.kind = kind;
        int color = switch (kind) {
            case WARN -> WARN;
            case ERR -> Sk.DANGER;
            default -> Sk.TEXT;
        };
        t.title = Component.literal(title).setStyle(BOLD.withColor(color));
        t.body = body;
        t.progress = progress;
    }

    /** HudElementRegistry: the toast stack, top right. */
    public static void render(GuiGraphicsExtractor ctx, DeltaTracker tick) {
        if (TOASTS.isEmpty()) {
            lastFrameNanos = 0;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        long dt = lastFrameNanos == 0 ? 0 : (now - lastFrameNanos) / 1_000_000;
        lastFrameNanos = now;
        // Toasts wait while a screen is open, and show when it closes.
        if (mc.gui.screen() != null) return;

        Font font = mc.font;
        int right = ctx.guiWidth() - EDGE;
        int y = EDGE;
        for (int i = 0; i < TOASTS.size(); i++) {
            Toast t = TOASTS.get(i);
            if (!t.sounded) {
                sound(mc, t.kind);
                t.sounded = true;
            }
            t.shownMs += dt;
            if (t.shownMs >= SHOW_MS + OUT_MS) {
                TOASTS.remove(i--);
                continue;
            }
            float in = easeOut(Math.min(1f, t.shownMs / (float) IN_MS));
            float out = t.shownMs > SHOW_MS ? easeOut((t.shownMs - SHOW_MS) / (float) OUT_MS) : 0f;
            int x = right - W + Math.round((1f - in + out) * (W + EDGE));

            ctx.blitSprite(RenderPipelines.GUI_TEXTURED, CARD, x, y, W, H, Sk.BAR);
            ctx.blitSprite(RenderPipelines.GUI_TEXTURED, LOGO_ID, x + PAD, y + (H - LOGO) / 2, LOGO, LOGO);
            int tx = x + PAD + LOGO + PAD;
            if (t.body == null) ctx.text(font, t.title, tx, y + 11, Sk.TEXT, false);
            else {
                ctx.text(font, t.title, tx, y + 5, Sk.TEXT, false);
                ctx.text(font, t.body, tx, y + 16, Sk.MUTED, false);
            }
            if (t.progress >= 0) {
                int bx = x + PAD, bw = W - 2 * PAD, by = y + H - 4;
                ctx.fill(bx, by, bx + bw, by + 2, Sk.RAISED);
                ctx.fill(bx, by, bx + Math.round(bw * Math.min(1f, t.progress)), by + 2, Sk.ACCENT);
            }
            y += H + GAP;
        }
    }

    private static void sound(Minecraft mc, Kind kind) {
        switch (kind) {
            case OK -> mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_CHIME, 1.6f));
            case WARN -> mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASS, 0.8f));
            case ERR -> mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_DIDGERIDOO, 0.7f));
            case INFO -> { }
        }
    }

    private static float easeOut(float p) {
        float q = 1f - p;
        return 1f - q * q * q;
    }
}
