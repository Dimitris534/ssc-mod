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
        /** When the chest comes due for a scan, in minutes since 1970; -1 when this player's scan would not be taken. */
        public final long dueAtMinute;
        /** Packed positions of the sign and its container (both halves of a double chest). */
        public long[] boxes;
        /** Scanned this session: green from now on. */
        public boolean scanned;
        /** An owner opened it and the mod counted its filler slots. */
        public boolean counted;
        /** The owner was asked this session to open it. */
        public boolean reminded;
        /** The item its last scan this session named, code included ("Potion#jKD"), or null. */
        public String item;
        /** Its player was told this session to run /shopinfo. */
        public boolean asked;
        /** ChestShop said there is no shop here: a sign on an ordinary chest. */
        public boolean notShop;
        /** The "Scan me" tag, built once when first drawn. */
        net.minecraft.network.chat.Component tag;
        /** A short note in the tag above the chest ("Registered", "Open it once"), shown until flashUntil. */
        net.minecraft.network.chat.Component flash;
        long flashUntil;

        Chest(long sign, int loc, long dueAtMinute) {
            this.sign = sign;
            this.loc = loc;
            this.dueAtMinute = dueAtMinute;
        }

        /** Shows a note in the tag above this chest for a few seconds, in place of a toast. */
        public void flash(net.minecraft.network.chat.Component note, long ms) {
            flash = note;
            flashUntil = System.currentTimeMillis() + ms;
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

        Chest remove(long sign) {
            Chest c = bySign.remove(sign);
            if (c == null) return null;
            BlockPos p = BlockPos.of(sign);
            List<Chest> list = byChunk.get(ChunkPos.pack(p.getX() >> 4, p.getZ() >> 4));
            if (list != null) list.remove(c);
            seal();
            return c;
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

    /** A location's index in the list, or -1. */
    public static int indexOf(String id) {
        for (int i = 0; i < locations.size(); i++) if (locations.get(i).id().equals(id)) return i;
        return -1;
    }

    /** The chests of the dimension the player is in, for drawing: registered ones, then every other shop found. */
    static Chest[] inWorld(Level world) {
        Dim d = dims.get(dimOf(world));
        Chest[] main = d == null ? EMPTY : d.all;
        Dim f = found.get(dimOf(world));
        if (f == null || f.all.length == 0) return main;
        if (merged == null || mergedMain != main || mergedFound != f.all) {
            merged = new Chest[main.length + f.all.length];
            System.arraycopy(main, 0, merged, 0, main.length);
            System.arraycopy(f.all, 0, merged, main.length, f.all.length);
            mergedMain = main;
            mergedFound = f.all;
        }
        return merged;
    }

    // ---------- every other shop (ADR-0045) ----------
    // Each shop sign on a container that no location registered: any player can
    // scan it for Market board. Drawn faint until scanned this session, then green.
    // Each gets a "Scan me" tag, with no reward. With testOutlines on they draw yellow instead of grey.
    private static final Map<String, Dim> found = new HashMap<>();
    private static Chest[] merged, mergedMain, mergedFound;
    /** Never a location index, so a found shop is never drawn blue. */
    static final int FOUND = Integer.MIN_VALUE;

    private static void find(ClientLevel world, LevelChunk chunk) {
        String key = dimOf(world);
        Dim registered = dims.get(key);
        Dim f = found.computeIfAbsent(key, k -> new Dim());
        boolean added = false;
        for (net.minecraft.world.level.block.entity.BlockEntity be : chunk.getBlockEntities().values()) {
            if (!(be instanceof net.minecraft.world.level.block.entity.SignBlockEntity)) continue;
            long sign = be.getBlockPos().asLong();
            if (f.bySign.containsKey(sign) || (registered != null && registered.bySign.containsKey(sign))) continue;
            long[] boxes = boxesFor(world, be.getBlockPos());
            if (boxes.length < 2) continue; // not on a container
            Chest c = new Chest(sign, FOUND, 0); // due until scanned, so its tag says "Scan me"
            c.boxes = boxes;
            f.add(c);
            added = true;
        }
        if (added) f.seal();
    }

    /** A scan of a shop no location registered: green from now on. Null when it isn't one. */
    public static Chest foundScanned(Level world, BlockPos sign) {
        Dim f = found.get(dimOf(world));
        Chest c = f == null ? null : f.bySign.get(sign.asLong());
        if (c != null) c.scanned = true;
        return c;
    }

    /** The shop no location registered whose sign this is, or null. */
    public static Chest foundAt(Level world, BlockPos sign) {
        Dim f = found.get(dimOf(world));
        return f == null ? null : f.bySign.get(sign.asLong());
    }

    /**
     * Register mode: what a chest still needs. 1: its Shop Information, which registers it.
     * 2: opening it once, to count its filler. 0: nothing.
     */
    public static int step(Chest c) {
        if (!gg.ssc.capture.RegisterMode.on() || c.notShop) return 0;
        if (c.loc == FOUND) return 1;
        if (c.loc != gg.ssc.capture.RegisterMode.locationIndex() || c.counted) return 0;
        return c.scanned ? 2 : 1;
    }

    /** A registered chest is drawn as such, not also as a found shop. */
    private static void unfind(String dim, long sign) {
        Dim f = found.get(dim);
        if (f != null) f.remove(sign);
    }

    /** Whether the player owns or manages a location on this server. */
    public static boolean ownsAny() {
        for (Location l : locations()) if (l.mine()) return true;
        return false;
    }

    public static Chest at(Level world, BlockPos sign) {
        Dim d = dims.get(dimOf(world));
        return d == null ? null : d.bySign.get(sign.asLong());
    }

    /** Register mode: shown blue at once; the next fetch confirms it. */
    public static Chest addLocal(Level world, BlockPos sign, int loc) {
        String key = dimOf(world);
        Dim d = dims.get(key);
        if (d == null) {
            Map<String, Dim> copy = new HashMap<>(dims);
            d = new Dim();
            copy.put(key, d);
            dims = copy;
        }
        unfind(key, sign.asLong());
        Chest c = new Chest(sign.asLong(), loc, -1);
        c.scanned = true;
        c.boxes = boxesFor(world, sign);
        d.add(c);
        d.seal();
        return c;
    }

    /** Ctrl+click: the outline goes at once. Returns the chest, to put back if SSC refuses. */
    public static Chest removeLocal(Level world, BlockPos sign) {
        Dim d = dims.get(dimOf(world));
        return d == null ? null : d.remove(sign.asLong());
    }

    /** SSC refused a removal: the chest shows again. */
    public static void restoreLocal(String dim, Chest c) {
        Dim d = dims.get(dim);
        if (d == null || d.bySign.containsKey(c.sign)) return;
        d.add(c);
        d.seal();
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
        found.clear();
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
            // a.get(6) is where a scan reward was; nobody pays for scans (ADR-0048).
            Chest c = new Chest(sign, a.get(4).getAsInt(), a.get(5).getAsLong());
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
                    n.item = c.item;
                    n.asked = c.asked;
                    n.flash = c.flash;
                    n.flashUntil = c.flashUntil;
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
        gg.ssc.capture.RegisterMode.listChanged();
        for (Map.Entry<String, Dim> e : next.entrySet())
            for (Chest c : e.getValue().all) unfind(e.getKey(), c.sign);
        ClientLevel world = Minecraft.getInstance().level;
        if (world == null) return;
        Dim here = next.get(dimOf(world));
        if (here == null) return;
        for (Chest c : here.all) {
            BlockPos p = BlockPos.of(c.sign);
            if (world.hasChunk(p.getX() >> 4, p.getZ() >> 4)) c.boxes = boxesFor(world, p);
        }
    }

    /**
     * ClientChunkEvents.CHUNK_LOAD: work out the boxes of that chunk's chests and of the
     * 8 chunks around it. A sign on a chunk edge can load before its container or the
     * other half of a double chest; when that chunk arrives, its neighbour's outline is
     * completed here. Shop signs no location registered are found here too.
     */
    public static void chunkLoaded(ClientLevel world, LevelChunk chunk) {
        String key = dimOf(world);
        Dim d = dims.get(key);
        int cx = chunk.getPos().x(), cz = chunk.getPos().z();
        for (int x = cx - 1; x <= cx + 1; x++)
            for (int z = cz - 1; z <= cz + 1; z++) {
                boolean self = x == cx && z == cz;
                if (!self && !world.hasChunk(x, z)) continue;
                LevelChunk at = self ? chunk : world.getChunk(x, z);
                find(world, at);
                long pack = ChunkPos.pack(x, z);
                recheck(world, d, pack);
                recheck(world, found.get(key), pack);
            }
    }

    private static void recheck(ClientLevel world, Dim d, long chunk) {
        if (d == null) return;
        List<Chest> list = d.byChunk.get(chunk);
        if (list == null) return;
        for (Chest c : list) c.boxes = boxesFor(world, BlockPos.of(c.sign));
    }

    private static final int REFRESH_TICKS = 20 * 20;
    private static int ticks;

    /**
     * Every 20 s, works the boxes out again for the chests near the player. A chunk can
     * load before the one next to it, so a sign on a chunk edge can miss its container
     * or the other half of a double chest; this puts the outline right without a relog.
     */
    public static void tick(Minecraft mc) {
        if (++ticks < REFRESH_TICKS) return;
        ticks = 0;
        ClientLevel world = mc.level;
        if (world == null || mc.player == null) return;
        double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
        double range = Outlines.RANGE + 16;
        double maxSq = range * range;
        refresh(world, dims.get(dimOf(world)), px, py, pz, maxSq);
        refresh(world, found.get(dimOf(world)), px, py, pz, maxSq);
    }

    /**
     * The refresh key: fetches the chest list again, works out every nearby chest's
     * boxes, and looks for shop signs again in the loaded chunks nearby.
     */
    public static void rescan(Minecraft mc) {
        ClientLevel world = mc.level;
        if (world == null || mc.player == null) return;
        ticks = 0;
        double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
        double range = Outlines.RANGE + 16;
        refresh(world, dims.get(dimOf(world)), px, py, pz, range * range);
        int r = (int) Math.ceil(range / 16), cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
        for (int x = cx - r; x <= cx + r; x++)
            for (int z = cz - r; z <= cz + r; z++)
                if (world.hasChunk(x, z)) find(world, world.getChunk(x, z));
        refresh(world, found.get(dimOf(world)), px, py, pz, range * range);
        ServerData server = mc.getCurrentServer();
        if (!Link.linked() || server == null || server.ip == null) return;
        refetch(null);
    }

    /** Fetches the list now; {@code then} runs on the game thread once it is in, or has failed. */
    public static void refetch(Runnable then) {
        ServerData server = Minecraft.getInstance().getCurrentServer();
        if (!Link.linked() || server == null || server.ip == null) {
            if (then != null) then.run();
            return;
        }
        String host = server.ip;
        Worker.run(() -> {
            if (refresh != null) refresh.cancel(false);
            try {
                fetch(host);
            } finally {
                if (then != null) Worker.toGame(then);
            }
        });
    }

    private static void refresh(ClientLevel world, Dim d, double px, double py, double pz, double maxSq) {
        if (d == null) return;
        for (Chest c : d.all) {
            BlockPos p = BlockPos.of(c.sign);
            double x = p.getX() - px, y = p.getY() - py, z = p.getZ() - pz;
            if (x * x + y * y + z * z > maxSq || !world.hasChunk(p.getX() >> 4, p.getZ() >> 4)) continue;
            c.boxes = boxesFor(world, p);
        }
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
