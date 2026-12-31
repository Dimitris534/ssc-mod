package gg.ssc.desktop;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import gg.ssc.mcef.McefTexture;
import gg.ssc.world.Chests;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Block screens between players (ADR-0075). While the player's own screen is up
 * and someone is near it, SSC is told where it is and who is near; its picture
 * goes along only after the player presses Share, and only while someone looks.
 * The screens of others nearby are drawn with a cover, or that picture. State is
 * the game thread's; calls run on ssc-io, one of each kind at a time.
 */
final class WallShare {
    private WallShare() {}

    /** Who is near a screen, in blocks from it. */
    private static final double NEAR = 48;
    /** The farthest an owner can be from their screen, and a bit for lag. */
    private static final double OWNER = Walls.LEAVE + 8;
    private static final int MOST_DRAWN = 8;
    private static final int TELL_TICKS = 100, LOOK_TICKS = 200, CHECK_TICKS = 20, REST_TICKS = 600;
    private static final int MOST_ANSWER = 2_000_000;
    private static final int TICK_MS = 50;
    /** How often the player's screen can send a picture, in the order the button goes through them. */
    static final List<Integer> SPEEDS = List.of(5000, 2000, 1000, 500);
    /** The usual speed, and the fastest for any screen but the nearest: every call waits its turn on ssc-io. */
    private static final int USUAL = 2000;

    private interface Call<T> {
        T run() throws IOException;
    }

    /** The answer, or null without one. SSC forgets a quiet screen by itself, so a failed call needs no more than another later. */
    private static <T> T ask(Call<T> call) {
        try {
            return call.run();
        } catch (IOException e) {
            return null;
        }
    }

    private static String token() {
        return Config.get().token(Minecraft.getInstance().getUser().getProfileId());
    }

    // ---------- the player's own screen ----------

    private static boolean shared;
    /** SSC knows of the screen, and must hear when it is gone. */
    private static boolean told;
    /** Someone asked SSC for the picture a moment ago. */
    private static boolean watched;
    /** SSC's name for the screen; another one means it starts without a picture. */
    private static String id;
    /** Tiles SSC does not have yet, a bit each. */
    private static long unsent;
    private static boolean telling, sending;
    private static int tellIn, sendIn;
    /** Goes up when the screen goes away, so answers about it that come later are dropped. */
    private static int screen;

    static boolean shared() {
        return shared;
    }

    static void share(boolean on) {
        shared = on;
        unsent = 0;
        id = null;
        watched = false;
        tellIn = 0;
    }

    static int every() {
        int ms = Config.get().shareEvery;
        return SPEEDS.contains(ms) ? ms : USUAL;
    }

    static Tiles.Quality quality() {
        return Tiles.quality(Config.get().shareHeight);
    }

    static void nextSpeed() {
        Config c = Config.get();
        c.shareEvery = SPEEDS.get((SPEEDS.indexOf(every()) + 1) % SPEEDS.size());
        c.save();
        sendIn = 0;
        // Viewers' games ask as often as SSC tells them to.
        tellIn = 0;
    }

    static void nextQuality() {
        Config c = Config.get();
        c.shareHeight = Tiles.QUALITIES.get((Tiles.QUALITIES.indexOf(quality()) + 1) % Tiles.QUALITIES.size()).height();
        c.save();
        // Tiles of two sizes don't go together: all of it again.
        unsent = -1;
        sendIn = 0;
    }

    /** The screen was put up or resized: SSC hears at once. */
    static void changed() {
        tellIn = 0;
    }

    /** The screen is gone. */
    static void gone() {
        shared = false;
        watched = false;
        unsent = 0;
        id = null;
        screen++;
        if (told) forget();
    }

    private static void forget() {
        told = false;
        String token = token();
        if (token != null) Worker.run(() -> ask(() -> Api.call(Api.live(), "DELETE", "/wall", null, token, null)));
    }

    /** Real players in view, near a screen if one is given. The server's characters are not in the player list. */
    private static List<UUID> players(Minecraft mc, Wall near) {
        List<UUID> out = new ArrayList<>();
        for (AbstractClientPlayer p : mc.level.players())
            if (p != mc.player && out.size() < 100 && mc.getConnection().getPlayerInfo(p.getUUID()) != null
                    && (near == null || near.distanceSq(p.getX(), p.getEyeY(), p.getZ()) < NEAR * NEAR)) out.add(p.getUUID());
        return out;
    }

