package gg.ssc.capture;

import com.google.gson.JsonObject;
import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Uploads;
import gg.ssc.io.Worker;
import gg.ssc.link.Link;
import gg.ssc.ui.Toasts;
import gg.ssc.world.Chests;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A click on a ChestShop's chest or barrel shows its Shop Information; a click on the
 * sign trades, so scans never come from the sign (open question 3, corrected by Jima
 * 2026-11-28). The mod finds the sign the container belongs to, reads the reply only
 * for chests SSC can use, and decides as
 * the design doc's table says: your chest or a due one is sent and kept out of chat;
 * one that isn't due says when it will be; any other is left alone. In register mode
 * an unregistered chest joins the picked location, and Ctrl+left click (on the
 * container or the sign) removes a registered one. Game thread only.
 */
public final class ShopScan {
    private ShopScan() {}

    private static final long WAIT_FOR_REPLY_MS = 3_000;
    private static final long BLOCK_QUIET_MS = 500;
    private static final long SESSION_IDLE_MS = 30_000;
    private static final int MAX_LINES = 12;

    // The reply as CSN's jar reads it, matched on Jima's real one.
    private static final Pattern PRICE = Pattern.compile("^\\s*(Buy|Sell)\\s+\\d");
    private static final Pattern ITEM = Pattern.compile("^\\s*Item:\\s*(.+?)\\s*$");
    private static final Pattern OWNER = Pattern.compile("^\\s*Owner:\\s*(\\S+)\\s*$");

    private enum Why { MINE, DUE, REGISTER }

    // The click waiting for its reply.
    private static BlockPos pendingSign;
    private static String pendingDim;
    private static Why pendingWhy;
    private static Chests.Chest pendingChest;
    private static int pendingSlots;
    private static long pendingAt;
    private static List<String> block;
    private static boolean blockHasPrice;
    private static ScheduledFuture<?> blockTimer;

    // The scan session: one toast that counts up.
    private static String scanId;
    private static int sessionCount;
    private static int sessionCents;
    private static ScheduledFuture<?> sessionTimer;

    private static long lastClickAt;
    private static long lastClickPos;

    public static boolean listening() {
        return pendingSign != null && System.currentTimeMillis() - pendingAt < WAIT_FOR_REPLY_MS;
    }

    /** AttackBlockCallback: a left click on a block. FAIL cancels it (Ctrl+click remove). */
    public static InteractionResult attack(Player player, Level world, InteractionHand hand, BlockPos pos, Direction dir) {
        return click(world, pos, true);
    }

    /** UseBlockCallback: a right click on a block; never cancelled. */
    public static InteractionResult use(Player player, Level world, InteractionHand hand, net.minecraft.world.phys.BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        return click(world, hit.getBlockPos(), false);
    }

    private static InteractionResult click(Level world, BlockPos pos, boolean left) {
        if (!world.isClientSide()) return InteractionResult.PASS;
        boolean onSign = world.getBlockState(pos).getBlock() instanceof SignBlock;
        BlockPos sign = onSign ? pos.immutable() : shopSign(world, pos);
        if (sign == null) return InteractionResult.PASS;
        if (!onSign) Chests.testClear(world, sign);
        if (!Link.linked()) return InteractionResult.PASS;

        Chests.Chest chest = Chests.at(world, sign);
        if (left && RegisterMode.on() && chest != null && ctrlDown()) {
            remove(world, sign);
            return InteractionResult.FAIL;
        }
        // A click on the sign buys or sells; scans come from the container.
        if (onSign) return InteractionResult.PASS;
        // An owner's right click opens the chest: its slots are read when it closes.
        if (!left && chest != null) {
            Chests.Location at = Chests.location(chest.loc);
            if (at != null && at.mine()) ChestOpen.expect(chest, sign, Chests.dimOf(world));
        }
        // Holding the button repeats the click: one click is one scan.
        long now = System.currentTimeMillis();
        if (sign.asLong() == lastClickPos && now - lastClickAt < 1_000) return InteractionResult.PASS;
        lastClickPos = sign.asLong();
        lastClickAt = now;
        BlockPos pos2 = sign;
        Why why;
        if (chest == null) {
            if (!RegisterMode.on()) return InteractionResult.PASS;
            why = Why.REGISTER;
        } else {
            Chests.Location loc = Chests.location(chest.loc);
            long nowMinute = now / 60_000;
            if (loc != null && loc.mine()) why = Why.MINE;
            else if (chest.due(nowMinute)) why = Why.DUE;
            else {
                if (chest.dueAtMinute >= 0) {
                    long hours = Math.max(1, (chest.dueAtMinute - nowMinute + 59) / 60);
                    Toasts.show("scan", "Up to date", "Due again in " + hours + (hours == 1 ? " hour" : " hours"));
                }
                return InteractionResult.PASS;
            }
        }
        pendingSign = pos2;
        pendingDim = Chests.dimOf(world);
        pendingWhy = why;
        pendingChest = chest;
        pendingSlots = slotsOf(world, pos);
        pendingAt = now;
        block = null;
        return InteractionResult.PASS;
    }

