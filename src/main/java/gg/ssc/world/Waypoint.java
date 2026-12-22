package gg.ssc.world;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import gg.ssc.Config;
import gg.ssc.ui.Toasts;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.LayeringTransform;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/**
 * The one waypoint (design doc, Waypoints): an outline on the chest, a thin beam
 * above it, and a label with the name and distance, all seen through walls. Picking another replaces it;
 * it clears within 3 blocks with an "Arrived" toast; the Waypoint switch only hides
 * it. With no waypoint, the render and the tick return at once (ADR-0023).
 * Game thread only.
 */
public final class Waypoint {
    private Waypoint() {}

    private static final double ARRIVE_SQ = 3 * 3;
    // The preview's --mc-waypoint: the accent.
    private static final Vec3 LABEL_AT = new Vec3(0.5, 1.6, 0.5);
    private static final int FULL_BRIGHT = 0xF000F0;
    private static final Style LABEL = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("ssc", "nunito_bold")));

    private static BlockPos target;
    private static String dim;
    private static String name;
    // The label is rebuilt only when the whole-block distance changes.
    private static int labelMeters = -1;
    private static Component label;
    // Where this frame's outline and beam go, relative to the camera.
    private static float dx, dy, dz;

    private static final SubmitNodeCollector.CustomGeometryRenderer DRAW = Waypoint::draw;
    // Lines drawn over walls, so the waypoint shows from anywhere. Made on first render.
    private static RenderType throughWalls;

    public static boolean set() { return target != null; }

    public static String name() { return name; }

    public static void show(BlockPos pos, String dimension, String what) {
        target = pos.immutable();
        dim = dimension;
        name = what;
        labelMeters = -1;
    }

    public static void clear() {
        target = null;
        label = null;
    }

    /** ClientTickEvents.END_CLIENT_TICK: arrived? */
    public static void tick(Minecraft mc) {
        if (target == null || mc.player == null || mc.level == null) return;
        if (!dim.equals(Chests.dimOf(mc.level))) return;
        if (mc.player.blockPosition().distSqr(target) <= ARRIVE_SQ) {
            String what = name;
            clear();
            Toasts.show("waypoint", Toasts.Kind.OK, "Arrived", what);
        }
    }

    /** LevelRenderEvents.COLLECT_SUBMITS: the outline, the beam and the label. */
    public static void render(LevelRenderContext ctx) {
        if (target == null || !Config.get().showWaypoint) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !dim.equals(Chests.dimOf(mc.level))) return;
        Vec3 cam = mc.gameRenderer.mainCamera().position();
        double x = target.getX() - cam.x, y = target.getY() - cam.y, z = target.getZ() - cam.z;
        dx = (float) x;
        dy = (float) y;
        dz = (float) z;

        PoseStack matrices = ctx.poseStack();
        if (throughWalls == null) throughWalls = throughWalls();
        ctx.submitNodeCollector().submitCustomGeometry(matrices, throughWalls, DRAW);

        int meters = (int) Math.sqrt(x * x + y * y + z * z);
        if (meters != labelMeters) {
            labelMeters = meters;
            label = Component.literal(name + "  " + meters + " m").setStyle(LABEL);
        }
        matrices.pushPose();
        matrices.translate(x, y, z);
        ctx.submitNodeCollector().submitNameTag(matrices, LABEL_AT, 0, label, true, FULL_BRIGHT, ctx.levelState().cameraRenderState);
        matrices.popPose();
    }

    /**
     * Vanilla's lines with the depth test off. The lines snippet and RenderType.create
     * are not public, so both are reached by reflection; if a game update renames
     * either, the waypoint falls back to plain lines, hidden by walls again.
     */
    private static RenderType throughWalls() {
        try {
            Field snippet = RenderPipelines.class.getDeclaredField("LINES_SNIPPET");
            snippet.setAccessible(true);
            RenderPipeline pipeline = RenderPipeline.builder((RenderPipeline.Snippet) snippet.get(null))
                    .withLocation(Identifier.fromNamespaceAndPath("ssc", "pipeline/lines_through_walls"))
                    .withColorTargetState(ColorTargetState.DEFAULT)
                    .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false))
                    .build();
            Method create = RenderType.class.getDeclaredMethod("create", String.class, RenderSetup.class);
            create.setAccessible(true);
            return (RenderType) create.invoke(null, "ssc_lines_through_walls",
                    RenderSetup.builder(pipeline).setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING).createRenderSetup());
        } catch (ReflectiveOperationException | RuntimeException e) {
            return RenderTypes.lines();
        }
    }

    private static void draw(PoseStack.Pose pose, VertexConsumer lines) {
        Outlines.box(pose, lines, dx, dy, dz, dx + 1, dy + 1, dz + 1, gg.ssc.ui.Sk.ACCENT);
        Outlines.box(pose, lines, dx + 0.47f, dy + 1, dz + 0.47f, dx + 0.53f, dy + 48, dz + 0.53f, gg.ssc.ui.Sk.ACCENT);
    }
}
