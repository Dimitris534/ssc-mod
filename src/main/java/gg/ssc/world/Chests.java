package gg.ssc.world;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import gg.ssc.link.Link;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.Container;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;

/**
 * The registered chests on the server the player is on (GET /mod/chests, ADR-0024).
 * "Chest" is any ChestShop container: a chest, trapped chest or barrel.
 *
 * Fetched on join, then every 10 minutes with the ETag, so an unchanged list costs a
 * 304. Each chest's outline boxes are worked out when its chunk loads, never per
 * frame (ADR-0023). Game thread only, except the fetch itself.
 */
public final class Chests {
    private Chests() {}

    private static final long REFRESH_MS = 10 * 60_000;

    public static final class Chest {
        public final long sign;
        public final int loc;
        /** When a scan starts paying this player, in minutes since 1970; -1 when none would. */
        public final long dueAtMinute;
        public final int rewardCents;
        /** Packed positions of the sign and its container (both halves of a double chest). */
        public long[] boxes;
        /** Scanned this session: green from now on. */
        public boolean scanned;
        /** An owner opened it and the mod counted its filler slots. */
        public boolean counted;
        /** The owner was asked this session to open it. */
        public boolean reminded;
        /** The "Scan me" tag, built once when first drawn. */
        net.minecraft.network.chat.Component tag;

        Chest(long sign, int loc, long dueAtMinute, int rewardCents) {
            this.sign = sign;
            this.loc = loc;
            this.dueAtMinute = dueAtMinute;
            this.rewardCents = rewardCents;
        }

        public boolean due(long nowMinute) {
            return !scanned && dueAtMinute >= 0 && nowMinute >= dueAtMinute;
        }
    }

    /** A location on this server: its Discord server, spawn command (or null), and whether the player records there. */
    public record Location(String id, String name, String server, String spawn, boolean mine) {}

    /** One dimension's chests: by sign position, by chunk, and as an array to draw without allocating. */
    static final class Dim {
        final Long2ObjectOpenHashMap<Chest> bySign = new Long2ObjectOpenHashMap<>();
        final Long2ObjectOpenHashMap<List<Chest>> byChunk = new Long2ObjectOpenHashMap<>();
        Chest[] all = new Chest[0];

        void add(Chest c) {
            bySign.put(c.sign, c);
            BlockPos p = BlockPos.of(c.sign);
            byChunk.computeIfAbsent(ChunkPos.pack(p.getX() >> 4, p.getZ() >> 4), k -> new ArrayList<>(4)).add(c);
        }

        void remove(long sign) {
            Chest c = bySign.remove(sign);
            if (c == null) return;
            BlockPos p = BlockPos.of(sign);
            List<Chest> list = byChunk.get(ChunkPos.pack(p.getX() >> 4, p.getZ() >> 4));
            if (list != null) list.remove(c);
            seal();
        }

        /** Rebuilds the array the outlines draw from. */
        void seal() {
            all = bySign.values().toArray(new Chest[0]);
        }
    }

    private static final Chest[] EMPTY = new Chest[0];
    private static Map<String, Dim> dims = Map.of();
    private static List<Location> locations = List.of();
    /** Each shop account on this server, lower case, to its location's index or -1 (ADR-0019). */
    private static Map<String, Integer> accounts = Map.of();
    // ssc-io only.
    private static String etag;
    private static ScheduledFuture<?> refresh;

    public static List<Location> locations() { return locations; }

    /** The location index a shop account belongs to, -1 for one not listed, or null when it is in none. */
    public static Integer accountLocation(String account) {
        return accounts.get(account.toLowerCase(java.util.Locale.ROOT));
    }

    /** Register mode: the sign's account joins the picked location until the next fetch confirms it. */
    public static void addAccountLocal(String account, int loc) {
        Map<String, Integer> copy = new HashMap<>(accounts);
        copy.put(account.toLowerCase(java.util.Locale.ROOT), loc);
        accounts = copy;
    }

    public static Location location(int index) {
        return index >= 0 && index < locations.size() ? locations.get(index) : null;
    }