    private static void tell(Minecraft mc, Wall wall) {
        List<UUID> near = players(mc, wall);
        String token = token();
        if (near.isEmpty() || token == null) {
            // Nobody to show it to: SSC has no reason to know.
            if (told) forget();
            watched = false;
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("dim", wall.dim());
        body.addProperty("x", wall.corner().getX());
        body.addProperty("y", wall.corner().getY());
        body.addProperty("z", wall.corner().getZ());
        body.addProperty("face", wall.face().getName());
        body.addProperty("height", wall.height());
        body.addProperty("width", wall.width());
        body.addProperty("shared", shared);
        body.addProperty("every", every());
        JsonArray uuids = new JsonArray();
        near.forEach(u -> uuids.add(u.toString()));
        body.add("near", uuids);
        JsonObject watch = Watch.state();
        if (watch != null) body.add("watch", watch);
        told = true;
        telling = true;
        int about = screen;
        boolean asShared = shared;
        Worker.run(() -> {
            Api.Reply r = ask(() -> Api.call(Api.live(), "PUT", "/wall", body, token, null));
            Worker.toGame(() -> {
                telling = false;
                if (r == null || !r.ok()) {
                    // Offline, or an SSC that does not know block screens yet.
                    tellIn = REST_TICKS;
                    return;
                }
                if (about != screen || !shared || !asShared) return;
                String now = r.body().get("id").getAsString();
                watched = r.body().get("watched").getAsBoolean();
                // A picture SSC has nothing of yet goes whole.
                if (!now.equals(id) || r.body().get("tiles").getAsInt() == 0) unsent = -1;
                id = now;
            });
        });
    }

    /** A tile cut from the page, before it is made small. */
    private record Cut(int at, int[] pixels, int w, int h) {}

    /** Sends the tiles painted since last time. */
    private static void send(Wall wall) {
        var browser = Desktop.browser();
        McefTexture texture = browser.texture();
        String token = token();
        Tiles.Grid grid = Tiles.grid(wall);
        int columns = grid.columns(), rows = grid.rows();
        browser.tiles(columns, rows);
        unsent = (unsent | browser.takePainted() | WebPage.takePainted(grid)) & grid.all();
        // Right after resizing, the page still has its old shape.
        Wall.Page page = Desktop.wallPage(wall);
        if (unsent == 0 || token == null || texture.width() != page.width() || texture.height() != page.height()) return;
        List<Cut> cuts = new ArrayList<>();
        for (int i = 0; i < grid.count(); i++) {
            if ((unsent >> i & 1) == 0) continue;
            int x = i % columns * texture.width() / columns, right = (i % columns + 1) * texture.width() / columns;
            int y = i / columns * texture.height() / rows, bottom = (i / columns + 1) * texture.height() / rows;
            int[] pixels = texture.read(x, y, right - x, bottom - y);
            WebPage.fill(pixels, x, y, right - x, bottom - y);
            cuts.add(new Cut(i, pixels, right - x, bottom - y));
        }
        unsent = 0;
        sending = true;
        int about = screen;
        Tiles.Quality quality = quality();
        Worker.run(() -> {
            long left = 0;
            try {
                ByteBuffer out = Tiles.start(grid, quality);
                for (Cut c : cuts) {
                    byte[] jpeg = Tiles.jpeg(Tiles.fit(c.pixels(), c.w(), c.h(), quality.size()), quality);
                    if (!Tiles.add(out, c.at() % columns, c.at() / columns, jpeg)) left |= 1L << c.at();
                }
                byte[] body = Arrays.copyOf(out.array(), out.position());
                if (Api.bytes(Api.live(), "PUT", "/wall/tiles", body, token, 0).status() != 200) left = -1;
            } catch (IOException e) {
                left = -1;
            }
            long again = left;
            Worker.toGame(() -> {
                sending = false;
                if (about == screen) unsent |= again;
            });
        });
    }

    // ---------- the screens of others ----------

    static final class Other {
        final String id;
        final Wall wall;
        final String owner;
        final UUID ownerId;
        boolean shared;
        /** The video its owner watches with others, or null. */
        String video;
        /** How often its owner sends a picture, in milliseconds. */
        int every = USUAL;
        /** Ticks until its picture is asked for again. */
        int askIn;
        boolean asking;
        /** The number of the picture it shows. */
        long picture;
        McefTexture.Picture texture;
        Identifier textureId;

        Other(String id, Wall wall, String owner, UUID ownerId) {
            this.id = id;
            this.wall = wall;
            this.owner = owner;
            this.ownerId = ownerId;
        }

        /** Back to the cover. */
        void drop() {
            if (texture != null) Minecraft.getInstance().getTextureManager().release(textureId);
            texture = null;
            picture = 0;
        }
    }

    private static final Map<String, Other> OTHERS = new HashMap<>();
    /** Those to draw. */
    private static List<Other> nearest = List.of();
    private static boolean looking;
    private static int lookIn, checkIn;
    private static String etag;
    /** Goes up on leaving a server, so an answer from before is dropped. */
    private static int visit;

    /** On leaving a server. */
    static void left() {
        gone();
        clear();
        visit++;
        lookIn = 0;
    }

    private static void clear() {
        OTHERS.values().forEach(Other::drop);
        OTHERS.clear();
        nearest = List.of();
        etag = null;
    }

    private static void look(Minecraft mc) {
        String token = token();
        if (token == null || players(mc, null).isEmpty()) {
            clear();
            return;
        }
        looking = true;
        int from = visit;
        String had = etag;
        Worker.run(() -> {
            Api.Reply r = ask(() -> Api.call(Api.live(), "GET", "/walls", null, token, had));
            Worker.toGame(() -> {
                looking = false;
                if (from != visit || r != null && r.status() == 304) return;
                if (r == null || !r.ok()) {
                    clear();
                    lookIn = REST_TICKS;
                    return;
                }
                etag = r.etag();
                listed(r.body());
            });
        });
    }

    private static void listed(JsonObject body) {
        Map<String, Other> now = new HashMap<>();
        for (JsonElement e : body.getAsJsonArray("walls")) {
            JsonObject o = e.getAsJsonObject();
            Direction face = Direction.byName(o.get("face").getAsString());
            int height = o.get("height").getAsInt(), width = o.get("width").getAsInt();
            if (face == null || !Wall.allowed(face, height, width)) continue;
            Wall wall = new Wall(o.get("dim").getAsString(),
                    new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt()), face, height, width);
            String id = o.get("id").getAsString();
            Other known = OTHERS.get(id);
            if (known != null && known.wall.equals(wall)) OTHERS.remove(id);
            else known = new Other(id, wall, o.get("owner").getAsString(), uuid(o.get("ownerUuid").getAsString()));
            known.shared = o.get("shared").getAsBoolean();
            known.video = o.has("video") && o.get("video").isJsonPrimitive() ? o.get("video").getAsString() : null;
            if (!known.shared || known.video != null) known.drop();
            // SSC before this setting doesn't say.
            known.every = o.has("every") ? Math.clamp(o.get("every").getAsInt(), SPEEDS.getLast(), SPEEDS.getFirst()) : USUAL;
            now.put(id, known);
        }
        // What is left was closed, or has another place or shape and starts over.
        OTHERS.values().forEach(Other::drop);
        OTHERS.clear();
        OTHERS.putAll(now);
        nearest = List.of();
        checkIn = 0;
    }

