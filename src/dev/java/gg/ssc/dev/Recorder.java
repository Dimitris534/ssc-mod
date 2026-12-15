package gg.ssc.dev;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import gg.ssc.Config;
import gg.ssc.SscClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * A research tool, off unless "recorder": true is in config/ssc.json. It writes,
 * in the game folder:
 * - ssc-commands.txt: every command the server offers, as the / list knows them
 * - ssc-recorder.log: server messages (chat and action bar, not players' chat),
 *   the menus that open with each item's name and lines, and command suggestions
 * And it runs lines written into ssc-run.txt, one every few seconds:
 * - a command starting with a phrase in recorderAllow (read-only commands)
 * - "suggest <partial command>", to log what the server suggests
 * - "click <item name>" in the open menu, only names in recorderClickAllow
 *   (menu buttons can move money), and "close" to close the menu
 * Nothing is uploaded.
 */
public final class Recorder {
    private Recorder() {}

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int RUN_EVERY_TICKS = 60;
    private static int ticks;
    private static int dumpIn = -1;
    private static net.minecraft.client.gui.screens.Screen menu;
    private static int menuIn;

    public static boolean on() {
        return Config.get().recorder;
    }

    private static Path dir() {
        return Minecraft.getInstance().gameDirectory.toPath();
    }

    private static void log(String kind, String text) {
        try {
            Files.writeString(dir().resolve("ssc-recorder.log"),
                    "[" + LocalTime.now().format(TIME) + "] " + kind + ": " + text + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            SscClient.LOG.warn("[SSC] recorder write failed", e);
        }
    }

    /** ClientReceiveMessageEvents.GAME: server messages, overlay true for the action bar. */
    public static void message(Component message, boolean overlay) {
        if (!on()) return;
        log(overlay ? "actionbar" : "chat", message.getString());
        // Clickable parts, such as [Open bank]: what clicking them would do.
        message.visit((style, text) -> {
            net.minecraft.network.chat.ClickEvent e = style.getClickEvent();
            if (e != null) log("link", "[" + text.trim() + "] " + e);
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);
    }

    /** On joining: the command list arrives with the world, so write it a few seconds later. */
    public static void joined() {
        if (on()) dumpIn = 100;
    }

    /** ScreenEvents.AFTER_INIT: chest menus and server dialogs; their contents settle just after opening. */
    public static void screen(Object screen) {
        if (!on() || !(screen instanceof net.minecraft.client.gui.screens.Screen s)) return;
        if (s.getClass().getName().startsWith("gg.ssc.")) return;
        menu = s;
        menuIn = 20;
    }

    public static void tick(Minecraft mc) {
        if (!on()) return;
        if (dumpIn > 0 && --dumpIn == 0) dumpCommands(mc);
        if (menu != null && --menuIn <= 0) {
            if (mc.gui.screen() == menu) dumpMenu(menu);
            menu = null;
        }
        if (++ticks % RUN_EVERY_TICKS == 0) runNext(mc);
    }

    private static void dumpCommands(Minecraft mc) {
        ClientPacketListener h = mc.getConnection();
        if (h == null) return;
        StringBuilder out = new StringBuilder("Commands this server offers, " + LocalTime.now().format(TIME) + "\n");
        for (CommandNode<ClientSuggestionProvider> child : h.getCommands().getRoot().getChildren())
            walk(child, "/", out, 0);
        try {
            Files.writeString(dir().resolve("ssc-commands.txt"), out.toString(), StandardCharsets.UTF_8);
            log("recorder", "wrote ssc-commands.txt");
        } catch (IOException e) {
            SscClient.LOG.warn("[SSC] recorder write failed", e);
        }
    }

    private static void walk(CommandNode<ClientSuggestionProvider> node, String prefix, StringBuilder out, int depth) {
        String part;
        if (node instanceof LiteralCommandNode<?> l) part = l.getLiteral();
        else if (node instanceof ArgumentCommandNode<?, ?> a) part = "<" + a.getName() + ":" + a.getType().getClass().getSimpleName() + ">";
        else part = node.getName();
        String path = prefix + part;
        if (node.getCommand() != null) out.append(path).append('\n');
        if (node.getRedirect() != null) out.append(path).append(" -> same as ").append(node.getRedirect().getName()).append('\n');
        if (depth > 10) return;
        for (CommandNode<ClientSuggestionProvider> child : node.getChildren()) walk(child, path + " ", out, depth + 1);
    }

    /** Every widget on a screen, including those inside scroll areas and layouts. */
    private static java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets(net.minecraft.client.gui.components.events.ContainerEventHandler parent) {
        java.util.List<net.minecraft.client.gui.components.AbstractWidget> out = new java.util.ArrayList<>();
        for (net.minecraft.client.gui.components.events.GuiEventListener child : parent.children()) {
            if (child instanceof net.minecraft.client.gui.components.AbstractWidget w) out.add(w);
            if (child instanceof net.minecraft.client.gui.components.events.ContainerEventHandler c) out.addAll(widgets(c));
        }
        return out;
    }

    private static void dumpMenu(net.minecraft.client.gui.screens.Screen screen) {
        log("menu", screen.getTitle().getString() + " (" + screen.getClass().getSimpleName() + ")");
        // Dialogs and other screens: every widget's text, buttons marked.
        for (net.minecraft.client.gui.components.AbstractWidget w : widgets(screen)) {
            String text = w.getMessage().getString().trim();
            if (text.isEmpty()) continue;
            log("menu", "  " + w.getClass().getSimpleName() + (w.isActive() ? "" : " (off)") + ": " + text);
        }
        if (!(screen instanceof AbstractContainerScreen<?> s)) return;
        for (Slot slot : s.getMenu().slots) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || slot.container == Minecraft.getInstance().player.getInventory()) continue;
            StringBuilder line = new StringBuilder("  slot " + slot.index + ": " + stack.getHoverName().getString());
            if (stack.getCount() > 1) line.append(" x").append(stack.getCount());
            ItemLore lore = stack.get(DataComponents.LORE);
            if (lore != null) for (Component l : lore.lines()) line.append(" | ").append(l.getString());
            log("menu", line.toString());
        }
    }

    /** One line of ssc-run.txt every few seconds: an allowed command, or suggest <partial>. */
    private static void runNext(Minecraft mc) {
        Path file = dir().resolve("ssc-run.txt");
        ClientPacketListener h = mc.getConnection();
        if (h == null || !Files.exists(file)) return;
        try {
            List<String> lines = new java.util.ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8));
            while (!lines.isEmpty() && lines.getFirst().isBlank()) lines.removeFirst();
            if (lines.isEmpty()) return;
            String line = lines.removeFirst().trim();
            Files.write(file, lines, StandardCharsets.UTF_8);
            String command = line.startsWith("/") ? line.substring(1) : line;
            if (command.startsWith("suggest ")) {
                suggest(h, command.substring(8));
                return;
            }
            if (command.startsWith("click ")) {
                click(mc, command.substring(6).trim());
                return;
            }
            if (command.equals("dump")) {
                if (mc.gui.screen() != null) dumpMenu(mc.gui.screen());
                else log("refused", "dump (no screen open)");
                return;
            }
            if (command.equals("close")) {
                log("run", "close");
                if (mc.player != null) mc.player.closeContainer();
                return;
            }
            if (!allowed(command)) {
                log("refused", "/" + command + " (not in recorderAllow)");
                return;
            }
            log("run", "/" + command);
            h.sendCommand(command);
        } catch (IOException e) {
            SscClient.LOG.warn("[SSC] recorder run failed", e);
        }
    }

    /** Left-click the first item with that name in the open menu, then record the menu again. */
    private static void click(Minecraft mc, String name) {
        boolean listed = Config.get().recorderClickAllow.stream().anyMatch(a -> a.equals("*") || a.equalsIgnoreCase(name));
        if (!listed) {
            log("refused", "click " + name + " (not in recorderClickAllow)");
            return;
        }
        net.minecraft.client.gui.screens.Screen open = mc.gui.screen();
        if (open != null && !(open instanceof AbstractContainerScreen<?>)) {
            // A dialog: press the widget with that text, as a mouse click on its middle.
            for (net.minecraft.client.gui.components.AbstractWidget w : widgets(open)) {
                if (!w.isActive() || !w.getMessage().getString().trim().equalsIgnoreCase(name)) continue;
                log("run", "click " + name + " (" + w.getClass().getSimpleName() + ")");
                double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
                w.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(x, y,
                        new net.minecraft.client.input.MouseButtonInfo(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                menu = null;
                return;
            }
            log("refused", "click " + name + " (no such button in " + open.getTitle().getString() + ")");
            return;
        }
        if (!(open instanceof AbstractContainerScreen<?> s) || mc.gameMode == null || mc.player == null) {
            log("refused", "click " + name + " (no menu open)");
            return;
        }
        for (Slot slot : s.getMenu().slots) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || slot.container == mc.player.getInventory()) continue;
            if (!stack.getHoverName().getString().trim().equalsIgnoreCase(name)) continue;
            log("run", "click " + name + " (slot " + slot.index + ")");
            mc.gameMode.handleContainerInput(s.getMenu().containerId, slot.index, 0,
                    net.minecraft.world.inventory.ContainerInput.PICKUP, mc.player);
            menu = s;
            menuIn = 20;
            return;
        }
        log("refused", "click " + name + " (no such item in " + s.getTitle().getString() + ")");
    }

    private static boolean allowed(String command) {
        String c = command.toLowerCase().trim();
        for (String a : Config.get().recorderAllow) {
            String p = a.toLowerCase().trim();
            if (p.equals("*")) return true;
            if (c.equals(p) || c.startsWith(p + " ")) return true;
        }
        return false;
    }

    /** What the / list would show after typing partial; the server answers its own arguments. */
    private static void suggest(ClientPacketListener h, String partial) {
        CommandDispatcher<ClientSuggestionProvider> d = h.getCommands();
        ParseResults<ClientSuggestionProvider> parse = d.parse(partial, h.getSuggestionsProvider());
        d.getCompletionSuggestions(parse).thenAccept(s -> {
            StringBuilder out = new StringBuilder();
            for (Suggestion one : s.getList()) out.append(one.getText()).append(", ");
            log("suggest", "/" + partial + " -> " + (out.isEmpty() ? "(none)" : out.substring(0, out.length() - 2)));
        });
    }
}