    /** The chests of the dimension the player is in, for drawing; empty when none. */
    static Chest[] inWorld(Level world) {
        Dim d = dims.get(dimOf(world));
        Chest[] main = d == null ? EMPTY : d.all;
        if (!Config.get().testOutlines) return main;
        Dim t = testDims.get(dimOf(world));
        if (t == null || t.all.length == 0) return main;
        if (merged == null || mergedMain != main || mergedTest != t.all) {
            merged = new Chest[main.length + t.all.length];
            System.arraycopy(main, 0, merged, 0, main.length);
            System.arraycopy(t.all, 0, merged, main.length, t.all.length);
            mergedMain = main;
            mergedTest = t.all;
        }
        return merged;
    }

    // ---------- testing only (config testOutlines) ----------
    // Every shop sign on a container shows as due (yellow); a click on the container
    // clears it. Nothing is sent to SSC for these.
    private static final Map<String, Dim> testDims = new HashMap<>();
    private static Chest[] merged, mergedMain, mergedTest;
    /** Never a location index, so a test chest is never drawn blue. */
    private static final int TEST_LOC = Integer.MIN_VALUE;

    private static void testFind(ClientLevel world, LevelChunk chunk) {
        String key = dimOf(world);
        Dim registered = dims.get(key);
        Dim t = testDims.computeIfAbsent(key, k -> new Dim());
        boolean added = false;
        for (net.minecraft.world.level.block.entity.BlockEntity be : chunk.getBlockEntities().values()) {
            if (!(be instanceof net.minecraft.world.level.block.entity.SignBlockEntity)) continue;
            long sign = be.getBlockPos().asLong();
            if (t.bySign.containsKey(sign) || (registered != null && registered.bySign.containsKey(sign))) continue;
            long[] boxes = boxesFor(world, be.getBlockPos());
            if (boxes.length < 2) continue; // not on a container
            Chest c = new Chest(sign, TEST_LOC, 0, 50); // a made-up 0.50 so the tag shows its pay
            c.boxes = boxes;
            t.add(c);
            added = true;
        }
        if (added) t.seal();
    }

    /** A click on a shop's container: clears its test outline. True when there was one. */
    public static boolean testClear(Level world, BlockPos sign) {
        if (!Config.get().testOutlines) return false;
        Dim t = testDims.get(dimOf(world));
        if (t == null || !t.bySign.containsKey(sign.asLong())) return false;
        t.remove(sign.asLong());
        return true;
    }

    public static Chest at(Level world, BlockPos sign) {
        Dim d = dims.get(dimOf(world));
        return d == null ? null : d.bySign.get(sign.asLong());
    }

    /** Register mode: shown blue at once; the next fetch confirms it. */
    public static void addLocal(Level world, BlockPos sign, int loc) {
        String key = dimOf(world);
        Dim d = dims.get(key);
        if (d == null) {
            Map<String, Dim> copy = new HashMap<>(dims);
            d = new Dim();
            copy.put(key, d);
            dims = copy;
        }
        Chest c = new Chest(sign.asLong(), loc, -1, 0);
        c.scanned = true;
        c.boxes = boxesFor(world, sign);
        d.add(c);
        d.seal();
    }

    public static void removeLocal(Level world, BlockPos sign) {
        Dim d = dims.get(dimOf(world));
        if (d != null) d.remove(sign.asLong());
    }

    public static void joined() {
        left();
        if (!Link.linked()) return;
        ServerData server = Minecraft.getInstance().getCurrentServer();
        if (server == null || server.ip == null) return;
        String host = server.ip;
        Worker.run(() -> fetch(host));
    }

    public static void left() {
        dims = Map.of();
        locations = List.of();
        accounts = Map.of();
        testDims.clear();
        Worker.run(() -> {
            etag = null;
            if (refresh != null) refresh.cancel(false);
            refresh = null;
        });
    }

    private static void fetch(String host) throws Exception {
        String token = Config.get().token(Minecraft.getInstance().getUser().getProfileId());
        if (token == null) return;
        try {
            Api.Reply r = Api.call("GET", "/chests?host=" + URLEncoder.encode(host, StandardCharsets.UTF_8), null, token, etag);
            if (r.status() == 200) {
                etag = r.etag();
                JsonObject body = r.body();
                Worker.toGame(() -> install(body));
            }
        } finally {
            refresh = Worker.later(REFRESH_MS, () -> fetch(host));
        }
    }

