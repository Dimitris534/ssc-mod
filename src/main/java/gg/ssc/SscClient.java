package gg.ssc;

import com.mojang.brigadier.arguments.StringArgumentType;
import gg.ssc.capture.ChatGate;
import gg.ssc.capture.HistoryWalk;
import gg.ssc.capture.RegisterMode;
import gg.ssc.capture.ShopScan;
import gg.ssc.io.Uploads;
import gg.ssc.link.Link;
import gg.ssc.ui.Screens;
import gg.ssc.ui.Toasts;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import com.mojang.blaze3d.platform.InputConstants;
import gg.ssc.world.Chests;
import gg.ssc.world.Outlines;
import gg.ssc.world.Waypoint;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.resources.Identifier;
import net.minecraft.core.BlockPos;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/**
 * SSC mod entry point. ADR-0023: startup only reads the config and registers hooks;
 * maps, screens and parsers are made on first join or first open.
 */
public final class SscClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("ssc");

    /** The SSC key: I unless rebound (26.3 binds O to Friends), under its own SSC category in Controls. */
    private static final KeyMapping.Category SSC_KEYS = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("ssc", "ssc"));
    private static final KeyMapping KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.ssc.open", InputConstants.Type.KEYBOARD, InputConstants.KEY_I, SSC_KEYS));
    /** Draws the chest outlines again and refreshes the SSC desktop page. */
    private static final KeyMapping REFRESH_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.ssc.refresh", InputConstants.Type.KEYBOARD, InputConstants.KEY_R, SSC_KEYS));
    /** The in-game desktop's cursor key: / unless rebound. While the desktop is pinned it opens the cursor over it instead of chat (ADR-0043). */
    private static final KeyMapping CURSOR_KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.ssc.cursor", InputConstants.Type.KEYBOARD, InputConstants.KEY_SLASH, KeyMapping.Category.register(Identifier.fromNamespaceAndPath("ssc", "desktop"))));
    private static boolean welcomeDue;
    private static boolean openDue;

    /** The player's own SSC key, as the welcome screen names it. */
    public static String keyName() {
        return KEY.getTranslatedKeyMessage().getString();
    }

    /** Whether a key press inside a screen is the SSC key, which closes SSC again. */
    public static boolean isSscKey(net.minecraft.client.input.KeyEvent input) {
        return KEY.matches(input);
    }

    @Override
    public void onInitializeClient() {
        Config.load();
        Config.get().moveTokens();
        gg.ssc.ui.Look.fromConfig();
        // ADR-0044: the list of servers the mod works on. No token.
        Stoneworks.refresh();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> {
            // Off the servers SSC lists, /ssc is not even suggested (ADR-0044).
            var ssc = literal("ssc").requires(src -> Stoneworks.here()).executes(ctx -> {
                openSsc();
                return 1;
            });
            // Until the screens arrive (phase 5): register mode from a command, in dev builds only,
            // so players only ever see /ssc.
            if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
                ssc.then(literal("register").then(argument("location", StringArgumentType.greedyString())
                        .executes(ctx -> {
                            startRegistering(StringArgumentType.getString(ctx, "location"));
                            return 1;
                        })));
                ssc.then(literal("stop").executes(ctx -> {
                    RegisterMode.stop();
                    return 1;
                }));
                ssc.then(literal("waypoint").then(argument("x", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                        .then(argument("y", com.mojang.brigadier.arguments.IntegerArgumentType.integer())
                        .then(argument("z", com.mojang.brigadier.arguments.IntegerArgumentType.integer()).executes(ctx -> {
                            BlockPos pos = new BlockPos(
                                    com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "x"),
                                    com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "y"),
                                    com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "z"));
                            Waypoint.show(pos, Chests.dimOf(ctx.getSource().getLevel()), "Waypoint");
                            return 1;
                        })))));
            }
            dispatcher.register(ssc);
        });
        // ADR-0044: every hook below does nothing off the servers SSC lists.
        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
            if (!Stoneworks.here()) return true;
            return ChatGate.allow(message, overlay);
        });
        net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents.COMMAND.register(command -> {
            if (Stoneworks.here()) ShopScan.command(command);
        });
        AttackBlockCallback.EVENT.register((player, level, hand, pos, dir) ->
                Stoneworks.here() ? ShopScan.attack(player, level, hand, pos, dir) : net.minecraft.world.InteractionResult.PASS);
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((player, level, hand, hit) ->
                !Stoneworks.here() ? net.minecraft.world.InteractionResult.PASS
                        // A click on a block screen stops here: FAIL sends the server nothing (ADR-0075).
                        : gg.ssc.desktop.Walls.takesClick() ? net.minecraft.world.InteractionResult.FAIL : ShopScan.use(player, level, hand, hit));
        net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.register((player, level, hand) ->
                level.isClientSide() && Stoneworks.here() && gg.ssc.desktop.Walls.takesClick()
                        ? net.minecraft.world.InteractionResult.FAIL : net.minecraft.world.InteractionResult.PASS);
        LevelRenderEvents.COLLECT_SUBMITS.register(ctx -> { if (Stoneworks.here()) Outlines.render(ctx); });
        LevelRenderEvents.COLLECT_SUBMITS.register(ctx -> { if (Stoneworks.here()) Waypoint.render(ctx); });
        LevelRenderEvents.COLLECT_SUBMITS.register(ctx -> { if (Stoneworks.here()) gg.ssc.world.AppMarks.render(ctx); });
        LevelRenderEvents.COLLECT_SUBMITS.register(ctx -> { if (Stoneworks.here()) gg.ssc.desktop.Walls.render(ctx); });
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            boolean here = Stoneworks.here();
            while (KEY.consumeClick())
                if (here && mc.gui.screen() == null && !(mc.player != null && mc.player.isShiftKeyDown() && gg.ssc.desktop.Walls.key(mc)))
                    openDue = true;
            // The vanilla command key shares / and opens chat on the same tick: swap it for the desktop.
            boolean cursor = false;
            while (CURSOR_KEY.consumeClick()) cursor = here;
            boolean refresh = false;
            while (REFRESH_KEY.consumeClick()) refresh = here && mc.gui.screen() == null;
            if (refresh) {
                Chests.rescan(mc);
                gg.ssc.desktop.Desktop.refreshPage();
                mc.gui.hud.setOverlayMessage(net.minecraft.network.chat.Component.literal("SSC refreshed"), false);
            }
            if (!here) {
                openDue = false;
                welcomeDue = false;
                return;
            }
            if (cursor && gg.ssc.desktop.Desktop.alive() && gg.ssc.desktop.Desktop.pinned()
                    && (mc.gui.screen() == null || mc.gui.screen() instanceof net.minecraft.client.gui.screens.ChatScreen))
                gg.ssc.desktop.Chromium.openDesktop();
            gg.ssc.desktop.Desktop.tick(mc);
            gg.ssc.desktop.Walls.tick(mc);
            gg.ssc.desktop.AppActions.tick(mc);
            gg.ssc.desktop.AppEvents.tick(mc);
            // Screens open on a tick with no other screen up: after /ssc's chat closes,
            // and after the terrain screen on joining.
            if (mc.gui.screen() == null && mc.player != null) {
                if (openDue) {
                    openDue = false;
                    gg.ssc.desktop.Walls.toPanel();
                    Screens.openSsc();
                } else if (welcomeDue) {
                    welcomeDue = false;
                    mc.gui.setScreen(new Screens.Welcome());
                }
            }
            Waypoint.tick(mc);
            gg.ssc.capture.ChestOpen.tick(mc);
            ShopScan.tick(mc);
            Chests.tick(mc);
        });
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("ssc", "scan_tags"), (c, t) -> { if (Stoneworks.here()) gg.ssc.world.Outlines.hud(c, t); });
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("ssc", "desktop"), (c, t) -> { if (Stoneworks.here()) gg.ssc.desktop.Desktop.hud(c, t); });
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("ssc", "app_marks"), (c, t) -> { if (Stoneworks.here()) gg.ssc.world.AppMarks.hud(c, t); });
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("ssc", "app_acting"), (c, t) -> { if (Stoneworks.here()) gg.ssc.desktop.AppActions.hud(c, t); });
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("ssc", "toasts"), (c, t) -> { if (Stoneworks.here()) Toasts.render(c, t); });
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> { if (Stoneworks.here()) Chests.chunkLoaded(level, chunk); });
        // Anything spooled in an earlier session goes up once the player is in a world,
        // the chest list loads, and the history walk starts 30 s later.
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (!Stoneworks.here()) return;
            // Started before launch (PreLaunch); this retries a download that failed.
            gg.ssc.desktop.ChromiumFiles.prepare();
            gg.ssc.link.Link.replaceToken();
            Uploads.kick();
            Chests.joined();
            gg.ssc.ui.Look.refresh();
            welcomeDue = !Config.get().welcomeHidden;
            HistoryWalk.joined();
            gg.ssc.io.UpdateCheck.joined();
            gg.ssc.io.ItemRegistry.joined();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            gg.ssc.desktop.Walls.left();
            gg.ssc.desktop.Desktop.close();
            gg.ssc.desktop.AppActions.reset();
            gg.ssc.world.AppMarks.clearAll();
            HistoryWalk.left();
            gg.ssc.capture.BankRun.stop();
            RegisterMode.stop();
            Waypoint.clear();
            Chests.left();
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            gg.ssc.desktop.Desktop.close();
            gg.ssc.mcef.Mcef.gameStopping();
        });
        // Dev tools (Recorder, Preview) live in src/dev, which only runClient loads.
        if (FabricLoader.getInstance().isDevelopmentEnvironment()) {
            try {
                Class.forName("gg.ssc.dev.Dev").getMethod("init").invoke(null);
            } catch (ReflectiveOperationException e) {
                LOG.info("[SSC] no dev tools on the classpath");
            }
        }
    }

    /** What the SSC key and /ssc do: the link code until linked, then SSC home. */
    public static void openSsc() {
        openDue = true;
    }

    private static void startRegistering(String name) {
        List<Chests.Location> locs = Chests.locations();
        for (int i = 0; i < locs.size(); i++) {
            Chests.Location l = locs.get(i);
            if (l.mine() && l.name().equalsIgnoreCase(name.trim())) {
                RegisterMode.start(i);
                return;
            }
        }
        Toasts.show("scan", Toasts.Kind.WARN, "No such location", "Pick one of your locations on this server");
    }
}
