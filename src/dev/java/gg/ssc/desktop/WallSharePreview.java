package gg.ssc.desktop;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.InputConstants;
import gg.ssc.Config;
import gg.ssc.SscClient;
import gg.ssc.mcef.McefTexture;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static gg.ssc.desktop.WallPreview.Y;
import static gg.ssc.desktop.WallPreview.check;
import static gg.ssc.desktop.WallPreview.cut;
import static gg.ssc.desktop.WallPreview.fps;
import static gg.ssc.desktop.WallPreview.look;
import static gg.ssc.desktop.WallPreview.mc;
import static gg.ssc.desktop.WallPreview.rightClick;
import static gg.ssc.desktop.WallPreview.server;
import static gg.ssc.desktop.WallPreview.shot;
import static gg.ssc.desktop.WallPreview.size;
import static gg.ssc.desktop.WallPreview.sneakKey;
import static gg.ssc.desktop.WallPreview.then;

/**
 * Dev builds only: block screens between players, with a stand-in player called
 * Riley who exists on this client alone. The API it runs against gives Riley a
 * screen on the wall to the left and shows this player's own shared picture on it.
 */
final class WallSharePreview {
    private WallSharePreview() {}

    private static final UUID RILEY = UUID.fromString("0f0f0f0f-1111-4111-8111-222222222222");
    private static RemotePlayer riley;

