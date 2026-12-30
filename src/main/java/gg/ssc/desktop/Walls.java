package gg.ssc.desktop;

import gg.ssc.link.Link;
import gg.ssc.ui.Sk;
import gg.ssc.ui.Toasts;
import gg.ssc.world.Chests;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The player's block screen (ADR-0075): the SSC desktop's page on the side of a
 * block. Sneak and the SSC key puts one up, a right-click beside it makes it
 * bigger, a right-click on it gives the page the cursor. Only drawn: no block
 * changes and the Minecraft server hears nothing. Costs nothing while there is
 * no screen. Game thread.
 */
public final class Walls {
    private Walls() {}

    /** How far a player can put up or click a screen, in blocks. */
    private static final double REACH = 16;
    /** Farther than this from the screen, it closes. */
    static final double LEAVE = 32;
    /** So does one nobody used for this long. */
    private static final long IDLE_MS = 2 * 60_000;

    private static Wall wall;
    /** Just put up or picked for resizing: a right-click beside it makes it bigger. */
    private static boolean sizing;
    private static long usedAt;
    private static int checkIn;
    // Right-click: whether it was down last tick, and whether the game passed one on since.
    private static boolean wasDown, clicked;
    // The next size where the player is looking, worked out once per side looked at.
    private static BlockPos aimedAt;
    private static Wall preview;

    public static boolean on() {
        return wall != null;
    }

    static Wall wall() {
        return wall;
    }

    static void used() {
        usedAt = System.currentTimeMillis();
    }

    // ---------- the SSC key ----------

    /**
     * Sneak and the SSC key: a screen on the side looked at, or resizing or closing
     * the one there. False when there is no such side in reach, so the key does
     * what it always does.
     */
    public static boolean key(Minecraft mc) {
        BlockHitResult hit = aim(mc);
        if (hit == null || !hit.getDirection().getAxis().isHorizontal()) return false;
        // Not linked, or Chromium not here yet: the key opens the screen that says so.
        if (!Link.linked() || !ChromiumFiles.ready()) return false;
        BlockPos at = hit.getBlockPos();
        Direction side = hit.getDirection();
        String dim = Chests.dimOf(mc.level);
        if (wall != null && wall.dim().equals(dim)) {
            if (wall.covers(at, side)) {
                close(null);
                return true;
            }
            if (wall.nextTo(at, side) && !wall.largest()) {
                size();
                return true;
            }
        }
        Wall next = Wall.one(dim, at, side);
        if (!free(mc.level, next)) {
            Toasts.show("wall", Toasts.Kind.WARN, "No room for a screen here", "Needs a flat, open wall");
            return true;
        }
        // In a new place it starts unshared.
        WallShare.gone();
        put(next);
        size();
        if (Desktop.alive()) Desktop.freeze(false);
        else Chromium.openDesktop();
        return true;
    }

    private static void size() {
        sizing = true;
        aimedAt = null;
        used();
        Toasts.show("wall", "Right-click it to use it", "Or beside it to make it bigger");
    }

    private static void put(Wall next) {
        wall = next;
        WallShare.changed();
        aimedAt = null;
        used();
        Desktop.resizeForWall(next);
    }

    /** The page was made for the screen that is up. */
    static void opened() {
        Desktop.resizeForWall(wall);
        used();
    }

    /** The SSC key alone: the page goes back to its panel and the screen goes away. */
    public static void toPanel() {
        if (wall == null) return;
        drop();
        Desktop.freeze(false);
    }

    /** Takes the screen down and leaves the page as it is. */
    static void drop() {
        wall = null;
        sizing = false;
        aimedAt = null;
        preview = null;
        WallShare.gone();
    }

    /** Takes the screen down and closes its page. {@code why}: said in a toast, when the player did not ask for it. */
    static void close(String why) {
        if (wall == null) return;
        Minecraft mc = Minecraft.getInstance();
        drop();
        Desktop.close();
        if (mc.gui.screen() instanceof WallScreen) mc.gui.setScreen(null);
        if (why != null) Toasts.show("wall", "SSC screen closed", why);
    }

    /** On leaving a server: the page is closed with the desktop. */
    public static void left() {
        drop();
        WallShare.left();
    }

    // ---------- right-click ----------

