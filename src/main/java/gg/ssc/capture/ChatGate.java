package gg.ssc.capture;

import net.minecraft.network.chat.Component;

import java.util.regex.Pattern;

/**
 * The mod's one chat hook, and its privacy line: only lines a history walk, a sign
 * click, a banking command (BankRun) or an /iteminfo (ItemAsk) asks for are read, and
 * only whitelisted ones leave the PC. Lines the mod reads stay out of chat (design doc,
 * Hidden ChestShop lines), except an /iteminfo answer. While nothing is listening it
 * returns at once, without reading the line (ADR-0023).
 */
public final class ChatGate {
    private ChatGate() {}

    private static final Pattern FORMAT_CODES = Pattern.compile("§.");

    /** ClientReceiveMessageEvents.ALLOW_GAME: false hides the line. */
    public static boolean allow(Component message, boolean overlay) {
        if (overlay) return true;
        boolean scan = ShopScan.listening();
        boolean bank = BankRun.listening();
        boolean item = ItemAsk.listening();
        if (!scan && !bank && !item && !HistoryWalk.listening()) return true;
        String raw = message.getString();
        if (raw.indexOf('§') >= 0) raw = FORMAT_CODES.matcher(raw).replaceAll("");
        raw = raw.trim();
        if (raw.isEmpty()) return !scan;
        if (item) ItemAsk.line(raw);
        if (bank && BankRun.line(raw)) return false;
        if (scan && ShopScan.line(raw)) return false;
        return !HistoryWalk.listening() || !HistoryWalk.line(raw);
    }
}
