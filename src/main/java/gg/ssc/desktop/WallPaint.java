package gg.ssc.desktop;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import gg.ssc.ui.Sk;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Draws block screens in the world, lit like a screen: the page's picture, or the SSC cover. Render thread. */
final class WallPaint {
    private WallPaint() {}

    private static final int BRIGHT = 0xF000F0;
    private static final Identifier LOGO = Identifier.fromNamespaceAndPath("ssc", "textures/gui/sprites/logo.png");
    private static final Identifier PLAIN = Identifier.fromNamespaceAndPath("ssc", "wall/plain");
    private static boolean plainMade;

    /** Layers sit this far apart, so they never flicker into each other. */
    private static final double LAYER = 0.01;

    static void picture(LevelRenderContext ctx, Wall w, Vec3 cam, Identifier texture) {
        quad(ctx, w, cam, texture, 0, 0, w.width(), w.height(), 1, 0xFFFFFFFF);
    }

    /** A website under the page's picture (WebPage), or the window colour before it has one. In pixels of that picture. */
    static void under(LevelRenderContext ctx, Wall w, Vec3 cam, Identifier texture, java.awt.Rectangle at, int width, int height, double layer) {
        double x = (double) w.width() / width, y = (double) w.height() / height;
        quad(ctx, w, cam, texture == null ? plain() : texture, at.x * x, at.y * y, (at.x + at.width) * x, (at.y + at.height) * y,
                layer, texture == null ? Sk.WINDOW : 0xFFFFFFFF);
    }

    /** The SSC logo over one line of text, on the player's window colour. */
    static void cover(LevelRenderContext ctx, Wall w, Vec3 cam, String line) {
        quad(ctx, w, cam, plain(), 0, 0, w.width(), w.height(), 1, Sk.WINDOW);
        // By the shorter side, so it fits a strip as well as a square.
        double unit = Math.min(w.height(), w.width()), size = unit * 0.3;
        double midX = w.width() / 2.0, midY = w.height() / 2.0 - unit * 0.08;
        quad(ctx, w, cam, LOGO, midX - size / 2, midY - size / 2, midX + size / 2, midY + size / 2, 2, 0xFFFFFFFF);

        Component text = Sk.t(line, Sk.BOLD);
        int pixels = Sk.width(text);
        // A twelfth of that side high, or smaller so a long name fits.
        float scale = (float) Math.min(unit / 12.0 / 9, w.width() * 0.9 / pixels);
        PoseStack pose = ctx.poseStack();
        pose.pushPose();
        double out = 2 * LAYER, down = w.height() / 2.0 + unit * 0.18;
        pose.translate(w.x(midX, out) - cam.x, w.y(down) - cam.y, w.z(midX, out) - cam.z);
        pose.mulPose(new Matrix4f().rotationY((float) Math.toRadians(-w.face().toYRot())));
        pose.scale(scale, -scale, scale);
        ctx.submitNodeCollector().submitText(pose, -pixels / 2f, 0, text.getVisualOrderText(), false,
                Font.DisplayMode.POLYGON_OFFSET, BRIGHT, Sk.TEXT, 0, 0);
        pose.popPose();
    }

    /** The edge of where a screen would go. */
    static void outline(LevelRenderContext ctx, Wall w, Vec3 cam, int color) {
        ctx.submitNodeCollector().submitCustomGeometry(ctx.poseStack(), RenderTypes.lines(), (pose, v) -> {
            line(pose, v, w, cam, 0, 0, w.width(), 0, color);
            line(pose, v, w, cam, w.width(), 0, w.width(), w.height(), color);
            line(pose, v, w, cam, w.width(), w.height(), 0, w.height(), color);
            line(pose, v, w, cam, 0, w.height(), 0, 0, color);
        });
    }

    private static void line(PoseStack.Pose pose, VertexConsumer v, Wall w, Vec3 cam, double ax, double ay, double bx, double by, int color) {
        double out = 2 * LAYER;
        float x0 = (float) (w.x(ax, out) - cam.x), y0 = (float) (w.y(ay) - cam.y), z0 = (float) (w.z(ax, out) - cam.z);
        float x1 = (float) (w.x(bx, out) - cam.x), y1 = (float) (w.y(by) - cam.y), z1 = (float) (w.z(bx, out) - cam.z);
        float length = (float) Math.max(Math.abs(bx - ax), Math.abs(by - ay));
        float nx = (x1 - x0) / length, ny = (y1 - y0) / length, nz = (z1 - z0) / length;
        v.addVertex(pose, x0, y0, z0).setColor(color).setNormal(pose, nx, ny, nz).setLineWidth(3f);
        v.addVertex(pose, x1, y1, z1).setColor(color).setNormal(pose, nx, ny, nz).setLineWidth(3f);
    }

    /** A whole texture over part of the screen, in blocks from its top left. */
    private static void quad(LevelRenderContext ctx, Wall w, Vec3 cam, Identifier texture,
                             double left, double top, double right, double bottom, double layer, int color) {
        ctx.submitNodeCollector().submitCustomGeometry(ctx.poseStack(), RenderTypes.textPolygonOffset(texture), (pose, v) -> {
            point(pose, v, w, cam, left, top, layer, 0, 0, color);
            point(pose, v, w, cam, left, bottom, layer, 0, 1, color);
            point(pose, v, w, cam, right, bottom, layer, 1, 1, color);
            point(pose, v, w, cam, right, top, layer, 1, 0, color);
        });
    }

    private static void point(PoseStack.Pose pose, VertexConsumer v, Wall w, Vec3 cam, double across, double down, double layer, float tu, float tv, int color) {
        double out = layer * LAYER;
        v.addVertex(pose, (float) (w.x(across, out) - cam.x), (float) (w.y(down) - cam.y), (float) (w.z(across, out) - cam.z))
                .setColor(color).setUv(tu, tv).setLight(BRIGHT);
    }

    /** One white pixel, tinted by the quad's colour. */
    private static Identifier plain() {
        if (!plainMade) {
            DynamicTexture t = new DynamicTexture(() -> "ssc wall", 1, 1, false);
            t.getPixels().setPixel(0, 0, 0xFFFFFFFF);
            t.upload();
            Minecraft.getInstance().getTextureManager().register(PLAIN, t);
            plainMade = true;
        }
        return PLAIN;
    }
}
