package gg.ssc.desktop;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import gg.ssc.ui.Sk;
import gg.ssc.ui.Toasts;
import gg.ssc.world.AppMarks;
import gg.ssc.world.Chests;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.Scoreboard;
import org.cef.callback.CefQueryCallback;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * The game side of the bridge actions third-party apps get
 * (docs/design/third-party-apps.md). Bridge checks the permission first;
 * everything here runs on the game thread, does only what a player could do
 * by hand, and answers through the callback.
 */
public final class AppActions {
    private AppActions() {}

    /** How far a player can reach to click a block or a character. */
    static final double REACH = 4.5;
    /** A stepped-aside app gives the game back after this long without an action. */
    static final long IDLE_MS = 60_000;

    // The app that has stepped the desktop aside, while it acts in the world.
    private static String acting;
    private static long lastAction;
    // An app ran a command or clicked something that may open a menu over the
    // desktop: keep the page, and bring the desktop back when the menu closes.
    private static long keepSince;
    private static boolean backAfterMenu;
    private static Object lastScreen;
    // A line under the acting line for a few seconds: a command an app ran in Auto.
    private static String notice;
    // The player just allowed the next block.use on a sign.
    private static boolean signAllowed;
    private static long noticeUntil;

    /** Shows {@code text} on the HUD for three seconds. */
    static void notice(String text) {
        notice = text;
        noticeUntil = System.currentTimeMillis() + 3_000;
    }

    static String acting() {
        return acting;
    }

