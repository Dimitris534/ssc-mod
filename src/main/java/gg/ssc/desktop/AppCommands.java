package gg.ssc.desktop;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import org.cef.callback.CefQueryCallback;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Commands third-party apps run for the player (docs/design/third-party-apps.md).
 * Each must fit one of the app's approved patterns. Ask mode asks every time;
 * Auto runs within the player's money limits and asks above them; a plan is a
 * list the app sends up front, asked once and run exactly as shown.
 * Game thread.
 */
final class AppCommands {
    private AppCommands() {}

    static final int MAX_STEPS = 20;
    static final long STEP_GAP_MS = 600;
    static final long PLAN_EXPIRES_MS = 5 * 60_000;

    private static final String NOT_APPROVED =
            "SSC staff have not approved that command for this app, or it doesn't fit the approved form.";

    /** command.run from a third-party app. */
    static void run(String origin, Grants.App app, JsonObject args, CefQueryCallback cb) {
        String command = clean(AppActions.str(args, "command"));
        BigDecimal money = command.isEmpty() ? null : app.match(command);
        if (money == null) {
            cb.failure(403, NOT_APPROVED);
            return;
        }
        Money.Decision d = Money.decide(app.mode(), money, app.moneyPerCall(), app.moneyPerDay(), Grants.spentToday(origin));
        if (d == Money.Decision.RUN) {
            send(origin, app, command, money, true, cb);
            return;
        }
        String title = app.name() + " wants to run /" + command;
        String detail = switch (d) {
            case OVER_CALL -> "That's " + coins(money) + ", over your limit of " + app.moneyPerCall() + " per command for this app.";
            case OVER_DAY -> "That's " + coins(money) + ", over your limit of " + app.moneyPerDay()
                    + " a day for this app (" + coins(Grants.spentToday(origin)) + " spent today).";
            default -> money.signum() > 0 ? "It moves " + coins(money) + "." : "It moves no money.";
        };
        // "Allow all" switches the app to Auto: offered only in Ask mode, when staff allow Auto.
        boolean offerAuto = d == Money.Decision.ASK && app.autoAllowed();
        List<String> options = offerAuto
                ? List.of("Allow", "Allow all for this app", "Deny")
                : List.of(d == Money.Decision.ASK ? "Allow" : "Allow once", "Deny");
        Desktop.ask(title, detail, offerAuto ? List.of("Allow all: its approved commands stop asking.", Consent.limits(app)) : List.of(), options, i -> {
            if (i == options.size() - 1) {
                cb.failure(403, "The player said no");
                return;
            }
            if (offerAuto && i == 1) Grants.autoOn(origin);
            send(origin, app, command, money, false, cb);
        });
    }

    /** commands.plan: {"title": ..., "steps": ["shop buy diamond 64", ...]}. */
    static void plan(String origin, Grants.App app, JsonObject args, CefQueryCallback cb) {
        String title = AppActions.str(args, "title");
        List<String> steps = new ArrayList<>();
        if (args.has("steps") && args.get("steps").isJsonArray())
            for (JsonElement e : args.getAsJsonArray("steps"))
                if (e.isJsonPrimitive()) steps.add(clean(e.getAsString()));
        if (steps.isEmpty() || steps.size() > MAX_STEPS || title.length() > 60) {
            cb.failure(400, "Send a title up to 60 characters and 1 to " + MAX_STEPS + " steps.");
            return;
        }
        BigDecimal total = BigDecimal.ZERO;
        List<BigDecimal> amounts = new ArrayList<>();
        for (String s : steps) {
            BigDecimal money = s.isEmpty() ? null : app.match(s);
            if (money == null) {
                cb.failure(403, NOT_APPROVED + " (/" + s + ")");
                return;
            }
            amounts.add(money);
            total = total.add(money);
        }
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) lines.add((i + 1) + "   /" + steps.get(i));
        lines.add(total.signum() > 0 ? "Money: " + coins(total) : "No money moves.");
        BigDecimal spent = Grants.spentToday(origin);
        if ("auto".equals(app.mode()) && total.signum() > 0 && spent.add(total).compareTo(BigDecimal.valueOf(app.moneyPerDay())) > 0)
            lines.add("That goes over your limit of " + app.moneyPerDay() + " a day for this app.");
        long askedAt = System.currentTimeMillis();
        Desktop.ask(app.name() + " wants to run " + steps.size() + (steps.size() == 1 ? " command" : " commands"),
                title.isEmpty() ? "One after another, exactly as listed." : title,
                lines, List.of("Run all " + steps.size(), "Deny"), i -> {
                    if (i != 0) {
                        cb.failure(403, "The player said no");
                        return;
                    }
                    if (System.currentTimeMillis() - askedAt > PLAN_EXPIRES_MS) {
                        cb.failure(408, "The plan waited too long. Send it again.");
                        return;
                    }
                    running = new Running(origin, app, List.copyOf(steps), List.copyOf(amounts), cb);
                    nextAt = System.currentTimeMillis();
                });
    }

    // ---------- a plan being run ----------

    private record Running(String origin, Grants.App app, List<String> steps, List<BigDecimal> amounts, CefQueryCallback cb) {}

    private static Running running;
    private static int done;
    private static long nextAt;

    /** END_CLIENT_TICK: the next step of a plan; Esc (the pause menu) stops it. */
    static void tick(Minecraft mc) {
        Running r = running;
        if (r == null) return;
        if (mc.gui.screen() instanceof PauseScreen || mc.getConnection() == null) {
            finish(true);
            return;
        }
        if (System.currentTimeMillis() < nextAt) return;
        String step = r.steps().get(done);
        Grants.spent(r.origin(), step, r.amounts().get(done));
        mc.getConnection().sendCommand(step);
        done++;
        nextAt = System.currentTimeMillis() + STEP_GAP_MS;
        if (done == r.steps().size()) finish(false);
    }

    private static void finish(boolean stopped) {
        Running r = running;
        JsonObject o = new JsonObject();
        o.addProperty("ran", done);
        o.addProperty("stopped", stopped);
        running = null;
        done = 0;
        if (r != null) r.cb().success(o.toString());
    }

    /** Forgets a plan: on leaving a server. */
    static void reset() {
        if (running != null) finish(true);
    }

    // ---------- helpers ----------

    private static void send(String origin, Grants.App app, String command, BigDecimal money, boolean auto, CefQueryCallback cb) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) {
            cb.failure(409, "Not in a world");
            return;
        }
        Grants.spent(origin, command, money);
        AppActions.expectMenu();
        mc.getConnection().sendCommand(command);
        if (auto) {
            String spent = money.signum() > 0 && app.moneyPerDay() > 0
                    ? ". Spent today " + coins(Grants.spentToday(origin)) + " of " + app.moneyPerDay()
                    : "";
            AppActions.notice(app.name() + " ran /" + command + " (Auto)" + spent);
        }
        cb.success("{}");
    }

    private static String clean(String command) {
        String c = command.trim();
        return c.startsWith("/") ? c.substring(1) : c;
    }

    private static String coins(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
    }
}