    private static void install(JsonObject body) {
        List<Location> locs = new ArrayList<>();
        for (JsonElement e : body.getAsJsonArray("locations")) {
            JsonObject o = e.getAsJsonObject();
            String spawn = o.has("spawn") && !o.get("spawn").isJsonNull() ? o.get("spawn").getAsString() : null;
            String server = o.has("server") ? o.get("server").getAsString() : "";
            locs.add(new Location(o.get("id").getAsString(), o.get("name").getAsString(), server, spawn, o.get("mine").getAsBoolean()));
        }
        JsonArray dimNames = body.getAsJsonArray("dims");
        Map<String, Dim> next = new HashMap<>();
        Dim[] byIndex = new Dim[dimNames.size()];
        for (int i = 0; i < byIndex.length; i++) {
            byIndex[i] = new Dim();
            next.put(dimNames.get(i).getAsString(), byIndex[i]);
        }
        for (JsonElement e : body.getAsJsonArray("chests")) {
            JsonArray a = e.getAsJsonArray();
            long sign = BlockPos.asLong(a.get(1).getAsInt(), a.get(2).getAsInt(), a.get(3).getAsInt());
            Chest c = new Chest(sign, a.get(4).getAsInt(), a.get(5).getAsLong(), a.get(6).getAsInt());
            c.counted = a.size() > 7 && a.get(7).getAsInt() == 1;
            byIndex[a.get(0).getAsInt()].add(c);
        }
        for (Dim d : byIndex) d.seal();
        // Keep this session's scans green across a refresh.
        for (Map.Entry<String, Dim> old : dims.entrySet()) {
            Dim fresh = next.get(old.getKey());
            if (fresh == null) continue;
            for (Chest c : old.getValue().all) {
                Chest n = fresh.bySign.get(c.sign);
                if (n != null) {
                    n.scanned = c.scanned;
                    n.counted |= c.counted;
                    n.reminded = c.reminded;
                }
            }
        }
        Map<String, Integer> owned = new HashMap<>();
        if (body.has("accounts"))
            for (JsonElement e : body.getAsJsonArray("accounts")) {
                JsonArray a = e.getAsJsonArray();
                owned.put(a.get(0).getAsString().toLowerCase(java.util.Locale.ROOT), a.get(1).getAsInt());
            }
        locations = locs;
        accounts = owned;
        dims = next;
        ClientLevel world = Minecraft.getInstance().level;
        if (world == null) return;
        Dim here = next.get(dimOf(world));
        if (here == null) return;
        for (Chest c : here.all) {
            BlockPos p = BlockPos.of(c.sign);
            if (world.hasChunk(p.getX() >> 4, p.getZ() >> 4)) c.boxes = boxesFor(world, p);
        }
    }

    /** ClientChunkEvents.CHUNK_LOAD: work out the boxes of that chunk's chests. */
    public static void chunkLoaded(ClientLevel world, LevelChunk chunk) {
        if (Config.get().testOutlines) testFind(world, chunk);
        Dim d = dims.get(dimOf(world));
        if (d == null) return;
        List<Chest> list = d.byChunk.get(chunk.getPos().pack());
        if (list == null) return;
        for (Chest c : list) c.boxes = boxesFor(world, BlockPos.of(c.sign));
    }

    /** The sign, the container it sells from, and the other half of a double chest (CorpNode's rule). */
    public static long[] boxesFor(Level world, BlockPos sign) {
        BlockState state = world.getBlockState(sign);
        BlockPos container = state.getBlock() instanceof WallSignBlock
                ? sign.relative(state.getValue(WallSignBlock.FACING).getOpposite())
                : sign.below();
        if (!(world.getBlockEntity(container) instanceof Container)) return new long[] {sign.asLong()};
        BlockState box = world.getBlockState(container);
        if (box.getBlock() instanceof ChestBlock && box.getValue(ChestBlock.TYPE) != ChestType.SINGLE)
            return new long[] {sign.asLong(), container.asLong(), container.relative(ChestBlock.getConnectedDirection(box)).asLong()};
        return new long[] {sign.asLong(), container.asLong()};
    }

    /** The name SSC stores a dimension under, as CorpNode sent it. */
    public static String dimOf(Level world) {
        String path = world.dimension().identifier().getPath();
        return switch (path) {
            case "the_nether" -> "nether";
            case "the_end" -> "end";
            default -> path;
        };
    }
}