    static void run(String app, String action, JsonObject args, CefQueryCallback cb) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null || mc.getConnection() == null) {
            cb.failure(409, "Not in a world");
            return;
        }
        lastAction = System.currentTimeMillis();
        try {
            switch (action) {
                case "player.get" -> cb.success(player(p).toString());
                case "inventory.get" -> cb.success(inventory(p).toString());
                case "scoreboard.get" -> cb.success(scoreboard(mc.level.getScoreboard()).toString());
                case "tablist.get" -> cb.success(tablist(mc.getConnection()).toString());
                case "nearby.get" -> cb.success(nearby(mc, p).toString());
                case "sign.get" -> sign(p, at(args), cb);
                case "menu.get" -> cb.success(menu(mc, p).toString());
                case "menu.click" -> click(mc, p, args, cb);
                case "menu.close" -> {
                    p.closeContainer();
                    reshowAfterMenu();
                    cb.success("{}");
                }
                case "inventory.move" -> move(mc, p, args, cb);
                case "hotbar.select" -> {
                    int slot = args.get("slot").getAsInt();
                    if (slot < 0 || slot > 8) throw new IllegalArgumentException();
                    p.getInventory().setSelectedSlot(slot);
                    cb.success("{}");
                }
                case "outline.show" -> {
                    List<BlockPos> blocks = new ArrayList<>();
                    for (JsonElement e : args.getAsJsonArray("blocks")) blocks.add(at(e.getAsJsonObject()));
                    AppMarks.outline(app, Chests.dimOf(p.level()), blocks);
                    cb.success("{}");
                }
                case "outline.clear" -> {
                    AppMarks.clearOutlines(app);
                    cb.success("{}");
                }
                case "toast.show" -> {
                    Toasts.show("app:" + app, Toasts.Kind.INFO, cut(app + ": " + str(args, "title"), 48), cut(str(args, "body"), 80));
                    cb.success("{}");
                }
                case "hud.text" -> {
                    AppMarks.text(app, str(args, "text"));
                    cb.success("{}");
                }
                case "desktop.stepAside" -> {
                    acting = app;
                    Desktop.stepAside();
                    cb.success("{}");
                }
                case "desktop.return" -> {
                    giveBack(mc);
                    cb.success("{}");
                }
                case "block.use" -> useBlock(mc, p, args, cb);
                case "entity.use" -> useEntity(mc, p, args, cb);
                case "look.at" -> {
                    if (!actingFor(app, cb)) return;
                    p.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(at(args)));
                    cb.success("{}");
                }
                case "command.run" -> {
                    String cmd = str(args, "command");
                    if (cmd.startsWith("/")) cmd = cmd.substring(1);
                    if (cmd.isEmpty() || cmd.length() > 256) throw new IllegalArgumentException();
                    expectMenu();
                    mc.getConnection().sendCommand(cmd);
                    cb.success("{}");
                }
                case "chat.send" -> {
                    String msg = str(args, "message");
                    if (msg.isEmpty() || msg.length() > 256 || msg.startsWith("/")) {
                        cb.failure(400, "Send a chat message up to 256 characters. Commands go through command.run.");
                        return;
                    }
                    mc.getConnection().sendChat(msg);
                    cb.success("{}");
                }
                default -> cb.failure(404, "Unknown action " + action);
            }
        } catch (RuntimeException e) {
            cb.failure(400, "Check the action's arguments");
        }
    }

    // ---------- reading ----------

    static JsonObject player(LocalPlayer p) {
        JsonObject o = new JsonObject();
        o.addProperty("name", p.getName().getString());
        o.addProperty("uuid", p.getUUID().toString());
        o.addProperty("x", p.getBlockX());
        o.addProperty("y", p.getBlockY());
        o.addProperty("z", p.getBlockZ());
        o.addProperty("dimension", Chests.dimOf(p.level()));
        o.addProperty("health", p.getHealth());
        o.addProperty("food", p.getFoodData().getFoodLevel());
        o.addProperty("level", p.experienceLevel);
        o.addProperty("selectedSlot", p.getInventory().getSelectedSlot());
        JsonArray effects = new JsonArray();
        for (MobEffectInstance e : p.getActiveEffects()) {
            JsonObject fx = new JsonObject();
            fx.addProperty("effect", e.getEffect().getRegisteredName());
            fx.addProperty("amplifier", e.getAmplifier());
            fx.addProperty("seconds", e.getDuration() / 20);
            effects.add(fx);
        }
        o.add("effects", effects);
        return o;
    }

    static JsonObject item(int slot, ItemStack s) {
        JsonObject o = new JsonObject();
        o.addProperty("slot", slot);
        o.addProperty("item", s.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
        o.addProperty("count", s.getCount());
        o.addProperty("name", s.isEmpty() ? null : s.getHoverName().getString());
        return o;
    }

    static JsonObject inventory(LocalPlayer p) {
        var inv = p.getInventory();
        JsonArray items = new JsonArray();
        var main = inv.getNonEquipmentItems();
        for (int i = 0; i < main.size(); i++) items.add(item(i, main.get(i)));
        JsonObject o = new JsonObject();
        o.addProperty("selectedSlot", inv.getSelectedSlot());
        o.add("items", items);
        return o;
    }

    private static JsonObject scoreboard(Scoreboard board) {
        JsonObject o = new JsonObject();
        Objective obj = board.getDisplayObjective(DisplaySlot.SIDEBAR);
        JsonArray lines = new JsonArray();
        if (obj != null) {
            o.addProperty("title", obj.getDisplayName().getString());
            board.listPlayerScores(obj).stream()
                    .filter(e -> !e.isHidden())
                    .sorted(Comparator.comparingInt(PlayerScoreEntry::value).reversed())
                    .limit(15)
                    .forEach(e -> {
                        JsonObject l = new JsonObject();
                        l.addProperty("text", e.ownerName().getString());
                        l.addProperty("value", e.value());
                        lines.add(l);
                    });
        }
        o.add("lines", lines);
        return o;
    }

    private static JsonObject tablist(ClientPacketListener connection) {
        JsonArray players = new JsonArray();
        for (PlayerInfo info : connection.getListedOnlinePlayers()) {
            JsonObject pl = new JsonObject();
            pl.addProperty("name", info.getProfile().name());
            pl.addProperty("display", info.getTabListDisplayName() == null ? null : info.getTabListDisplayName().getString());
            players.add(pl);
        }
        JsonObject o = new JsonObject();
        o.add("players", players);
        return o;
    }

    /** Characters near the player, for entity.use: id, type, name and position. Within 8 blocks. */
    private static JsonObject nearby(Minecraft mc, LocalPlayer p) {
        JsonArray list = new JsonArray();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == p || e.distanceTo(p) > 8) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", e.getId());
            o.addProperty("type", BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
            o.addProperty("name", e.getName().getString());
            o.addProperty("x", e.getX());
            o.addProperty("y", e.getY());
            o.addProperty("z", e.getZ());
            list.add(o);
        }
        JsonObject o = new JsonObject();
        o.add("entities", list);
        return o;
    }

    private static void sign(LocalPlayer p, BlockPos pos, CefQueryCallback cb) {
        if (p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) > 16 * 16) {
            cb.failure(409, "That sign is more than 16 blocks away");
            return;
        }
        if (!(p.level().getBlockEntity(pos) instanceof SignBlockEntity sign)) {
            cb.failure(404, "No sign there");
            return;
        }
        JsonObject o = new JsonObject();
        o.add("front", lines(sign, SignTextSlot.FRONT));
        o.add("back", lines(sign, SignTextSlot.BACK));
        cb.success(o.toString());
    }

    private static JsonArray lines(SignBlockEntity sign, SignTextSlot slot) {
        JsonArray a = new JsonArray();
        for (var line : sign.getText(slot).getMessages(false)) a.add(line.getString());
        return a;
    }

    /** The open menu: a server's chest GUI, a villager, or nothing. */
    static JsonObject menu(Minecraft mc, LocalPlayer p) {
        JsonObject o = new JsonObject();
        var screen = mc.gui.screen();
        boolean open = screen instanceof AbstractContainerScreen<?>;
        o.addProperty("open", open);
        if (!open) return o;
        AbstractContainerMenu menu = p.containerMenu;
        o.addProperty("title", screen.getTitle().getString());
        o.addProperty("id", menu.containerId);
        JsonArray slots = new JsonArray();
        int own = 0;
        for (int i = 0; i < menu.slots.size(); i++) {
            var slot = menu.slots.get(i);
            if (slot.container != p.getInventory()) own++;
            slots.add(item(i, slot.getItem()));
        }
        // Slots before this index are the menu's own; the rest are the player's inventory.
        o.addProperty("menuSlots", own);
        o.add("slots", slots);
        return o;
    }

    // ---------- menus and items ----------

    static ContainerInput inputOf(String type) {
        return switch (type.isEmpty() ? "pickup" : type.toLowerCase(Locale.ROOT)) {
            case "pickup" -> ContainerInput.PICKUP;
            case "quick_move" -> ContainerInput.QUICK_MOVE;
            case "swap" -> ContainerInput.SWAP;
            case "clone" -> ContainerInput.CLONE;
            case "throw" -> ContainerInput.THROW;
            case "pickup_all" -> ContainerInput.PICKUP_ALL;
            default -> throw new IllegalArgumentException();
        };
    }

    private static void click(Minecraft mc, LocalPlayer p, JsonObject args, CefQueryCallback cb) {
        if (!(mc.gui.screen() instanceof AbstractContainerScreen<?>)) {
            cb.failure(409, "No menu is open");
            return;
        }
        AbstractContainerMenu menu = p.containerMenu;
        int slot = args.get("slot").getAsInt();
        int button = args.has("button") ? args.get("button").getAsInt() : 0;
        if (slot < 0 || slot >= menu.slots.size() || button < 0 || button > 40) throw new IllegalArgumentException();
        mc.gameMode.handleContainerInput(menu.containerId, slot, button, inputOf(str(args, "type")), p);
        cb.success(menu(mc, p).toString());
    }

    /** Moves a stack inside the player's inventory (slots 9 to 44 of its menu), as three clicks would. */
    private static void move(Minecraft mc, LocalPlayer p, JsonObject args, CefQueryCallback cb) {
        if (p.containerMenu != p.inventoryMenu) {
            cb.failure(409, "Close the open menu first");
            return;
        }
        int from = args.get("from").getAsInt(), to = args.get("to").getAsInt();
        if (from < 9 || from > 44 || to < 9 || to > 44 || from == to) throw new IllegalArgumentException();
        int id = p.inventoryMenu.containerId;
        mc.gameMode.handleContainerInput(id, from, 0, ContainerInput.PICKUP, p);
        mc.gameMode.handleContainerInput(id, to, 0, ContainerInput.PICKUP, p);
        if (!p.inventoryMenu.getCarried().isEmpty())
            mc.gameMode.handleContainerInput(id, from, 0, ContainerInput.PICKUP, p);
        cb.success(inventory(p).toString());
    }

    // ---------- the world ----------

    private static boolean actingFor(String app, CefQueryCallback cb) {
        if (app.equals(acting)) return true;
        cb.failure(409, "Call desktop.stepAside first: the player has to see what the app does");
        return false;
    }

    private static void useBlock(Minecraft mc, LocalPlayer p, JsonObject args, CefQueryCallback cb) {
        if (acting == null) {
            cb.failure(409, "Call desktop.stepAside first: the player has to see what the app does");
            return;
        }
        BlockPos pos = at(args);
        Vec3 center = Vec3.atCenterOf(pos);
        Vec3 eye = p.getEyePosition();
        if (eye.distanceToSqr(center) > REACH * REACH) {
            cb.failure(409, "That block is out of reach");
            return;
        }
        Direction face = args.has("face") ? Direction.byName(str(args, "face"))
                : Direction.getApproximateNearest(eye.subtract(center));
        if (face == null) throw new IllegalArgumentException();
        // A shop sign buys or sells, at a price the app can't promise: the player says yes first.
        // (signAllowed is set only here, never from the app's arguments.)
        boolean allowed = signAllowed;
        signAllowed = false;
        if (!allowed && mc.level.getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.SignBlock) {
            String app = acting;
            Desktop.ask(app + " wants to click a sign", "Shop signs buy or sell at once, and the price isn't known before the click.", yes -> {
                if (!yes) {
                    cb.failure(403, "The player said no");
                    return;
                }
                signAllowed = true;
                run(app, "block.use", args, cb);
            });
            return;
        }
        p.lookAt(EntityAnchorArgument.Anchor.EYES, center);
        Vec3 hit = center.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        var result = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, pos, false));
        JsonObject o = new JsonObject();
        o.addProperty("result", result.getClass().getSimpleName());
        cb.success(o.toString());
    }

    private static void useEntity(Minecraft mc, LocalPlayer p, JsonObject args, CefQueryCallback cb) {
        if (acting == null) {
            cb.failure(409, "Call desktop.stepAside first: the player has to see what the app does");
            return;
        }
        Entity e = mc.level.getEntity(args.get("id").getAsInt());
        if (e == null) {
            cb.failure(404, "No such character nearby");
            return;
        }
        Vec3 center = e.getBoundingBox().getCenter();
        if (p.getEyePosition().distanceToSqr(center) > REACH * REACH) {
            cb.failure(409, "That character is out of reach");
            return;
        }
        p.lookAt(EntityAnchorArgument.Anchor.EYES, center);
        var result = mc.gameMode.interact(p, e, new EntityHitResult(e, center), InteractionHand.MAIN_HAND);
        JsonObject o = new JsonObject();
        o.addProperty("result", result.getClass().getSimpleName());
        cb.success(o.toString());
    }

    // ---------- the desktop around app actions ----------

    /** A menu may open over the desktop: keep the page, and bring the desktop back when it closes. */
    static void expectMenu() {
        if (Minecraft.getInstance().gui.screen() instanceof DesktopScreen) {
            Desktop.keepOpen = true;
            keepSince = System.currentTimeMillis();
            backAfterMenu = true;
        }
    }

    private static void reshowAfterMenu() {
        if (!backAfterMenu) return;
        backAfterMenu = false;
        keepSince = 0;
        if (Desktop.alive() && acting == null) Minecraft.getInstance().gui.setScreen(new DesktopScreen());
    }

    /** Ends a stepped-aside app's turn and shows the desktop again. */
    private static void giveBack(Minecraft mc) {
        if (acting == null) return;
        acting = null;
        if (Desktop.alive() && !(mc.gui.screen() instanceof DesktopScreen)) mc.gui.setScreen(new DesktopScreen());
        AppEvents.fire("desktop.returned", new JsonObject());
    }

    /** Forgets the acting app, a running plan and held calls: on leaving a server. */
    public static void reset() {
        AppCommands.reset();
        Bridge.reset();
        acting = null;
        backAfterMenu = false;
        keepSince = 0;
    }

    /**
     * END_CLIENT_TICK: Esc or the SSC key ends an app's turn; so does a minute
     * without actions. Also moves plans along and times out held calls.
     */
    public static void tick(Minecraft mc) {
        AppCommands.tick(mc);
        Bridge.tick();
        var screen = mc.gui.screen();
        if (acting != null) {
            // A bridge question over the desktop keeps the app's turn.
            if (screen instanceof DesktopScreen && Desktop.pendingAsk() == null) {
                acting = null;
                AppEvents.fire("desktop.returned", new JsonObject());
            } else if (screen instanceof PauseScreen || System.currentTimeMillis() - lastAction > IDLE_MS) {
                giveBack(mc);
            }
        }
        // A menu an app opened from the desktop closed: show the desktop again.
        if (backAfterMenu && lastScreen instanceof AbstractContainerScreen<?> && screen == null) reshowAfterMenu();
        // A command that opened no menu leaves the next close of the desktop as it was.
        if (keepSince > 0 && System.currentTimeMillis() - keepSince > 3000 && screen instanceof DesktopScreen) {
            Desktop.keepOpen = false;
            backAfterMenu = false;
            keepSince = 0;
        }
        lastScreen = screen;
    }

    /** HUD: which app is acting and how to stop it, and what an app just ran in Auto. */
    public static void hud(GuiGraphicsExtractor c, DeltaTracker tick) {
        int y = 6;
        if (acting != null) {
            pill(c, acting + " is acting. Esc to stop", y);
            y += 20;
        }
        if (notice != null && System.currentTimeMillis() < noticeUntil) pill(c, notice, y);
    }

    private static void pill(GuiGraphicsExtractor c, String text, int y) {
        var label = Sk.t(text, Sk.SMALL_BOLD);
        int w = Sk.width(label) + 16;
        int x = (c.guiWidth() - w) / 2;
        Sk.round(c, 5, x, y, w, 16, Sk.BAR);
        Sk.text(c, label, x + 8, y, 16, Sk.TEXT);
    }

    // ---------- arguments ----------

    static String str(JsonObject args, String key) {
        return args.has(key) && args.get(key).isJsonPrimitive() ? args.get(key).getAsString().trim() : "";
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    static BlockPos at(JsonObject args) {
        return new BlockPos(args.get("x").getAsInt(), args.get("y").getAsInt(), args.get("z").getAsInt());
    }
}
