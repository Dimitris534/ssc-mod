package gg.ssc.desktop;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A command staff approved for third-party apps, as a pattern such as
 * "pay <to:player> <amount:money>" (docs/design/third-party-apps.md). Mirrors
 * parseCommandPattern and matchCommand in packages/shared/src/index.ts; both
 * run the vectors in packages/shared/command-patterns.json.
 */
final class CommandPattern {
    private CommandPattern() {}

    record Slot(String kind, String word, long min, long max) {}

    private static final Pattern LITERAL = Pattern.compile("^[a-z0-9_:-]{1,32}$");
    private static final Pattern SLOT = Pattern.compile("^<([a-z][a-zA-Z0-9]{0,15}):(player|item|word|money|text|int:(\\d{1,9})-(\\d{1,9}))>$");
    /**
     * Commands that speak for the player. No app may run them, whatever staff
     * approved: apps have no chat (ADR-0072). CHAT_COMMANDS in packages/shared is
     * the same list. A server's own chat command that is missing here is for
     * staff to refuse.
     */
    private static final Set<String> CHAT = Set.of("msg", "tell", "w", "whisper", "m", "t", "pm", "dm", "message", "r", "reply",
            "me", "say", "teammsg", "tm", "mail", "emsg", "etell", "ewhisper", "epm", "er", "ereply", "eme", "email",
            "g", "global", "l", "local", "ch", "channel", "chat", "tc", "nc", "ac", "pc", "townchat", "nationchat", "allychat",
            "partychat", "shout", "broadcast", "bc", "helpop");
    private static final Pattern PLAYER = Pattern.compile("^[A-Za-z0-9_]{3,16}$");
    private static final Pattern ITEM = Pattern.compile("^[a-z0-9_:.]{1,64}$");
    private static final Pattern WORD = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");
    // Plain digits only: no 1k, 1e9 or 1,000, so the server never reads a
    // bigger number than the one the caps counted.
    private static final Pattern MONEY = Pattern.compile("^\\d{1,9}(\\.\\d{1,2})?$");
    private static final Pattern INT = Pattern.compile("^\\d{1,9}$");
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x1f\\x7f]");

    /** The slots of a pattern, or null when it is not a valid one. */
    static List<Slot> parse(String pattern) {
        if (pattern.length() > 200 || !pattern.equals(pattern.trim()) || pattern.isEmpty()) return null;
        String[] tokens = pattern.split(" ", -1);
        if (tokens.length > 12) return null;
        List<Slot> out = new ArrayList<>();
        for (int i = 0; i < tokens.length; i++) {
            String t = tokens[i];
            if (LITERAL.matcher(t).matches()) {
                // "minecraft:msg" is msg.
                if (i == 0 && CHAT.contains(t.substring(t.lastIndexOf(':') + 1))) return null;
                out.add(new Slot("literal", t, 0, 0));
                continue;
            }
            Matcher m = SLOT.matcher(t);
            if (!m.matches() || i == 0) return null;
            String type = m.group(2);
            if (type.equals("text") && i != tokens.length - 1) return null;
            if (m.group(3) != null) {
                long min = Long.parseLong(m.group(3)), max = Long.parseLong(m.group(4));
                if (min > max) return null;
                out.add(new Slot("int", m.group(1), min, max));
            } else {
                out.add(new Slot(type, m.group(1), 0, 0));
            }
        }
        return out;
    }

    /** The money a command moves when it fits the pattern, or null when it does not fit. */
    static BigDecimal match(String pattern, String command) {
        List<Slot> slots = parse(pattern);
        if (slots == null) return null;
        String rest = command.startsWith("/") ? command.substring(1) : command;
        if (rest.length() > 256 || CONTROL.matcher(rest).find()) return null;
        BigDecimal money = BigDecimal.ZERO;
        for (int i = 0; i < slots.size(); i++) {
            Slot s = slots.get(i);
            if (s.kind().equals("text")) {
                if (rest.isEmpty() || rest.length() > 200) return null;
                rest = "";
                break;
            }
            int space = rest.indexOf(' ');
            String word = space < 0 ? rest : rest.substring(0, space);
            rest = space < 0 ? "" : rest.substring(space + 1);
            if (word.isEmpty()) return null;
            switch (s.kind()) {
                case "literal" -> {
                    if (!word.toLowerCase(Locale.ROOT).equals(s.word())) return null;
                }
                case "int" -> {
                    if (!INT.matcher(word).matches()) return null;
                    long n = Long.parseLong(word);
                    if (n < s.min() || n > s.max()) return null;
                }
                case "player" -> {
                    if (!PLAYER.matcher(word).matches()) return null;
                }
                case "item" -> {
                    if (!ITEM.matcher(word).matches()) return null;
                }
                case "word" -> {
                    if (!WORD.matcher(word).matches()) return null;
                }
                case "money" -> {
                    if (!MONEY.matcher(word).matches()) return null;
                    money = money.add(new BigDecimal(word));
                }
                default -> {
                    return null;
                }
            }
            if (i == slots.size() - 1 && !rest.isEmpty()) return null;
        }
        return rest.isEmpty() ? money : null;
    }
}
