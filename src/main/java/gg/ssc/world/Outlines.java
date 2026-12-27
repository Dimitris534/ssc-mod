package gg.ssc.world;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import gg.ssc.Config;
import gg.ssc.capture.RegisterMode;
import gg.ssc.capture.ShopScan;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * Outlines on chest shops in view: yellow when due for a scan, green when up to
 * date or scanned, blue for the location you are registering to (darker once
 * opened), faint grey for any other shop not yet scanned (ADR-0045). The
 * Scannable chests switch hides yellow, green and the tags (ADR-0048).
 * One lines submit for all of them, within 100 blocks, no allocation per frame (the
 * renderer is one reused object), and an instant return when this dimension has
 * none (ADR-0023). The nearest few due chests also get a "Scan me" tag: a small
 * SSC toast card on the HUD, placed over the container, in the player's
 * Personalization colours.
 */
public final class Outlines {
    private Outlines() {}

    // The preview's --mc-glow-due, --mc-glow-ok and --mc-glow-reg.
    private static final int DUE = 0xFFFFFF55;
    private static final int OK = 0xFF55FF55;
    private static final int REG = 0xFF55C8FF;
    /** Register mode, a chest that is registered and opened once (its filler counted): darker blue. */
    private static final int REG_DONE = 0xFF1E64D2;
    /** A shop no location registered, not scanned yet this session (ADR-0045): faint grey. */
    private static final int FAINT = 0x80C8C8C8;
    static final float WIDTH = 2.0f;
    /** Outlines show within this many blocks, so a busy market draws only the shops nearby. */
    static final double RANGE = 100;

    /** What this frame's submit draws; the renderer runs later in the same frame. */
    private static Chests.Chest[] frameChests;
    private static double camX, camY, camZ, maxSq;
    private static long nowMinute;
    private static boolean showDue, test;
    private static int regLoc;

    private static final SubmitNodeCollector.CustomGeometryRenderer DRAW = Outlines::draw;

    // Tags: only the nearest few, and only close by, so a busy market stays cheap.
    private static final int MAX_TAGS = 6;
    private static final double TAG_RANGE_SQ = 24 * 24;
    private static final Chests.Chest[] tagged = new Chests.Chest[MAX_TAGS];
    private static final double[] taggedSq = new double[MAX_TAGS];
    /** This frame's tags, nearest first, for the HUD pass. */
    private static final Chests.Chest[] shown = new Chests.Chest[MAX_TAGS];
    private static int shownCount;
    private static final org.joml.Matrix4f VIEW = new org.joml.Matrix4f();
    private static final org.joml.Vector4f POINT = new org.joml.Vector4f();
    private static final net.minecraft.resources.Identifier CARD = net.minecraft.resources.Identifier.fromNamespaceAndPath("ssc", "toast");
    private static final int TAG_H = 13, TAG_PAD = 5;

    /** LevelRenderEvents.COLLECT_SUBMITS. */
    public static void render(LevelRenderContext ctx) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel world = mc.level;
        if (world == null) return;
        Chests.Chest[] chests = Chests.inWorld(world);
        shownCount = 0;
        if (chests.length == 0) return;

