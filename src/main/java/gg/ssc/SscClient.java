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
    private static final KeyMapping KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.ssc.open", InputConstants.Type.KEYBOARD, InputConstants.KEY_I, KeyMapping.Category.register(Identifier.fromNamespaceAndPath("ssc", "ssc"))));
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
        gg.ssc.ui.Look.fromConfig();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> {
            var ssc = literal("ssc").executes(ctx -> {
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
        ClientReceiveMessageEvents.ALLOW_GAME.register(ChatGate::allow);
        AttackBlockCallback.EVENT.register(ShopScan::attack);
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register(ShopScan::use);
        LevelRenderEvents.COLLECT_SUBMITS.register(Outlines::render);
        LevelRenderEvents.COLLECT_SUBMITS.register(Waypoint::render);
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (KEY.consumeClick()) if (mc.gui.screen() == null) openDue = true;
            // Screens open on a tick with no other screen up: after /ssc's chat closes,
            // and after the terrain screen on joining.
            if (mc.gui.screen() == null && mc.player != null) {
                if (openDue) {
                    openDue = false;
                    Screens.openSsc();
                } else if (welcomeDue) {
                    welcomeDue = false;
                    mc.gui.setScreen(new Screens.Welcome());
                }
            }
            Waypoint.tick(mc);
            gg.ssc.capture.ChestOpen.tick(mc);
        });
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("ssc", "scan_tags"), gg.ssc.world.Outlines::hud);
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("ssc", "toasts"), Toasts::render);
        ClientChunkEvents.CHUNK_LOAD.register(Chests::chunkLoaded);
        // Anything spooled in an earlier session goes up once the player is in a world,
        // the chest list loads, and the history walk starts 30 s later.
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            Uploads.kick();
            Chests.joined();
            gg.ssc.ui.Look.refresh();
            welcomeDue = !Config.get().welcomeHidden;
            HistoryWalk.joined();
            gg.ssc.io.UpdateCheck.joined();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            HistoryWalk.left();
            gg.ssc.capture.BankRun.stop();
            Screens.Remote.clear();
            RegisterMode.stop();
            Waypoint.clear();
            Chests.left();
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
