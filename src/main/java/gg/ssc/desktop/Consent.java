package gg.ssc.desktop;

import gg.ssc.Config;
import gg.ssc.Config.AppConsent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The player's own yes to a third-party app, asked and kept by the mod (ADR-0072).
 * SSC says what an app may do, but the mod acts on it only as far as the player
 * agreed on this computer. A changed answer from SSC, whoever changed it, gets an
 * app nothing more until the player agrees again. Less than agreed needs no question.
 */
final class Consent {
    private Consent() {}

    /** The words staff and players see for each permission (LINK_APP_PERMISSIONS in packages/shared). */
    static final Map<String, String> LABELS = labels();

    private static final int MAX_COMMAND_LINES = 8;

    private static Map<String, String> labels() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("you.read", "See your name, position and items");
        m.put("world.show", "Show waypoints, outlines and notes");
        m.put("menus.act", "Use menus and move items for you");
        m.put("world.act", "Click blocks and characters near you");
        m.put("commands.run", "Run commands");
        return m;
    }

    static boolean covers(String origin, Grants.App app) {
        return covers(Config.get().appConsents.get(origin), app);
    }

    static boolean covers(AppConsent agreed, Grants.App app) {
        if (agreed == null || agreed.permissions == null || agreed.commands == null) return false;
        if (!agreed.permissions.containsAll(app.permissions())) return false;
        if (!app.has("commands.run")) return true;
        if (!agreed.commands.containsAll(app.commands())) return false;
        return !"auto".equals(app.mode())
                || agreed.auto && app.moneyPerCall() <= agreed.moneyPerCall && app.moneyPerDay() <= agreed.moneyPerDay;
    }

    static void agree(String origin, Grants.App app) {
        Config c = Config.get();
        c.appConsents.put(origin, of(app));
        c.save();
    }

    static AppConsent of(Grants.App app) {
        AppConsent a = new AppConsent();
        a.permissions = new ArrayList<>(app.permissions());
        a.commands = new ArrayList<>(app.commands());
        a.auto = "auto".equals(app.mode());
        a.moneyPerCall = app.moneyPerCall();
        a.moneyPerDay = app.moneyPerDay();
        return a;
    }

    /** What the question lists: everything the app would be able to do. */
    static List<String> lines(Grants.App app) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> l : LABELS.entrySet())
            if (app.has(l.getKey()) && !l.getKey().equals("commands.run")) out.add(l.getValue());
        if (app.has("commands.run") && !app.commands().isEmpty()) {
            boolean auto = "auto".equals(app.mode());
            out.add(auto ? "Run these commands without asking you:" : "Run these commands, asking you each time:");
            List<String> cmds = app.commands();
            for (String c : cmds.subList(0, Math.min(MAX_COMMAND_LINES, cmds.size())))
                out.add("   /" + (c.length() > 60 ? c.substring(0, 57) + "..." : c));
            if (cmds.size() > MAX_COMMAND_LINES) out.add("   and " + (cmds.size() - MAX_COMMAND_LINES) + " more");
            if (auto) out.add(limits(app));
        }
        return out;
    }

    /** The money an app may move on its own in Auto. */
    static String limits(Grants.App app) {
        if (app.moneyPerCall() <= 0 || app.moneyPerDay() <= 0) return "It asks before every command that moves money.";
        return "Money without asking: up to " + app.moneyPerCall() + " per command and " + app.moneyPerDay() + " a day.";
    }
}