    @SuppressWarnings("unchecked")
    static <T> T field(Class<?> of, Object in, String name) {
        try {
            var f = of.getDeclaredField(name);
            f.setAccessible(true);
            return (T) f.get(in);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Whether Riley's screen is drawn, and with a picture or its cover. */
    private static String seen() {
        List<?> nearest = field(WallShare.class, null, "nearest");
        if (nearest.isEmpty()) return "nothing";
        return field(nearest.getFirst().getClass(), nearest.getFirst(), "texture") == null ? "cover" : "picture";
    }

    private static void sees(String what, String wanted) {
        String now = seen();
        check(what + ": " + now, now.equals(wanted));
    }

    /** The height of the picture on Riley's screen. */
    private static void height(int wanted) {
        List<?> nearest = field(WallShare.class, null, "nearest");
        McefTexture.Picture p = nearest.isEmpty() ? null : field(nearest.getFirst().getClass(), nearest.getFirst(), "texture");
        int now = p == null ? 0 : p.getPixels().getHeight();
        check("Riley's picture is " + now + " high", now == wanted);
    }

    /** Pictures the viewer side got in so many seconds: one number up is one picture. A few intervals long, as one more or less is luck. */
    private static void pace(int seconds, int least, int most) {
        long[] before = new long[1];
        then(0, () -> before[0] = number());
        then(seconds * 20, () -> {
            long n = number() - before[0];
            check("pictures in " + seconds + " s: " + n, n >= least && n <= most);
        });
    }

    private static Object first() {
        return WallSharePreview.<List<?>>field(WallShare.class, null, "nearest").getFirst();
    }

    private static long number() {
        List<?> nearest = field(WallShare.class, null, "nearest");
        return WallSharePreview.<Long>field(nearest.getFirst().getClass(), nearest.getFirst(), "picture");
    }

    /** The game thread's work for a picture that changed everywhere: reading the page, and painting it on a screen. */
    private static void cost() {
        var page = Desktop.browser().texture();
        List<?> nearest = field(WallShare.class, null, "nearest");
        Object other = nearest.getFirst();
        int size = WallShare.quality().size();
        Tiles.Grid grid = Tiles.grid(Walls.wall());
        List<Tiles.Tile> tiles = new ArrayList<>();
        for (int i = 0; i < grid.count(); i++) tiles.add(new Tiles.Tile(i % grid.columns(), i / grid.columns(), new int[size * size]));
        double[] ms = new double[2];
        try {
            var paint = WallShare.class.getDeclaredMethod("paint", other.getClass(), Tiles.Picture.class);
            paint.setAccessible(true);
            var picture = new Tiles.Picture(number(), size, tiles);
            for (int i = 0; i < 20; i++) {
                long a = System.nanoTime();
                page.read(0, 0, page.width(), page.height());
                long b = System.nanoTime();
                paint.invoke(null, other, picture);
                ms[0] = Math.max(ms[0], (b - a) / 1e6);
                ms[1] = Math.max(ms[1], (System.nanoTime() - b) / 1e6);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        SscClient.LOG.info("[WALL] {}: slowest of 20, reading {} ms, painting {} ms", WallShare.quality().name(), ms[0], ms[1]);
    }

    static void lookLeft() {
        mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(-10, Y + 5, 8));
    }

    static void clickShare() {
        click(2);
    }

    /** A button of the bar: 0 the speed, 1 the quality, 2 Share. */
    private static void click(int button) {
        int from = WallSharePreview.<int[]>field(WallScreen.class, mc.gui.screen(), "from")[button];
        var e = new MouseButtonEvent(from + 3, 12, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        mc.gui.screen().mouseClicked(e, false);
        mc.gui.screen().mouseReleased(e);
    }

    static void addRiley() {
        var profile = new GameProfile(RILEY, "Riley");
        Map<UUID, PlayerInfo> infos = field(ClientPacketListener.class, mc.getConnection(), "playerInfoMap");
        infos.put(RILEY, new PlayerInfo(profile, false));
        riley = new RemotePlayer(mc.level, profile);
        riley.setId(-4242);
        riley.setPos(-6, Y, 5);
        mc.level.addEntity(riley);
    }

    /** The wall on the left, for Riley's screen. */
    static void leftWall() {
        server(() -> {
            var level = mc.getSingleplayerServer().overworld();
            for (int z = 1; z <= 16; z++)
                for (int y = 0; y <= 10; y++) level.setBlockAndUpdate(new BlockPos(-11, Y + y, z), Blocks.SMOOTH_STONE.defaultBlockState());
        });
    }

    static void steps() {
        WallPreview.build();
        then(0, () -> {
            // The stand-in API reads who is calling from the token.
            Config.get().shareEvery = 2000;
            Config.get().shareHeight = 480;
            Config.get().setToken(mc.getUser().getProfileId(), mc.getUser().getProfileId().toString());
            leftWall();
            addRiley();
        });
        sneakKey("put up", () -> size(1, 1));
        then(20, () -> look(5.5, Y + 7.5));
        rightClick(() -> size(6, 6));
        then(2, () -> look(-5.5, Y + 7.5));
        rightClick(() -> size(6, 12));
        then(20, WallSharePreview::lookLeft);
        then(240, () -> {
            sees("Riley's screen before sharing", "cover");
            shot("riley-cover");
            look(0.5, Y + 3);
        });
        rightClick(() -> check("cursor on the page", mc.gui.screen() instanceof WallScreen));
        fps("not shared");
        then(2, () -> {
            clickShare();
            check("shared by the button", WallShare.shared());
        });
        then(10, () -> shot("sharing"));
        // The list comes every 10 seconds, the go-ahead for pictures every 5.
        then(200, () -> {});
        fps("shared and watched");
        then(150, () -> {
            sees("Riley's screen while shared", "picture");
            height(480);
        });
        pace(5, 2, 3);
        then(0, WallSharePreview::cost);
        then(0, () -> {
            click(1);
            click(0);
            click(0);
            check("high quality, twice a second", WallShare.quality().height() == 720 && WallShare.every() == 500);
        });
        // The new speed reaches viewers with their next list.
        then(230, () -> {
            height(720);
            shot("sharing-high");
        });
        pace(5, 7, 11);
        fps("high quality, twice a second");
        then(0, WallSharePreview::cost);
        then(0, () -> {
            click(1);
            click(0);
            check("low quality, every 5 seconds", WallShare.quality().height() == 360 && WallShare.every() == 5000);
        });
        then(230, () -> {
            height(360);
            shot("sharing-low");
        });
        pace(15, 2, 4);
        then(0, () -> {
            click(1);
            click(0);
            check("back to normal", WallShare.quality() == Tiles.NORMAL && WallShare.every() == 2000);
        });
        then(230, () -> {
            height(480);
            mc.gui.screen().keyPressed(new KeyEvent(InputConstants.KEY_ESCAPE, 0, 0));
        });
        cut(7.5 / 12, 0.5, () -> size(6, 7));
        cut(0.5, 5.5 / 6, () -> size(5, 7));
        then(2, WallSharePreview::lookLeft);
        then(260, () -> {
            sees("Riley's screen in another shape", "picture");
            // Four columns of tiles by three rows.
            height(480);
            Wall theirs = WallSharePreview.<Wall>field(first().getClass(), first(), "wall");
            McefTexture.Picture p = field(first().getClass(), first(), "texture");
            check("Riley's 5x7 screen: " + theirs + ", " + (p == null ? 0 : p.getPixels().getWidth()) + " wide",
                    theirs.height() == 5 && theirs.width() == 7 && p != null && p.getPixels().getWidth() == 640);
        });
        then(30, () -> {
            shot("riley-live");
            SscClient.LOG.info("[WALL] frozen now");
        });
        then(2, Desktop::hideForProof);
        then(5, () -> shot("riley-hidden"));
        then(2, Desktop::reshow);
        then(5, () -> {
            clickShare();
            check("sharing stopped by the button", !WallShare.shared());
            mc.gui.setScreen(null);
        });
        then(240, () -> {
            sees("Riley's screen after sharing", "cover");
            mc.level.removeEntity(riley.getId(), Entity.RemovalReason.DISCARDED);
        });
        then(25, () -> sees("Riley's screen once Riley left", "nothing"));
        then(110, () -> check("SSC no longer knows the screen", !WallSharePreview.<Boolean>field(WallShare.class, null, "told")));
        then(2, () -> Walls.close(null));
        fps("no screen");
    }
}
