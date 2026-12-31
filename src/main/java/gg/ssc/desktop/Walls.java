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
 * block. Sneak and the SSC key puts one up, a right-click elsewhere on the wall
 * stretches it to there, one on it gives the page the cursor, and one while
 * sneaking cuts it smaller. Only drawn: no block changes and the Minecraft server
 * hears nothing. Costs nothing while there is no screen. Game thread.
 */
public final class Walls {
    private Walls() {}

    /** How far a player can put up or click a screen, in blocks. */
    private static final double REACH = 16;
    /** Farther than this from the screen, it closes. */
    static final double LEAVE = 32;
    /** So does one nobody used for this long. */
    private static final long IDLE_MS = 2 * 60_000;
    /** Blocks of one wall looked at in a check that repeats; a bigger wall takes turns. */
    private static final int MOST_CHECKED = 2048;

    private static Wall wall;
    /** Just put up or picked for resizing: a right-click elsewhere on its wall makes it bigger. */
    private static boolean sizing;
    private static long usedAt;
    private static int checkIn;
    // Right-click: whether it was down last tick, and whether the game passed one on since.
    private static boolean wasDown, clicked;
    // How it would stretch to where the player is looking, worked out once per side looked at.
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
            if (wall.nextTo(at, side)) {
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
        Toasts.show("wall", "Right-click it to use it", "Wall: bigger, Sneak: smaller");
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
        Watch.leave();
    }

    // ---------- right-click ----------

    /** Whether a right-click now is for the screen, so the game must not also place a block or open a chest. */
    public static boolean takesClick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !target(mc) && WallShare.watchable(mc) == null) return false;
        clicked = true;
        return true;
    }

    /** Looking at the screen, or elsewhere on its wall while resizing. */
    private static boolean target(Minecraft mc) {
        if (wall == null) return false;
        BlockHitResult hit = aim(mc);
        if (hit == null || !wall.dim().equals(Chests.dimOf(mc.level))) return false;
        return wall.covers(hit.getBlockPos(), hit.getDirection())
                || sizing && wall.stretched(hit.getBlockPos(), hit.getDirection()) != null;
    }

    private static void click(Minecraft mc) {
        BlockHitResult hit = aim(mc);
        if (hit == null) return;
        if (wall.covers(hit.getBlockPos(), hit.getDirection())) {
            Wall smaller = smaller(mc, hit);
            if (smaller == null) {
                use(mc);
                return;
            }
            put(smaller);
            if (!sizing) size();
            return;
        }
        Wall next = bigger(mc, hit);
        if (next == null) {
            Wall wanted = wall.stretched(hit.getBlockPos(), hit.getDirection());
            boolean room = Wall.allowed(wanted.face(), wanted.height(), wanted.width());
            Toasts.show("wall", Toasts.Kind.WARN, "No room for a bigger screen", room ? "Needs a flat, open wall" : Wall.MOST + " blocks is the most");
            return;
        }
        put(next);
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

    /** Stretched to the side looked at; null when it has no room for that. */
    private static Wall bigger(Minecraft mc, BlockHitResult hit) {
        Wall next = wall.stretched(hit.getBlockPos(), hit.getDirection());
        return next != null && Wall.allowed(next.face(), next.height(), next.width()) && free(mc.level, next) ? next : null;
    }

    /** What a sneaking player's click on the screen leaves of it; null when they don't sneak or it is one block. */
    private static Wall smaller(Minecraft mc, BlockHitResult hit) {
        if (!mc.player.isShiftKeyDown()) return null;
        Direction face = wall.face();
        Vec3 at = hit.getLocation();
        Wall.Spot spot = wall.hit(at.x + face.getStepX(), at.y, at.z + face.getStepZ(), -face.getStepX(), 0, -face.getStepZ());
        return spot == null ? null : wall.cut(spot);
    }

    /** The block side looked at, or null. */
    static BlockHitResult aim(Minecraft mc) {
        if (mc.player == null || mc.level == null) return null;
        HitResult hit = mc.player.pick(REACH, 1f, false);
        return hit instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK ? b : null;
    }

    /** Every block has a full side to sit on, and nothing solid right in front of it. */
    private static boolean free(Level level, Wall w) {
        return free(level, w, 0, 1);
    }

    /** The same for a check once a second: a big wall is gone through over several of them. */
    static boolean stillFree(Level level, Wall w) {
        int step = 1 + (w.height() * w.width() - 1) / MOST_CHECKED;
        return free(level, w, (int) (System.currentTimeMillis() / 1000 % step), step);
    }

    private static boolean free(Level level, Wall w, int first, int step) {
        Direction face = w.face();
        for (int i = first; i < w.height() * w.width(); i += step) {
            BlockPos b = w.block(i % w.width(), i / w.width()), front = b.relative(face);
            // The far end of a big screen can be out of view: nothing to see there, and no sign it changed.
            if (!level.hasChunk(b.getX() >> 4, b.getZ() >> 4)) continue;
            if (!level.getBlockState(b).isFaceSturdy(level, b, face)) return false;
            if (level.getBlockState(front).isFaceSturdy(level, front, face.getOpposite())) return false;
        }
        return true;
    }

    // ---------- every tick ----------

    public static void tick(Minecraft mc) {
        WallShare.tick(mc);
        Watch.tick(mc, WallShare.nearest());
        if (mc.player == null || mc.level == null) return;
        boolean down = mc.gui.screen() == null && mc.options.keyUse.isDown();
        boolean pressed = !wasDown && (down || clicked);
        wasDown = down;
        clicked = false;
        // A click on someone standing in front is for them.
        if (pressed && mc.gui.screen() == null && !(mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult)) {
            if (target(mc)) click(mc);
            else {
                WallShare.Other other = WallShare.watchable(mc);
                if (other != null) Watch.toggle(other);
            }
        }
        if (wall == null) return;

        // An app or a deposit holding the page counts as using it.
        if (Watch.playing() || AppActions.acting() != null || Desktop.hidden() || Desktop.pendingAsk() != null) used();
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
        else if (!stillFree(mc.level, wall)) close("The wall behind it changed");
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
        double layer = 0;
        for (WebPage site : WebPage.shown()) {
            var page = Desktop.browser().texture();
            var picture = site.picture();
            layer += 0.4;
            WallPaint.under(ctx, wall, cam, picture == null ? null : picture.id(), site.at(), page.width(), page.height(), layer);
        }
        if (Desktop.drawn()) WallPaint.picture(ctx, wall, cam, Desktop.browser().texture().id());
        else WallPaint.cover(ctx, wall, cam, Desktop.alive() && Desktop.slow() ? "Right-click to try again" : "Loading SSC");
        if (mc.player == null || mc.gui.screen() != null || !sizing && !mc.player.isShiftKeyDown()) return;
        BlockHitResult hit = aim(mc);
        if (hit == null) return;
        if (wall.covers(hit.getBlockPos(), hit.getDirection())) {
            Wall smaller = smaller(mc, hit);
            if (smaller != null) WallPaint.outline(ctx, smaller, cam, Sk.ACCENT);
            return;
        }
        if (!sizing || wall.stretched(hit.getBlockPos(), hit.getDirection()) == null) return;
        if (!hit.getBlockPos().equals(aimedAt)) {
            aimedAt = hit.getBlockPos().immutable();
            preview = bigger(mc, hit);
        }
        if (preview != null) WallPaint.outline(ctx, preview, cam, Sk.ACCENT);
    }
}
