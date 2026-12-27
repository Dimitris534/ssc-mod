package gg.ssc.capture;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the mod itself needs from a Shop Information reply: whose shop it is and its
 * item. SSC reads the rest from the raw text. One chat message can hold several lines
 * (the first holds the title, owner, stock and item). No game classes here, so it can
 * be tested.
 *
 * @param item  the item as ChestShop names it, code included ("Potion#jKD"), or null
 * @param owner the shop account, or null
 */
record ShopReply(String item, String owner) {
    private static final Pattern PRICE = Pattern.compile("^\\s*(Buy|Sell)\\s+\\d");
    private static final Pattern ITEM = Pattern.compile("^\\s*Item:\\s*(.+?)\\s*$");
    private static final Pattern OWNER = Pattern.compile("^\\s*Owner:\\s*(\\S+)\\s*$");
    /** ChestShop's command and its aliases. */
    private static final Set<String> COMMANDS = Set.of("shopinfo", "sinfo", "shop");

    static ShopReply of(List<String> messages) {
        String item = null, owner = null;
        // The first match counts: an item's lore can say anything further down.
        for (String message : messages)
            for (String line : message.split("\\R")) {
                Matcher i = ITEM.matcher(line);
                if (item == null && i.matches()) item = i.group(1);
                Matcher o = OWNER.matcher(line);
                if (owner == null && o.matches()) owner = o.group(1);
            }
        return new ShopReply(item, owner);
    }

    /** Whether a message is one of the reply's price lines, its last ones. */
    static boolean isPrice(String message) {
        return PRICE.matcher(message).find();
    }

    /** The item's name without its damage or code: "Potion#jKD" is "Potion". */
    static String plain(String item) {
        return item.replaceFirst("[:#].*$", "");
    }

    /** Whether a command, without its slash, asks ChestShop about the shop looked at. */
    static boolean asks(String command) {
        String c = command.trim().toLowerCase(Locale.ROOT);
        return COMMANDS.contains(c.startsWith("chestshop:") ? c.substring(10) : c);
    }
}