        Vec3 cam = mc.gameRenderer.mainCamera().position();
        camX = cam.x;
        camY = cam.y;
        camZ = cam.z;
        double max = Math.min(mc.options.getEffectiveRenderDistance() * 16.0, RANGE);
        maxSq = max * max;
        long nowMs = System.currentTimeMillis();
        nowMinute = nowMs / 60_000;
        showDue = Config.get().showScannable;
        test = Config.get().testOutlines;
        regLoc = RegisterMode.locationIndex();
        frameChests = chests;
        ctx.submitNodeCollector().submitCustomGeometry(ctx.poseStack(), RenderTypes.lines(), DRAW);
        tags(chests, nowMs);
    }

    /**
     * The tags above the nearest chests: a note from a scan or registration while it
     * lasts, else "Scan me" on a due chest. No allocation once each tag is built.
     */
    private static void tags(Chests.Chest[] chests, long nowMs) {
        int n = 0;
        for (Chests.Chest c : chests) {
            long[] boxes = c.boxes;
            if (boxes == null) continue;
            boolean note = c.flashUntil > nowMs;
            // A found shop not scanned yet says "Scan me" too.
            boolean due = c.due(nowMinute);
            // Register mode: what the chest still needs, or how to take the one looked at out.
            boolean step = Chests.step(c) > 0 || (regLoc >= 0 && c.loc == regLoc && ShopScan.looksAt(c));
            if (!note && !step && (!showDue || c.loc == regLoc || !due || c.notShop)) continue;
            long at = boxes[boxes.length > 1 ? 1 : 0];
            double x = BlockPos.getX(at) + 0.5 - camX, y = BlockPos.getY(at) - camY, z = BlockPos.getZ(at) + 0.5 - camZ;
            double sq = x * x + y * y + z * z;
            if (sq > TAG_RANGE_SQ) continue;
            // Keep the nearest MAX_TAGS, sorted by distance.
            int i = n < MAX_TAGS ? n++ : MAX_TAGS;
            if (i == MAX_TAGS) {
                if (sq >= taggedSq[MAX_TAGS - 1]) continue;
                i = MAX_TAGS - 1;
            }
            while (i > 0 && taggedSq[i - 1] > sq) {
                tagged[i] = tagged[i - 1];
                taggedSq[i] = taggedSq[i - 1];
                i--;
            }
            tagged[i] = c;
            taggedSq[i] = sq;
        }
        guide = null;
        for (int i = 0; i < n; i++) {
            shown[i] = tagged[i];
            if (Chests.step(tagged[i]) > 0 && (guide == null || ShopScan.looksAt(tagged[i]))) {
                guide = tagged[i];
                guideNear = taggedSq[i] <= REACH_SQ;
            }
            tagged[i] = null;
        }
        shownCount = n;
    }

    /**
     * HUD pass: each tag as a small toast card over its container, farthest first so
     * the nearest sits on top. Colours come from Sk, so they follow Personalization.
     */
    public static void hud(net.minecraft.client.gui.GuiGraphicsExtractor ctx, net.minecraft.client.DeltaTracker tick) {
        int n = shownCount;
        if (n == 0) return;
        long nowMs = System.currentTimeMillis();
        Minecraft mc = Minecraft.getInstance();
        // The chat hides no tag: register mode's says to press Enter in it.
        if (mc.gui.screen() != null && !(mc.gui.screen() instanceof ChatScreen)) return;
        var camera = mc.gameRenderer.mainCamera();
        Vec3 cam = camera.position();
        camera.getViewRotationProjectionMatrix(VIEW);
        int sw = mc.getWindow().getGuiScaledWidth(), sh = mc.getWindow().getGuiScaledHeight();
        for (int i = n - 1; i >= 0; i--) {
            Chests.Chest c = shown[i];
            if (c == null || c.boxes == null) continue;
            long at = c.boxes[c.boxes.length > 1 ? 1 : 0];
            POINT.set((float) (BlockPos.getX(at) + 0.5 - cam.x), (float) (BlockPos.getY(at) + 1.15 - cam.y),
                    (float) (BlockPos.getZ(at) + 0.5 - cam.z), 1f);
            VIEW.transform(POINT);
            if (POINT.w <= 0.05f) continue; // behind the camera
            float sx = (POINT.x / POINT.w + 1f) * 0.5f * sw, sy = (1f - POINT.y / POINT.w) * 0.5f * sh;
            Component text;
            if (c.flashUntil > nowMs) text = c.flash;
            else if (regLoc >= 0 && (c.loc == regLoc || Chests.step(c) > 0)) text = stepTag(c);
            else if (Config.get().showScannable) {
                if (c.tag == null) c.tag = tagFor(c);
                text = c.tag;
            } else continue;
            int w = gg.ssc.ui.Sk.width(text) + 2 * TAG_PAD;
            int x = Math.round(sx - w / 2f), y = Math.round(sy) - TAG_H;
            if (x + w < 0 || x > sw || y + TAG_H < 0 || y > sh) continue;
            ctx.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, CARD, x, y, w, TAG_H, gg.ssc.ui.Sk.BAR);
            gg.ssc.ui.Sk.text(ctx, text, x + TAG_PAD, y, TAG_H, gg.ssc.ui.Sk.TEXT);
        }
    }

    /** How far a player can look at a shop for /shopinfo. */
    private static final double REACH_SQ = 5 * 5;
    /** Register mode: the one chest whose tag says what to do next; the others show only their step. */
    private static Chests.Chest guide;
    private static boolean guideNear;

    private static final Component STEP_1 = bold("1/2"), STEP_2 = bold("2/2"),
            CLOSER = bold("1/2 Come closer"), LOOK = bold("1/2 Look at me"),
            CLICK = bold("1/2 Left-click me, then press Enter"), ENTER = bold("1/2 Press Enter"),
            OPEN = bold("2/2 Now open me once"), REMOVE = bold("Registered. Ctrl+left-click removes me");

    private static Component bold(String text) {
        return Component.literal(text).setStyle(gg.ssc.ui.Sk.SMALL_BOLD);
    }

    private static Component stepTag(Chests.Chest c) {
        int step = Chests.step(c);
        if (step == 0) return REMOVE;
        if (step == 1 && ShopScan.typingFor(c)) return ENTER;
        if (c != guide) return step == 1 ? STEP_1 : STEP_2;
        if (step == 2) return OPEN;
        return ShopScan.looksAt(c) ? CLICK : guideNear ? LOOK : CLOSER;
    }

    private static Component tagFor(Chests.Chest c) {
        return Component.literal("Scan me").setStyle(gg.ssc.ui.Sk.SMALL_BOLD);
    }

    private static void draw(PoseStack.Pose pose, VertexConsumer lines) {
        Chests.Chest[] chests = frameChests;
        if (chests == null) return;
        for (Chests.Chest c : chests) {
            long[] boxes = c.boxes;
            if (boxes == null) continue;
            int color;
            if (c.loc == Chests.FOUND) {
                if (c.scanned && regLoc < 0) {
                    if (!showDue) continue;
                    color = OK;
                } else if (!test) color = FAINT;
                else if (!showDue) continue;
                else color = DUE;
            } else if (c.loc == regLoc) color = c.counted ? REG_DONE : REG;
            else if (!showDue) continue; // the switch hides yellow and green alike
            else color = c.due(nowMinute) ? DUE : OK;
            // The sign is first: when it's out of range, the whole chest is.
            long sign = boxes[0];
            double sx = BlockPos.getX(sign) - camX;
            double sy = BlockPos.getY(sign) - camY;
            double sz = BlockPos.getZ(sign) - camZ;
            if (sx * sx + sy * sy + sz * sz > maxSq) continue;
            for (long b : boxes) {
                float x = (float) (BlockPos.getX(b) - camX);
                float y = (float) (BlockPos.getY(b) - camY);
                float z = (float) (BlockPos.getZ(b) - camZ);
                box(pose, lines, x, y, z, x + 1, y + 1, z + 1, color);
            }
        }
    }

    /** The twelve edges of a box, as line pairs with their direction as the normal. */
    static void box(PoseStack.Pose pose, VertexConsumer v, float x0, float y0, float z0, float x1, float y1, float z1, int color) {
        line(pose, v, x0, y0, z0, x1, y0, z0, color, 1, 0, 0);
        line(pose, v, x0, y1, z0, x1, y1, z0, color, 1, 0, 0);
        line(pose, v, x0, y0, z1, x1, y0, z1, color, 1, 0, 0);
        line(pose, v, x0, y1, z1, x1, y1, z1, color, 1, 0, 0);
        line(pose, v, x0, y0, z0, x0, y1, z0, color, 0, 1, 0);
        line(pose, v, x1, y0, z0, x1, y1, z0, color, 0, 1, 0);
        line(pose, v, x0, y0, z1, x0, y1, z1, color, 0, 1, 0);
        line(pose, v, x1, y0, z1, x1, y1, z1, color, 0, 1, 0);
        line(pose, v, x0, y0, z0, x0, y0, z1, color, 0, 0, 1);
        line(pose, v, x1, y0, z0, x1, y0, z1, color, 0, 0, 1);
        line(pose, v, x0, y1, z0, x0, y1, z1, color, 0, 0, 1);
        line(pose, v, x1, y1, z0, x1, y1, z1, color, 0, 0, 1);
    }

    private static void line(PoseStack.Pose pose, VertexConsumer v, float ax, float ay, float az,
                             float bx, float by, float bz, int color, float nx, float ny, float nz) {
        v.addVertex(pose, ax, ay, az).setColor(color).setNormal(pose, nx, ny, nz).setLineWidth(WIDTH);
        v.addVertex(pose, bx, by, bz).setColor(color).setNormal(pose, nx, ny, nz).setLineWidth(WIDTH);
    }
}