    /** Whether a right-click now is for the screen, so the game must not also place a block or open a chest. */
    public static boolean takesClick() {
        if (wall == null) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !target(mc)) return false;
        clicked = true;
        return true;
    }

    /** Looking at the screen, or beside it while resizing. */
    private static boolean target(Minecraft mc) {
        BlockHitResult hit = aim(mc);
        if (hit == null || !wall.dim().equals(Chests.dimOf(mc.level))) return false;
        return wall.covers(hit.getBlockPos(), hit.getDirection())
                || sizing && !wall.largest() && wall.nextTo(hit.getBlockPos(), hit.getDirection());
    }

    private static void click(Minecraft mc) {
        BlockHitResult hit = aim(mc);
        if (hit == null) return;
        if (wall.covers(hit.getBlockPos(), hit.getDirection())) {
            use(mc);
            return;
        }
        Wall next = grown(mc, hit);
        if (next == null) {
            Toasts.show("wall", Toasts.Kind.WARN, "No room for a bigger screen", "Needs a flat, open wall");
            return;
        }
        put(next);
        if (next.largest()) sizing = false;
    }

    /** Gives the page the cursor. */
    private static void use(Minecraft mc) {
        sizing = false;
        used();
        // The page never came: a click asks for it again.
        if (Desktop.alive() && !Desktop.drawn() && Desktop.slow()) {
            Desktop.reloadPage();
            return;
        }
        if (Desktop.alive()) mc.gui.setScreen(new WallScreen());
    }

    private static Wall grown(Minecraft mc, BlockHitResult hit) {
        return wall.grown(hit.getBlockPos(), hit.getDirection(), w -> free(mc.level, w));
    }

    /** The block side looked at, or null. */
    private static BlockHitResult aim(Minecraft mc) {
        if (mc.player == null || mc.level == null) return null;
        HitResult hit = mc.player.pick(REACH, 1f, false);
        return hit instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK ? b : null;
    }

    /** Every block has a full side to sit on, and nothing solid right in front of it. */
    static boolean free(Level level, Wall w) {
        Direction face = w.face();
        for (BlockPos b : w.blocks()) {
            BlockPos front = b.relative(face);
            if (!level.getBlockState(b).isFaceSturdy(level, b, face)) return false;
            if (level.getBlockState(front).isFaceSturdy(level, front, face.getOpposite())) return false;
        }
        return true;
    }

    // ---------- every tick ----------

    public static void tick(Minecraft mc) {
        WallShare.tick(mc);
        if (wall == null) {
            clicked = false;
            return;
        }
        if (mc.player == null || mc.level == null) return;
        boolean down = mc.gui.screen() == null && mc.options.keyUse.isDown();
        boolean pressed = !wasDown && (down || clicked);
        wasDown = down;
        clicked = false;
        // A click on someone standing in front is for them.
        if (pressed && mc.gui.screen() == null && !(mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult) && target(mc)) click(mc);
        if (wall == null) return;

        // An app or a deposit holding the page counts as using it.
        if (AppActions.acting() != null || Desktop.hidden() || Desktop.pendingAsk() != null) used();
        if (System.currentTimeMillis() - usedAt > IDLE_MS) {
            close("Nobody used it for 2 minutes");
            return;
        }
        if (!wall.dim().equals(Chests.dimOf(mc.level))) {
            close("You left it behind");
            return;
        }
        if (++checkIn < 20) return;
        checkIn = 0;
        if (wall.distanceSq(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ()) > LEAVE * LEAVE) close("You moved too far away");
        else if (!free(mc.level, wall)) close("The wall behind it changed");
    }

    // ---------- drawing ----------

    /** LevelRenderEvents.COLLECT_SUBMITS. */
    public static void render(LevelRenderContext ctx) {
        // Nothing of SSC may be in a deposit's screenshot, the screens of others included.
        if (Desktop.hidden()) return;
        Minecraft mc = Minecraft.getInstance();
        Vec3 cam = mc.gameRenderer.mainCamera().position();
        WallShare.render(ctx, cam);
        if (wall == null || mc.level == null || !wall.dim().equals(Chests.dimOf(mc.level))) return;
        if (Desktop.drawn()) WallPaint.picture(ctx, wall, cam, Desktop.browser().texture().id());
        else WallPaint.cover(ctx, wall, cam, Desktop.alive() && Desktop.slow() ? "Right-click to try again" : "Loading SSC");
        if (!sizing || mc.gui.screen() != null) return;
        BlockHitResult hit = aim(mc);
        if (hit == null || !wall.nextTo(hit.getBlockPos(), hit.getDirection())) return;
        if (!hit.getBlockPos().equals(aimedAt)) {
            aimedAt = hit.getBlockPos().immutable();
            preview = grown(mc, hit);
        }
        if (preview != null) WallPaint.outline(ctx, preview, cam, Sk.ACCENT);
    }
}
