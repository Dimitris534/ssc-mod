package gg.ssc.capture;

import com.google.gson.JsonObject;
import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Uploads;
import gg.ssc.io.Worker;
import gg.ssc.link.Link;
import gg.ssc.ui.Sk;
import gg.ssc.ui.Toasts;
import net.minecraft.network.chat.Component;
import gg.ssc.world.Chests;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.world.phys.HitResult;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;

/**
 * A click on a ChestShop's chest or barrel shows its Shop Information; a click on the
 * sign trades, so scans never come from the sign (open question 3, corrected by Jima
 * 2026-11-28). The mod finds the sign the container belongs to, reads the reply only
 * for chests SSC can use, and decides as
 * the design doc's table says: your chest or a due one is sent and kept out of chat;
 * one that isn't due says when it will be; a shop no location registered is sent for
 * Market board with the claim the player stands in (ADR-0045). In register mode
 * an unregistered chest joins the picked location, and Ctrl+left click (on the
 * container or the sign) removes a registered one. Game thread only.
 *
 * ChestShop only answers a container click from a player who can't open the container.
 * Your own shop, or one you have access to, just opens. Its player runs /shopinfo while
 * looking at it, and that reply is read the same way (command()). In register mode the
 * tags above the chests lead through it, and a left click opens the chat with the
 * command filled in.
 */
public final class ShopScan {
    private ShopScan() {}

    private static final long WAIT_FOR_REPLY_MS = 3_000;
    /** How long a click waits for ChestShop's reply before the player is told to run /shopinfo. */
    private static final long NO_REPLY_MS = 800;
    /** How far ChestShop's /shopinfo looks. */
    private static final double LOOK_RANGE = 5;
    /** No sign: no position in a world packs to this. */
    private static final long NONE = Long.MIN_VALUE;
    private static final long BLOCK_QUIET_MS = 500;
    private static final long SESSION_IDLE_MS = 30_000;
    private static final int MAX_LINES = 12;

    /** MARKET: a shop no location registered, scanned for Market board only (ADR-0045). */
    private enum Why { MINE, DUE, REGISTER, MARKET }

    // The click waiting for its reply.
    private static BlockPos pendingSign;
    private static String pendingDim;
    private static Why pendingWhy;
    private static Chests.Chest pendingChest;
    private static int pendingSlots;
    private static String pendingClaim;
    private static long pendingAt;
    /** The player ran /shopinfo, so its reply stays in chat. */
    private static boolean pendingTyped;
    /** A chest screen opened after the click, so the player has access to the shop. */
    private static boolean pendingOpened;
    /** Register mode: the sign of the shop whose container the player looks at. */
    private static long lookedAt = NONE;
    /** Register mode: the shop whose click opened the chat. */
    private static long typingFor = NONE;
    /** Its player clicked it and got no reply: told once no screen covers the tag. */
    private static Chests.Chest tellLater;
    private static List<String> block;
    private static boolean blockHasPrice;
    private static ScheduledFuture<?> blockTimer;

    // The scan session: one toast that counts up.
    private static String scanId;
    /** The shops scanned this session: scanning one again counts once. */
    private static final java.util.Set<String> sessionShops = new java.util.HashSet<>();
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
        if (!Link.linked()) return InteractionResult.PASS;