    /** SSC writes UUIDs without dashes. */
    private static UUID uuid(String plain) {
        return UUID.fromString(plain.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
    }

    /**
     * Which of them to draw. The wall has to stand here and its owner has to be in
     * view beside it, whatever SSC was told, so nobody can put a screen up where
     * they are not.
     */
    private static void check(Minecraft mc) {
        String dim = Chests.dimOf(mc.level);
        Vec3 eye = mc.player.getEyePosition();
        List<Other> near = new ArrayList<>();
        for (Other o : OTHERS.values()) {
            Player owner = mc.level.getPlayerByUUID(o.ownerId);
            if (o.wall.dim().equals(dim) && owner != null
                    && o.wall.distanceSq(owner.getX(), owner.getEyeY(), owner.getZ()) < OWNER * OWNER
                    && o.wall.distanceSq(eye.x, eye.y, eye.z) < NEAR * NEAR
                    && Walls.stillFree(mc.level, o.wall)) near.add(o);
        }
        near.sort(Comparator.comparingDouble(o -> o.wall.distanceSq(eye.x, eye.y, eye.z)));
        nearest = near.subList(0, Math.min(MOST_DRAWN, near.size()));
    }

    static List<Other> nearest() {
        return nearest;
    }

    /** The screen with a video the player looks at, or null. Sneaking, a click stays the game's. */
    static Other watchable(Minecraft mc) {
        if (nearest.isEmpty() || mc.player == null || mc.player.isShiftKeyDown()) return null;
        BlockHitResult hit = Walls.aim(mc);
        if (hit == null) return null;
        for (Other o : nearest) if (o.video != null && o.wall.covers(hit.getBlockPos(), hit.getDirection())) return o;
        return null;
    }

    /** In front of the player, who is in front of it. */
    private static boolean inView(Minecraft mc, Wall w) {
        Vec3 eye = mc.player.getEyePosition(), looks = mc.player.getLookAngle();
        if ((w.x(0, 0) - eye.x) * w.face().getStepX() + (w.z(0, 0) - eye.z) * w.face().getStepZ() > 0) return false;
        // When any of it is, so is a corner.
        for (int across : new int[]{0, w.width()})
            for (int down : new int[]{0, w.height()})
                if ((w.x(across, 0) - eye.x) * looks.x + (w.y(down) - eye.y) * looks.y + (w.z(across, 0) - eye.z) * looks.z > 0) return true;
        return false;
    }

    private static void fetch(Other o) {
        String token = token();
        if (token == null) return;
        o.asking = true;
        String path = "/walls/" + o.id + "/tiles?since=" + o.picture;
        Tiles.Grid grid = Tiles.grid(o.wall);
        Worker.run(() -> {
            Api.Bytes r = ask(() -> Api.bytes(Api.live(), "GET", path, null, token, MOST_ANSWER));
            Tiles.Picture got = r != null && r.status() == 200 ? Tiles.read(r.body(), grid) : null;
            Worker.toGame(() -> {
                o.asking = false;
                if (OTHERS.get(o.id) != o) return;
                if (r != null && r.status() == 404) {
                    // Not shared any more, or closed: SSC says which.
                    o.shared = false;
                    o.drop();
                    lookIn = 0;
                } else if (got != null && o.shared) paint(o, got);
            });
        });
    }

    private static void paint(Other o, Tiles.Picture got) {
        Tiles.Grid grid = Tiles.grid(o.wall);
        int size = got.size(), height = size * grid.rows();
        // Its owner picked another quality.
        if (o.texture != null && o.texture.getPixels().getHeight() != height) o.drop();
        if (o.texture == null) {
            // The first answer, in this quality, has every tile there is.
            o.texture = new McefTexture.Picture(grid.columns() * size, height);
            o.texture.smooth(true);
            o.textureId = Identifier.fromNamespaceAndPath("ssc", "wall/" + o.id);
            Minecraft.getInstance().getTextureManager().register(o.textureId, o.texture);
        }
        NativeImage image = o.texture.getPixels();
        for (Tiles.Tile t : got.tiles())
            for (int i = 0; i < t.pixels().length; i++)
                image.setPixelABGR(t.column() * size + i % size, t.row() * size + i / size, t.pixels()[i]);
        o.texture.upload();
        o.picture = got.number();
    }

    // ---------- every tick and frame ----------

    static void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.getConnection() == null) return;
        Wall wall = Walls.wall();
        if (wall != null) {
            if (--tellIn <= 0 && !telling) {
                tellIn = TELL_TICKS;
                tell(mc, wall);
            }
            if (--sendIn <= 0 && !sending && shared && watched && Desktop.drawn()) {
                sendIn = every() / TICK_MS;
                send(wall);
            }
        }
        if (--lookIn <= 0 && !looking) {
            lookIn = LOOK_TICKS;
            look(mc);
        }
        if (OTHERS.isEmpty()) return;
        if (--checkIn <= 0) {
            checkIn = CHECK_TICKS;
            check(mc);
        }
        // The nearest one as often as its owner sends, the rest at the usual speed at most.
        boolean first = true;
        for (Other o : nearest) {
            if (!o.shared || o.video != null || !inView(mc, o.wall)) continue;
            int every = first ? o.every : Math.max(USUAL, o.every);
            first = false;
            if (--o.askIn > 0 || o.asking) continue;
            o.askIn = every / TICK_MS;
            fetch(o);
        }
    }

    static void render(LevelRenderContext ctx, Vec3 cam) {
        for (Other o : nearest) {
            Identifier video = Watch.picture(o);
            if (video != null) WallPaint.picture(ctx, o.wall, cam, video);
            else if (o.video != null) WallPaint.cover(ctx, o.wall, cam, Watch.cover(o));
            else if (o.texture != null) WallPaint.picture(ctx, o.wall, cam, o.textureId);
            else WallPaint.cover(ctx, o.wall, cam, o.owner + "'s screen");
        }
    }
}
