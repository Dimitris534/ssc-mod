package gg.ssc.desktop;

import com.mojang.blaze3d.platform.InputConstants;
import gg.ssc.ui.Sk;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * The cursor over a block screen (ADR-0075). The page stays on its wall; the
 * point on it is where a ray through the cursor meets the wall. Esc freezes the
 * picture and gives the game back.
 */
public final class WallScreen extends PageScreen {
    private static final int BAR_H = 16, PAD = 6;
    private final Matrix4f view = new Matrix4f();
    private static final int SPEED = 0, QUALITY = 1, SHARE = 2, CLOSE = 3;
    // The bar's buttons, left and right edge, as last drawn.
    private final int[] from = new int[4], to = new int[4];

    @Override
    protected void init() {
        if (Walls.on()) Desktop.resizeForWall(Walls.wall());
        Desktop.freeze(false);
    }

    @Override
    protected void left(boolean keep) {
        // Going back to the panel, or closed: nothing to hold still.
        if (Walls.on()) Desktop.freeze(!Watch.hosting());
    }

    @Override
    protected void used() {
        Walls.used();
    }

    /** "Updates every 2 s", "Updates every 0.5 s". */
    private static String speed() {
        int ms = WallShare.every();
        return "Updates every " + (ms % 1000 == 0 ? "" + ms / 1000 : "" + ms / 1000.0) + " s";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor c, int mx, int my, float delta) {
        boolean shared = WallShare.shared();
        String[] labels = {speed(), WallShare.quality().name(), shared ? "Stop sharing" : "Share", "Close"};
        var hint = Sk.t(shared ? "Players nearby see this" : "Esc to play", Sk.SMALL);
        int buttons = 2, hintW = Sk.width(hint) + PAD;
        for (String l : labels) buttons += Sk.width(Sk.t(l, Sk.SMALL_BOLD)) + 2 * PAD + 2;
        // A narrow window has room for the buttons only.
        if (18 + hintW + buttons > width - 8) hintW = 0;
        int w = 16 + hintW + buttons, x = (width - w) / 2, y = 4;
        Sk.round(c, 5, x, y, w, BAR_H, Sk.BAR);
        Sk.logo(c, x + 5, y + 4, 8);
        if (hintW > 0) Sk.text(c, hint, x + 18, y, BAR_H, Sk.MUTED);
        int at = x + 16 + hintW + 2;
        for (int i = 0; i < labels.length; i++) {
            var label = Sk.t(labels[i], Sk.SMALL_BOLD);
            from[i] = at;
            to[i] = at + Sk.width(label) + 2 * PAD;
            at = to[i] + 2;
            int color = button(mx, my) == i ? i == CLOSE ? Sk.DANGER : Sk.HOVER : Sk.RAISED;
            Sk.round(c, 4, from[i], y + 2, to[i] - from[i], BAR_H - 4, i == SHARE && shared ? Sk.CONFIRM : color);
            Sk.text(c, label, from[i] + PAD, y, BAR_H, Sk.TEXT);
        }
        drawAsk(c, mx, my);
    }

    /** The bar's button at this point, or -1. */
    private int button(double x, double y) {
        for (int i = 0; i < from.length; i++)
            if (x >= from[i] && x < to[i] && y >= 6 && y < 6 + BAR_H - 4) return i;
        return -1;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubled) {
        int button = Desktop.pendingAsk() == null && e.button() == InputConstants.MOUSE_BUTTON_LEFT ? button(e.x(), e.y()) : -1;
        if (button < 0) return super.mouseClicked(e, doubled);
        Walls.used();
        switch (button) {
            case SPEED -> WallShare.nextSpeed();
            case QUALITY -> WallShare.nextQuality();
            case SHARE -> WallShare.share(!WallShare.shared());
            default -> Walls.close(null);
        }
        return true;
    }

    @Override
    protected int[] page(double x, double y, boolean anywhere) {
        Wall w = Walls.wall();
        if (w == null) return null;
        var camera = Minecraft.getInstance().gameRenderer.mainCamera();
        Vec3 from = camera.position();
        // The point under the cursor, somewhere along its ray; the ray starts at the camera.
        camera.getViewRotationProjectionMatrix(view).invert();
        Vector4f p = view.transform(new Vector4f((float) (x / width * 2 - 1), (float) (1 - y / height * 2), 0.5f, 1));
        Vector3f ray = new Vector3f(p.x, p.y, p.z).div(p.w);
        if (ray.dot(camera.rotation().transform(new Vector3f(0, 0, -1))) < 0) ray.negate();
        Wall.Spot at = w.hit(from.x, from.y, from.z, ray.x, ray.y, ray.z);
        if (at == null) return null;
        boolean off = at.u() < 0 || at.u() >= 1 || at.v() < 0 || at.v() >= 1;
        if (off && !anywhere) return null;
        Wall.Page page = Desktop.wallPage(w);
        return new int[]{(int) (Math.clamp(at.u(), 0, 1) * (page.width() - 1)), (int) (Math.clamp(at.v(), 0, 1) * (page.height() - 1))};
    }
}