        Chests.Chest chest = Chests.at(world, sign);
        if (left && RegisterMode.on() && chest != null && ctrlDown()) {
            remove(world, sign);
            return InteractionResult.FAIL;
        }
        // A click on the sign buys or sells; scans come from the container.
        if (onSign) {
            if (RegisterMode.on() && chest == null && isShop(world, sign))
                Toasts.show("scan", Toasts.Kind.WARN, "Click the chest, not the sign", "Left-click it, then press Enter.");
            return InteractionResult.PASS;
        }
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
        if (!begin(world, sign, pos, chest, false)) return InteractionResult.PASS;
        long clickedAt = pendingAt;
        Worker.later(NO_REPLY_MS, () -> Worker.toGame(() -> noReply(clickedAt, left)));
        return InteractionResult.PASS;
    }

    /** Waits for the reply about this shop. False when its scan would not be taken yet. */
    private static boolean begin(Level world, BlockPos sign, BlockPos box, Chests.Chest chest, boolean typed) {
        long now = System.currentTimeMillis();
        Why why;
        if (chest == null) {
            // Any other shop is scanned for Market board.
            why = RegisterMode.on() ? Why.REGISTER : Why.MARKET;
        } else {
            Chests.Location loc = Chests.location(chest.loc);
            long nowMinute = now / 60_000;
            if (loc != null && loc.mine()) why = Why.MINE;
            else if (chest.due(nowMinute)) why = Why.DUE;
            else {
                if (chest.dueAtMinute >= 0) {
                    long hours = Math.max(1, (chest.dueAtMinute - nowMinute + 59) / 60);
                    chest.flash(note("Up to date, due in " + hours + (hours == 1 ? " hour" : " hours")), NOTE_MS);
                }
                return false;
            }
        }
        pendingSign = sign;
        pendingDim = Chests.dimOf(world);
        pendingWhy = why;
        pendingChest = chest;
        pendingSlots = slotsOf(world, box);
        pendingClaim = gg.ssc.world.Claim.current();
        pendingAt = now;
        pendingTyped = typed;
        pendingOpened = false;
        block = null;
        return true;
    }

    /** True while the click or command of that time still has no reply. */
    private static boolean unanswered(long at) {
        return pendingSign != null && pendingAt == at && block == null;
    }

    /** The chest whose tag speaks for the pending scan: registered, or found nearby. May be null. */
    private static Chests.Chest pendingShop() {
        Level world = Minecraft.getInstance().level;
        return pendingChest != null || world == null ? pendingChest : Chests.foundAt(world, pendingSign);
    }

    /**
     * No reply to a click. The player can open this chest, or a land claim refused the
     * click before ChestShop saw it. In register mode a left click opens the chat with
     * /shopinfo filled in. Else the tag says to run it, once per chest, and only when the
     * chest opened or is registered to the player's own location: never on a stranger's
     * shop. A slow reply still counts.
     */
    private static void noReply(long clickedAt, boolean left) {
        if (!unanswered(clickedAt)) return;
        Chests.Chest shop = pendingShop();
        if (shop != null && shop.notShop) return;
        if (!RegisterMode.on()) {
            if (shop == null || shop.asked || !(pendingOpened || pendingWhy == Why.MINE)) return;
            shop.asked = true;
            tellLater = shop;
            return;
        }
        if (shop != null && shop.loc == RegisterMode.locationIndex() && shop.counted) {
            shop.flash(note("Already registered"), NOTE_MS);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        long sign = pendingSign.asLong();
        if (!left || mc.gui.screen() != null || lookedAt != sign || (shop != null && Chests.step(shop) != 1)) return;
        typingFor = sign;
        mc.gui.setScreen(new ChatScreen("/shopinfo", false));
    }

    /**
     * ClientSendMessageEvents.COMMAND: the player ran /shopinfo, so its reply is a scan of the
     * shop looked at. /iteminfo is ItemAsk's.
     */
    public static void command(String command) {
        ItemAsk.command(command);
        if (!ShopReply.asks(command) || !Link.linked()) return;
        Level world = Minecraft.getInstance().level;
        BlockPos sign = world == null ? null : shopLookedAt(world, true);
        if (sign == null) {
            if (RegisterMode.on()) lookAgain();
            return;
        }
        if (!begin(world, sign, BlockPos.of(Chests.boxesFor(world, sign)[1]), Chests.at(world, sign), true)) return;
        long askedAt = pendingAt;
        Worker.later(WAIT_FOR_REPLY_MS, () -> Worker.toGame(() -> {
            if (!unanswered(askedAt)) return;
            Chests.Chest shop = pendingShop();
            pendingSign = null;
            if (shop != null && RegisterMode.on())
                shop.flash(note("The server didn't answer. Left-click me again"), LONG_NOTE_MS);
        }));
    }

    private static void lookAgain() {
        Toasts.show("scan", Toasts.Kind.WARN, "No shop there", "Look at the shop's chest and run /shopinfo again.");
    }

    /** The sign of the shop whose container (or sign, when signs count) the player looks at, or null. */
    private static BlockPos shopLookedAt(Level world, boolean signs) {
        Player me = Minecraft.getInstance().player;
        if (me == null || !(me.pick(LOOK_RANGE, 1f, false) instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return null;
        BlockPos pos = hit.getBlockPos();
        if (!(world.getBlockState(pos).getBlock() instanceof SignBlock)) return shopSign(world, pos);
        return signs && isShop(world, pos) ? pos.immutable() : null;
    }

    /** END_CLIENT_TICK: what the tags need to know about the player. */
    public static void tick(Minecraft mc) {
        BlockPos sign = RegisterMode.on() && mc.level != null ? shopLookedAt(mc.level, false) : null;
        lookedAt = sign == null ? NONE : sign.asLong();
        if (listening() && ChestOpen.isContainer(mc.gui.screen())) pendingOpened = true;
        if (typingFor != NONE && !(mc.gui.screen() instanceof ChatScreen)) typingFor = NONE;
        if (tellLater != null && mc.gui.screen() == null) {
            tellLater.flash(note("Run /shopinfo to scan me"), LONG_NOTE_MS);
            tellLater = null;
        }
    }

    /** Register mode: whether the player looks at this shop's container. */
    public static boolean looksAt(Chests.Chest c) { return c.sign == lookedAt; }

    /** Register mode: whether the chat is open to send /shopinfo for this shop. */
    public static boolean typingFor(Chests.Chest c) { return c.sign == typingFor; }

    /** A sign on a container; boxesFor always holds the sign itself. */
    private static boolean isShop(Level world, BlockPos sign) {
        return Chests.boxesFor(world, sign).length >= 2;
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

    /**
     * The container's slots: 54 for a double chest or a barrel, else its own size (27 for
     * a chest). Stoneworks gives barrels 54 slots, but the client's barrel says vanilla's 27.
     */
    private static int slotsOf(Level world, BlockPos box) {
        net.minecraft.world.level.block.state.BlockState s = world.getBlockState(box);
        if (s.getBlock() instanceof net.minecraft.world.level.block.BarrelBlock) return 54;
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
        // Who ran /shopinfo themselves sees its reply.
        boolean hide = !pendingTyped;
        if (block == null) {
            if (pendingTyped && raw.contains("No shop found")) {
                Chests.Chest shop = pendingShop();
                if (shop != null && pendingChest == null) shop.notShop = true;
                pendingSign = null;
                if (RegisterMode.on()) lookAgain();
                return false;
            }
            if (!raw.startsWith("Shop Information")) return false;
            block = new ArrayList<>(8);
            blockHasPrice = false;
            block.add(raw);
            restartBlockTimer();
            return hide;
        }
        boolean price = ShopReply.isPrice(raw);
        // After the price lines, anything else is other chat: the reply is over.
        if (blockHasPrice && !price) {
            finish();
            return false;
        }
        block.add(raw);
        blockHasPrice |= price;
        if (block.size() >= MAX_LINES) finish();
        else restartBlockTimer();
        return hide;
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
        // Register mode ended while the reply was on its way.
        if (why == Why.REGISTER && !RegisterMode.on()) return;
        if (tellLater != null && tellLater.sign == sign.asLong()) tellLater = null;

        ShopReply reply = ShopReply.of(lines);
        String item = reply.item(), owner = reply.owner();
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
            sessionShops.clear();
            // The whole session goes up in one call when it ends, not while the player scans.
            Uploads.hold();
        }
        JsonObject e = new JsonObject();
        e.addProperty("x", sign.getX());
        e.addProperty("y", sign.getY());
        e.addProperty("z", sign.getZ());
        e.addProperty("dim", pendingDim);
        e.addProperty("scanId", scanId);
        if (why == Why.REGISTER) e.addProperty("registerTo", RegisterMode.locationId());
        if (slots > 0 && slots <= 54) e.addProperty("slots", slots);
        int stack = item == null ? 0 : stackOf(ShopReply.plain(item));
        if (stack > 0) e.addProperty("stack", stack);
        if (pendingClaim != null && pendingClaim.length() <= 120) e.addProperty("claim", pendingClaim);
        Uploads.send("shop_info", String.join("\n", lines), e);

        sessionShops.add(pendingDim + sign.asLong());
        // The result shows in the tag above the chest and the count in the action bar, not in toasts.
        if (chest != null) {
            chest.scanned = true;
            chest.item = item;
            boolean done = RegisterMode.on() && chest.loc == RegisterMode.locationIndex() && chest.counted;
            chest.flash(note(done ? "Already registered" : "Scanned"), NOTE_MS);
        }
        if (why == Why.MARKET) {
            Level world = Minecraft.getInstance().level;
            Chests.Chest shop = world == null ? null : Chests.foundScanned(world, sign);
            if (shop != null) shop.flash(note("Scanned for Market board"), NOTE_MS);
        }
        // Filler can only be counted from inside: ask the owner once per chest.
        if (why == Why.MINE && chest != null && !chest.counted && !chest.reminded && !RegisterMode.on()) {
            chest.reminded = true;
            chest.flash(note("Open it once to count filler"), LONG_NOTE_MS);
        }
        if (why == Why.REGISTER) {
            Level world = Minecraft.getInstance().level;
            if (world != null) {
                // Filler can only be counted from inside: its tag asks for that next.
                Chests.Chest added = Chests.addLocal(world, sign, RegisterMode.locationIndex());
                added.reminded = true;
                added.item = item;
            }
            RegisterMode.registered(sign.asLong());
        } else if (!RegisterMode.on()) {
            String line = sessionShops.size() + " scanned";
            Minecraft.getInstance().gui.hud.setOverlayMessage(Component.literal(line), false);
        }

        if (sessionTimer != null) sessionTimer.cancel(false);
        String id = scanId;
        sessionTimer = Worker.later(SESSION_IDLE_MS, () -> Worker.toGame(() -> endSession(id)));
    }

    private static void endSession(String id) {
        if (!id.equals(scanId)) return;
        JsonObject e = new JsonObject();
        e.addProperty("scanId", id);
        Uploads.send("scan_done", "", e);
        Uploads.release();
        scanId = null;
    }

    /** Ends the scan session at once (register mode stopped), so its scans upload now. */
    public static void endNow() {
        if (scanId == null) return;
        if (sessionTimer != null) sessionTimer.cancel(false);
        endSession(scanId);
    }

    /**
     * Ctrl+click in register mode: the outline goes at once, then SSC is told. A chest
     * registered this session may still be in the spool, so the spool goes up first.
     * If SSC refuses, the outline comes back.
     */
    private static void remove(Level world, BlockPos sign) {
        String dim = Chests.dimOf(world);
        String token = Config.get().token(Minecraft.getInstance().getUser().getProfileId());
        Chests.Chest gone = Chests.removeLocal(world, sign);
        RegisterMode.removed(sign.asLong());
        Minecraft.getInstance().gui.hud.setOverlayMessage(Component.literal("Chest removed"), false);
        Worker.run(() -> {
            JsonObject body = new JsonObject();
            body.addProperty("dim", dim);
            body.addProperty("x", sign.getX());
            body.addProperty("y", sign.getY());
            body.addProperty("z", sign.getZ());
            Api.Reply r;
            try {
                if (!Uploads.flushNow()) throw new IOException("spool not sent");
                r = Api.call("POST", "/chests/remove", body, token, null);
            } catch (IOException ex) {
                undoRemove(dim, gone);
                Toasts.show("scan", Toasts.Kind.WARN, "Can't reach SSC", "The chest was not removed");
                return;
            }
            if (!r.ok()) {
                undoRemove(dim, gone);
                Toasts.show("scan", Toasts.Kind.ERR, "Not removed", r.reason("SSC refused it."));
            }
        });
    }

    private static void undoRemove(String dim, Chests.Chest gone) {
        if (gone != null) Worker.toGame(() -> Chests.restoreLocal(dim, gone));
    }

    private static boolean ctrlDown() {
        return InputConstants.isKeyDown(InputConstants.KEY_LCONTROL)
                || InputConstants.isKeyDown(InputConstants.KEY_RCONTROL);
    }

    private static final long NOTE_MS = 3_000, LONG_NOTE_MS = 6_000;

    /** A note for the tag above a chest, in the tag's own style. */
    private static Component note(String text) {
        return Component.literal(text).setStyle(Sk.SMALL_BOLD);
    }
}