    /**
     * The ChestShop sign a clicked container belongs to: a wall sign on it or on the
     * other half of a double chest, or a sign standing on top. Null when none.
     */
    private static BlockPos shopSign(Level world, BlockPos container) {
        if (!(world.getBlockEntity(container) instanceof net.minecraft.world.Container)) return null;
        List<BlockPos> halves = new ArrayList<>(2);
        halves.add(container.immutable());
        net.minecraft.world.level.block.state.BlockState box = world.getBlockState(container);
        if (box.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                && box.getValue(net.minecraft.world.level.block.ChestBlock.TYPE) != net.minecraft.world.level.block.state.properties.ChestType.SINGLE)
            halves.add(container.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(box)).immutable());
        for (BlockPos half : halves)
            for (Direction d : new Direction[] {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP}) {
                BlockPos n = half.relative(d);
                if (!(world.getBlockState(n).getBlock() instanceof SignBlock)) continue;
                for (long b : Chests.boxesFor(world, n))
                    if (b == container.asLong()) return n.immutable();
            }
        return null;
    }

    /** The container's slots: 54 for a double chest, else its own size (27 for a chest or barrel). */
    private static int slotsOf(Level world, BlockPos box) {
        net.minecraft.world.level.block.state.BlockState s = world.getBlockState(box);
        if (s.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                && s.getValue(net.minecraft.world.level.block.ChestBlock.TYPE) != net.minecraft.world.level.block.state.properties.ChestType.SINGLE)
            return 54;
        return world.getBlockEntity(box) instanceof net.minecraft.world.Container c ? c.getContainerSize() : 0;
    }

    /** The stack size the game gives an item ChestShop names ("Water Bucket" is 1), or 0 when it isn't one. */
    static int stackOf(String label) {
        String id = label.trim().toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
        net.minecraft.resources.Identifier key = net.minecraft.resources.Identifier.tryBuild("minecraft", id);
        if (key == null) return 0;
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(key)
                .filter(i -> i != net.minecraft.world.item.Items.AIR)
                .map(net.minecraft.world.item.Item::getDefaultMaxStackSize)
                .orElse(0);
    }

    /** A chat line while a click waits. Returns true when it belongs to the reply, so it stays out of chat. */
    static boolean line(String raw) {
        if (block == null) {
            if (!raw.startsWith("Shop Information")) return false;
            block = new ArrayList<>(8);
            blockHasPrice = false;
            block.add(raw);
            restartBlockTimer();
            return true;
        }
        boolean price = PRICE.matcher(raw).find();
        // After the price lines, anything else is other chat: the reply is over.
        if (blockHasPrice && !price) {
            finish();
            return false;
        }
        block.add(raw);
        blockHasPrice |= price;
        if (block.size() >= MAX_LINES) finish();
        else restartBlockTimer();
        return true;
    }

    private static void restartBlockTimer() {
        if (blockTimer != null) blockTimer.cancel(false);
        blockTimer = Worker.later(BLOCK_QUIET_MS, () -> Worker.toGame(() -> {
            if (block != null) finish();
        }));
    }

    private static void finish() {
        if (blockTimer != null) blockTimer.cancel(false);
        List<String> lines = block;
        BlockPos sign = pendingSign;
        Why why = pendingWhy;
        Chests.Chest chest = pendingChest;
        int slots = pendingSlots;
        block = null;
        pendingSign = null;
        if (lines == null || sign == null || !blockHasPrice) return;

        String item = "Chest", owner = null;
        for (String l : lines) {
            Matcher m = ITEM.matcher(l);
            if (m.matches()) item = m.group(1);
            Matcher o = OWNER.matcher(l);
            if (o.matches()) owner = o.group(1);
        }
        if (why == Why.REGISTER && owner != null) {
            // An account belongs to one location at most (ADR-0019): SSC would refuse it.
            Integer at = Chests.accountLocation(owner);
            if (at != null && at != RegisterMode.locationIndex()) {
                Toasts.show("scan", Toasts.Kind.ERR, "Not registered", owner + " is a shop account of another location.");
                return;
            }
            if (at == null) Chests.addAccountLocal(owner, RegisterMode.locationIndex());
        }
        if (scanId == null) {
            scanId = UUID.randomUUID().toString();
            sessionCount = 0;
            sessionCents = 0;
        }
        JsonObject e = new JsonObject();
        e.addProperty("x", sign.getX());
        e.addProperty("y", sign.getY());
        e.addProperty("z", sign.getZ());
        e.addProperty("dim", pendingDim);
        e.addProperty("scanId", scanId);
        if (why == Why.REGISTER) e.addProperty("registerTo", RegisterMode.locationId());
        if (slots > 0 && slots <= 54) e.addProperty("slots", slots);
        int stack = stackOf(item);
        if (stack > 0) e.addProperty("stack", stack);
        Uploads.send("shop_info", String.join("\n", lines), e);

        sessionCount++;
        if (why == Why.DUE && chest != null) sessionCents += chest.rewardCents;
        if (chest != null) chest.scanned = true;
        // Filler can only be counted from inside: ask the owner once per chest.
        if (why == Why.MINE && chest != null && !chest.counted && !chest.reminded) {
            chest.reminded = true;
            Toasts.show("filler", "Open this chest once", "So SSC can leave filler items out of how full it is");
        }
        if (why == Why.REGISTER) {
            Level world = Minecraft.getInstance().level;
            if (world != null) Chests.addLocal(world, sign, RegisterMode.locationIndex());
            RegisterMode.addedOne();
        }
        String title = item + (why == Why.REGISTER ? " registered" : " scanned");
        if (sessionCents > 0) Toasts.money("scan", title, sessionCount + " so far, ", "+" + coins(sessionCents) + " coins");
        else Toasts.show("scan", Toasts.Kind.OK, title, sessionCount + " so far");

        if (sessionTimer != null) sessionTimer.cancel(false);
        String id = scanId;
        sessionTimer = Worker.later(SESSION_IDLE_MS, () -> Worker.toGame(() -> endSession(id)));
    }

    private static void endSession(String id) {
        if (!id.equals(scanId)) return;
        JsonObject e = new JsonObject();
        e.addProperty("scanId", id);
        Uploads.send("scan_done", "", e);
        scanId = null;
    }

    private static void remove(Level world, BlockPos sign) {
        String dim = Chests.dimOf(world);
        String token = Config.get().token(Minecraft.getInstance().getUser().getProfileId());
        Worker.run(() -> {
            JsonObject body = new JsonObject();
            body.addProperty("dim", dim);
            body.addProperty("x", sign.getX());
            body.addProperty("y", sign.getY());
            body.addProperty("z", sign.getZ());
            Api.Reply r;
            try {
                r = Api.call("POST", "/chests/remove", body, token, null);
            } catch (IOException ex) {
                Toasts.show("scan", Toasts.Kind.WARN, "Can't reach SSC", "The chest was not removed");
                return;
            }
            if (r.ok()) {
                Worker.toGame(() -> {
                    Chests.removeLocal(world, sign);
                    Toasts.show("scan", Toasts.Kind.OK, "Chest removed", null);
                });
            } else Toasts.show("scan", Toasts.Kind.ERR, "Not removed", r.reason("SSC refused it."));
        });
    }

    private static boolean ctrlDown() {
        return InputConstants.isKeyDown(InputConstants.KEY_LCONTROL)
                || InputConstants.isKeyDown(InputConstants.KEY_RCONTROL);
    }

    /** 15000 cents to "150", 1550 to "15.50". */
    static String coins(int cents) {
        return cents % 100 == 0 ? String.valueOf(cents / 100) : String.format("%d.%02d", cents / 100, cents % 100);
    }
}
