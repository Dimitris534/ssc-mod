package gg.ssc.desktop;

import com.mojang.blaze3d.platform.InputConstants;
import gg.ssc.Config;
import gg.ssc.SscClient;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Dev builds only, with SSC_WALL_PREVIEW set: in a singleplayer world, puts up a
 * block screen, grows it, uses it and closes it through the real keys and clicks,
 * logs "[WALL]" lines, saves screenshots to run/screenshots, then quits. With
 * SSC_WALL_PREVIEW=share it checks sharing instead (WallSharePreview), and with
 * =web SSC Browser (WebPreview).
 */
public final class WallPreview {
    private WallPreview() {}

    private record Step(int ticks, BooleanSupplier early, Runnable run) {}

    private static final List<Step> STEPS = new ArrayList<>();
    static final Minecraft mc = Minecraft.getInstance();
    static final int Y = 200;
    private static int at = -1, wait;
    private static int failed;

    static void then(int ticks, Runnable run) {
        STEPS.add(new Step(ticks, () -> false, run));
    }

    /** Waits for something, for so many ticks at most, and checks that it came. */
    static void await(int ticks, String what, BooleanSupplier ok) {
        STEPS.add(new Step(ticks, ok, () -> check(what, ok.getAsBoolean())));
    }

    static void check(String what, boolean ok) {
        if (!ok) failed++;
        SscClient.LOG.info("[WALL] {} {}", ok ? "ok  " : "FAIL", what);
    }

    static void shot(String name) {
        Screenshot.grab(mc.gameDirectory, "wall-" + name + ".png", mc.gameRenderer.mainRenderTarget(), 1, t -> {});
    }

