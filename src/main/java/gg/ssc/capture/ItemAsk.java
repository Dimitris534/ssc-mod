package gg.ssc.capture;

import gg.ssc.link.Link;
import gg.ssc.ui.Toasts;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The player holds a special item and runs ChestShop's /iteminfo. The answer holds the item's
 * code ("Full Name: Paper#jEM"), so SSC can learn how that code looks (ADR-0077). The mod reads
 * the item in hand only then, and the answer stays in chat. Game thread only.
 */
final class ItemAsk {
    private ItemAsk() {}

    private static final long WAIT_MS = 3_000;
    /** ChestShop's command and its alias. */
    private static final Set<String> COMMANDS = Set.of("iteminfo", "iinfo");
    /** The name as the shop's reply has it; the "Shop Sign" line shortens it to fit a sign. */
    private static final Pattern CODE = Pattern.compile("(?m)^\\s*Full Name:\\s*(\\S.*#\\w+)\\s*$");

    private static ItemStack held;
    private static long at;

    static boolean listening() {
        return held != null && System.currentTimeMillis() - at < WAIT_MS;
    }

    /** The player ran a command: notes the item in hand when it asks ChestShop about it. */
    static void command(String command) {
        if (!asks(command) || !Link.linked()) return;
        var player = Minecraft.getInstance().player;
        ItemStack st = player == null ? ItemStack.EMPTY : player.getMainHandItem();
        held = st.getComponentsPatch().isEmpty() ? null : st.copy();
        at = System.currentTimeMillis();
    }

    /** A chat line while the answer is awaited. */
    static void line(String raw) {
        String code = code(raw);
        if (code == null) return;
        ItemStack st = held;
        held = null;
        if (ShopReply.plain(code).equalsIgnoreCase(ChestOpen.label(st)) && ItemLook.known(st, code))
            Toasts.show("look", Toasts.Kind.OK, "Item sent to SSC", code);
    }

    /** Whether a command, without its slash, asks ChestShop about the item in hand. */
    static boolean asks(String command) {
        String c = command.trim().toLowerCase(Locale.ROOT);
        return COMMANDS.contains(c.startsWith("chestshop:") ? c.substring(10) : c);
    }

    /** The code in ChestShop's answer, or null. */
    static String code(String raw) {
        Matcher m = CODE.matcher(raw);
        return m.find() ? m.group(1) : null;
    }
}
