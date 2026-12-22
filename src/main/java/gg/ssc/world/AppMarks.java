package gg.ssc.world;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import gg.ssc.ui.Sk;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What third-party apps show in the world through the game bridge
 * (docs/design/third-party-apps.md, world.show): block outlines in the
 * accent colour and one line of HUD text per app. Each app's marks are its
 * own; an app clears only its own. Game thread.
 */
public final class AppMarks {
    private AppMarks() {}

    /** At most this many outlined blocks per app, and HUD text this long. */
    public static final int MAX_BLOCKS = 64, MAX_TEXT = 80;

    private record Marks(String dim, long[] blocks) {}

    private static final Map<String, Marks> outlines = new LinkedHashMap<>();
    private static final Map<String, String> texts = new LinkedHashMap<>();
    private static double camX, camY, camZ;
    private static String frameDim;
    private static final SubmitNodeCollector.CustomGeometryRenderer DRAW = AppMarks::draw;

    public static void outline(String app, String dim, List<BlockPos> blocks) {
        long[] packed = new long[Math.min(blocks.size(), MAX_BLOCKS)];
        for (int i = 0; i < packed.length; i++) packed[i] = blocks.get(i).asLong();
        outlines.put(app, new Marks(dim, packed));
    }

    public static void clearOutlines(String app) {
        outlines.remove(app);
    }

    /** One line of text for this app on the HUD; empty clears it. */
    public static void text(String app, String text) {
        if (text == null || text.isBlank()) texts.remove(app);
        else texts.put(app, text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text);
    }

    /** Clears everything every app showed: on leaving a server. */
    public static void clearAll() {
        outlines.clear();
        texts.clear();
    }

    /** LevelRenderEvents.COLLECT_SUBMITS. */
    public static void render(LevelRenderContext ctx) {
        Minecraft mc = Minecraft.getInstance();
        if (outlines.isEmpty() || mc.level == null) return;
        Vec3 cam = mc.gameRenderer.mainCamera().position();
        camX = cam.x;
        camY = cam.y;
        camZ = cam.z;
        frameDim = Chests.dimOf(mc.level);
        ctx.submitNodeCollector().submitCustomGeometry(ctx.poseStack(), RenderTypes.lines(), DRAW);
    }

    private static void draw(PoseStack.Pose pose, VertexConsumer lines) {
        for (Marks m : outlines.values()) {
            if (!m.dim().equals(frameDim)) continue;
            for (long b : m.blocks()) {
                float x = (float) (BlockPos.getX(b) - camX);
                float y = (float) (BlockPos.getY(b) - camY);
                float z = (float) (BlockPos.getZ(b) - camZ);
                Outlines.box(pose, lines, x, y, z, x + 1, y + 1, z + 1, Sk.ACCENT);
            }
        }
    }

    /** HUD: each app's line, top left, as a small card. */
    public static void hud(GuiGraphicsExtractor c, DeltaTracker tick) {
        if (texts.isEmpty()) return;
        int y = 4;
        for (var e : new ArrayList<>(texts.entrySet())) {
            var label = Sk.t(e.getKey() + ": " + e.getValue(), Sk.SMALL);
            int w = Sk.width(label) + 12;
            Sk.round(c, 4, 4, y, w, 14, Sk.BAR);
            Sk.text(c, label, 10, y, 14, Sk.TEXT);
            y += 18;
        }
    }
}