    static void look(double x, double y) {
        mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(x, y, 1));
    }

    static void stand(double x, double z) {
        server(() -> {
            var p = mc.getSingleplayerServer().getPlayerList().getPlayer(mc.player.getUUID());
            p.teleportTo(x, Y, z);
        });
    }

    static void server(Runnable r) {
        mc.getSingleplayerServer().execute(r);
    }

    /** Sneak and the SSC key, as a player presses them. */
    static void sneakKey(String what, Runnable after) {
        then(2, () -> mc.options.keyShift.setDown(true));
        then(4, () -> KeyMapping.click(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_I)));
        then(4, () -> mc.options.keyShift.setDown(false));
        then(2, () -> {
            SscClient.LOG.info("[WALL] {}: {}, screen {}, looking at {}", what, Walls.wall(), mc.gui.screen(), mc.player.pick(16, 1f, false).getLocation());
            after.run();
        });
    }

    static void rightClick(Runnable after) {
        then(4, () -> mc.options.keyUse.setDown(true));
        then(3, () -> mc.options.keyUse.setDown(false));
        then(4, after);
    }

    /** Where a point of the page (0 to 1) is on the game's own screen, in GUI pixels. */
    static double[] gui(double u, double v) {
        Wall w = Walls.wall();
        var camera = mc.gameRenderer.mainCamera();
        Vec3 cam = camera.position();
        Vector4f p = new Vector4f((float) (w.x(u * w.width(), 0) - cam.x), (float) (w.y(v * w.height()) - cam.y), (float) (w.z(u * w.width(), 0) - cam.z), 1);
        camera.getViewRotationProjectionMatrix(new Matrix4f()).transform(p);
        return new double[]{(p.x / p.w + 1) / 2 * mc.gui.screen().width, (1 - p.y / p.w) / 2 * mc.gui.screen().height};
    }

    static void press(double u, double v) {
        double[] g = gui(u, v);
        var e = new MouseButtonEvent(g[0], g[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        SscClient.LOG.info("[WALL] press {} {}", u, v);
        mc.gui.screen().mouseMoved(g[0], g[1]);
        mc.gui.screen().mouseClicked(e, false);
        mc.gui.screen().mouseReleased(e);
    }

    /** Frames a second, after long enough for the game's own once-a-second count. */
    static void fps(String when) {
        then(50, () -> SscClient.LOG.info("[WALL] fps {}: {}", when, mc.getFps()));
    }

    /** Sneak and right-click on the screen, at a point of it (0 to 1). */
    static void cut(double u, double v, Runnable after) {
        then(2, () -> mc.options.keyShift.setDown(true));
        then(8, () -> {
            Wall w = Walls.wall();
            mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(w.x(u * w.width(), 0), w.y(v * w.height()), w.z(u * w.width(), 0)));
        });
        rightClick(() -> {});
        then(1, () -> mc.options.keyShift.setDown(false));
        then(2, after);
    }

    static void size(int h, int w) {
        check(h + "x" + w, Walls.on() && Walls.wall().height() == h && Walls.wall().width() == w);
    }

    /** The wall and a floor in the air, and the player in front of it. */
    static void build() {
        then(0, () -> {
            Config.get().setToken(mc.getUser().getProfileId(), "preview");
            server(() -> {
                var level = mc.getSingleplayerServer().overworld();
                for (int x = -10; x <= 10; x++) {
                    for (int y = -1; y <= 10; y++) level.setBlockAndUpdate(new BlockPos(x, Y + y, 0), Blocks.SMOOTH_STONE.defaultBlockState());
                    for (int z = 1; z <= 50; z++) level.setBlockAndUpdate(new BlockPos(x, Y - 1, z), Blocks.OAK_PLANKS.defaultBlockState());
                }
            });
            stand(0.5, 7.5);
        });
        then(20, () -> {
            mc.options.enableVsync().set(false);
            mc.options.framerateLimit().set(260);
            // Its popup covers the bar over the screen.
            mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            // Nobody touches the mouse here, and the game would drop to 30 a second after a minute.
            mc.options.inactivityFpsLimit().set(net.minecraft.client.InactivityFpsLimit.MINIMIZED);
        });
        then(40, () -> look(0.5, Y + 2.5));
    }

    private static void own() {
        build();
        fps("without a screen");
        sneakKey("put up", () -> {
            size(1, 1);
            // Nothing below can pass without it.
            if (!Walls.on()) {
                shot("no-screen");
                at = STEPS.size() - 1;
            }
        });
        then(120, () -> {
            check("page drawn", Desktop.drawn());
            shot("1x1");
        });
        then(5, () -> look(1.5, Y + 2.5));
        then(5, () -> shot("preview"));
        rightClick(() -> size(1, 2));
        then(40, () -> shot("1x2"));
        cut(0.9, 0.5, () -> size(1, 1));
        then(2, () -> look(0.5, Y + 9.5));
        rightClick(() -> size(8, 1));
        then(40, () -> shot("8x1"));
        then(2, () -> look(9.5, Y + 9.5));
        rightClick(() -> size(8, 10));
        then(2, () -> look(-9.5, Y + 0.5));
        rightClick(() -> size(10, 20));
        then(40, () -> shot("10x20"));
        fps("10x20");
        // Each cut takes from another edge.
        cut(3.5 / 20, 0.5, () -> size(10, 16));
        cut(12.5 / 16, 0.5, () -> size(10, 12));
        cut(0.5, 1.5 / 10, () -> size(8, 12));
        cut(0.5, 6.5 / 8, () -> size(6, 12));
        then(2, () -> check("still being resized, not in use", mc.gui.screen() == null));
        then(40, () -> {
            SscClient.LOG.info("[WALL] {}", Walls.wall());
            shot("6x12");
        });
        then(2, () -> {
            Wall w = Walls.wall();
            look(w.x(w.width() / 2.0, 0), w.y(w.height() / 2.0));
        });
        rightClick(() -> check("cursor on the page", mc.gui.screen() instanceof WallScreen));
        then(10, () -> press(0.02, 0.03));
        then(6, () -> press(0.98, 0.97));
        then(6, () -> press(0.5, 0.8));
        then(6, () -> press(0.4, 0.33));
        then(10, () -> {
            for (char c : "diamond".toCharArray()) mc.gui.screen().charTyped(new CharacterEvent(c));
        });
        then(6, () -> {
            double[] g = gui(0.8, 0.45);
            mc.gui.screen().mouseScrolled(g[0], g[1], 0, -2);
        });
        // Chromium shuts a dropdown on scrolling, so not right after it.
        then(30, () -> press(0.32, 0.47));
        then(10, () -> shot("dropdown"));
        then(10, () -> press(0.32, 0.47));
        then(10, () -> shot("dropdown-2"));
        then(10, () -> shot("used"));
        fps("6x12 in use");
        then(2, () -> mc.gui.screen().keyPressed(new KeyEvent(InputConstants.KEY_ESCAPE, 0, 0)));
        then(5, () -> {
            check("Esc gives the game back and keeps the screen", mc.gui.screen() == null && Walls.on() && Desktop.alive());
            shot("frozen-a");
        });
        then(40, () -> shot("frozen-b"));
        fps("6x12 frozen");
        rightClick(() -> check("cursor back", mc.gui.screen() instanceof WallScreen));
        then(20, () -> Desktop.ask("Run a test question?", "Asked over the block screen.", yes -> check("question answered no", !yes)));
        then(5, () -> shot("question"));
        then(2, () -> mc.gui.screen().keyPressed(new KeyEvent(InputConstants.KEY_ESCAPE, 0, 0)));
        then(2, () -> check("Esc on a question keeps the cursor", mc.gui.screen() instanceof WallScreen));
        then(2, Desktop::hideForProof);
        then(5, () -> shot("hidden"));
        then(2, Desktop::reshow);
        then(5, () -> check("back after a deposit's screenshot", mc.gui.screen() instanceof WallScreen));
        then(2, () -> mc.gui.setScreen(null));
        then(5, () -> KeyMapping.click(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_I)));
        then(10, () -> check("the SSC key alone moves the page to its panel", !Walls.on() && mc.gui.screen() instanceof DesktopScreen));
        then(30, () -> shot("panel"));
        then(2, () -> {
            var g = mc.gui.screen();
            var e = new MouseButtonEvent(355.0 / 854 * g.width, 258.0 / 480 * g.height, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            g.mouseMoved(e.x(), e.y());
            g.mouseClicked(e, false);
            g.mouseReleased(e);
        });
        then(10, () -> shot("panel-dropdown"));
        fps("panel in use");
        then(2, () -> mc.gui.setScreen(null));
        then(5, () -> {
            check("panel closed its page", !Desktop.alive());
            look(0.5, Y + 2.5);
        });
        sneakKey("again", () -> size(1, 1));
        sneakKey("closed by the key", () -> check("sneak and the key on it closes it", !Walls.on() && !Desktop.alive()));
        sneakKey("again", () -> size(1, 1));
        then(5, () -> server(() -> mc.getSingleplayerServer().overworld().setBlockAndUpdate(new BlockPos(0, Y + 2, 0), Blocks.AIR.defaultBlockState())));
        then(30, () -> {
            check("closes when the wall breaks", !Walls.on());
            look(2.5, Y + 2.5);
        });
        sneakKey("again", () -> size(1, 1));
        then(5, () -> stand(0.5, 45.5));
        then(40, () -> check("closes when far away", !Walls.on()));
        then(2, () -> stand(0.5, 7.5));
        then(10, () -> look(2.5, Y + 2.5));
        sneakKey("again", () -> size(1, 1));
        then(5, () -> {
            try {
                var used = Walls.class.getDeclaredField("usedAt");
                used.setAccessible(true);
                used.setLong(null, System.currentTimeMillis() - 121_000);
            } catch (ReflectiveOperationException e) {
                check("usedAt", false);
            }
        });
        then(5, () -> check("closes after 2 minutes unused", !Walls.on() && !Desktop.alive()));
    }

    static {
        if ("share".equals(System.getenv("SSC_WALL_PREVIEW"))) WallSharePreview.steps();
        else if ("web".equals(System.getenv("SSC_WALL_PREVIEW"))) WebPreview.steps();
        else if ("discord".equals(System.getenv("SSC_WALL_PREVIEW"))) WebPreview.discord();
        else if ("watch".equals(System.getenv("SSC_WALL_PREVIEW"))) WatchPreview.steps();
        else own();
        then(5, () -> {
            SscClient.LOG.info("[WALL] done, {} failed", failed);
            mc.stop();
        });
    }

    public static void tick() {
        if (at == -1) {
            // The window has no focus while this runs: no pause menu over the test.
            mc.options.pauseOnLostFocus = false;
            if (mc.level != null && mc.gui.screen() instanceof net.minecraft.client.gui.screens.PauseScreen) mc.gui.setScreen(null);
            if (mc.level == null || mc.player == null || mc.gui.screen() != null) return;
            at = 0;
            wait = 100;
        }
        if (at >= STEPS.size() || wait-- > 0 && !STEPS.get(at).early().getAsBoolean()) return;
        try {
            STEPS.get(at++).run().run();
        } catch (RuntimeException e) {
            failed++;
            SscClient.LOG.error("[WALL] FAIL step {}", at, e);
        }
        if (at < STEPS.size()) wait = STEPS.get(at).ticks();
    }
}
