package gg.ssc.desktop;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What each third-party app may do through the game bridge, for this player
 * (docs/design/third-party-apps.md). Staff approve an app's permissions,
 * commands and money ceilings; the player chooses in the app's setup wizard;
 * SSC hands the result to the mod at GET /mod/bridge-grants, by the app's
 * origin. Fetched when the desktop opens and when SSC's page says the
 * choices changed. Read and written on the game thread.
 */
final class Grants {
    private Grants() {}

    /**
     * One app on the player's desktop. setup: the player went through the app's
     * setup wizard for its current terms; until then it may do nothing.
     */
    record App(String id, String name, boolean setup, Set<String> permissions, List<String> commands,
               String mode, long moneyPerCall, long moneyPerDay, boolean autoAllowed) {
        boolean has(String permission) {
            return setup && permissions.contains(permission);
        }

        /** The money a command moves when it fits one of the app's commands, else null. */
        BigDecimal match(String command) {
            if (!has("commands.run")) return null;
            for (String pattern : commands) {
                BigDecimal money = CommandPattern.match(pattern, command);
                if (money != null) return money;
            }
            return null;
        }

        App withMode(String mode) {
            return new App(id, name, setup, permissions, commands, mode, moneyPerCall, moneyPerDay, autoAllowed);
        }
    }

    private static Map<String, App> byOrigin = Map.of();

    /** The app at an origin (scheme://host[:port]), or null when staff added none there. */
    static App of(String origin) {
        return origin == null ? null : byOrigin.get(origin);
    }

    /** Reads the API's {"apps": [...]}. An API from before the setup wizard sends only set-up apps. */
    static Map<String, App> parse(JsonObject body) {
        Map<String, App> out = new HashMap<>();
        if (body == null || !body.has("apps") || !body.get("apps").isJsonArray()) return out;
        for (JsonElement e : body.getAsJsonArray("apps")) {
            JsonObject o = e.getAsJsonObject();
            String origin = Bridge.originOf(o.get("origin").getAsString());
            if (origin == null) continue;
            Set<String> perms = new HashSet<>();
            // A permission this mod does not have, such as the old chat ones, is dropped here.
            for (JsonElement p : o.getAsJsonArray("permissions"))
                if (Consent.LABELS.containsKey(p.getAsString())) perms.add(p.getAsString());
            List<String> cmds = new ArrayList<>();
            for (JsonElement c : o.getAsJsonArray("commands")) {
                String pattern = c.isJsonObject() ? c.getAsJsonObject().get("pattern").getAsString() : c.getAsString();
                if (CommandPattern.parse(pattern) != null) cmds.add(pattern);
            }
            out.put(origin, new App(
                    o.has("id") ? o.get("id").getAsString() : "",
                    o.get("name").getAsString(),
                    !o.has("setup") || o.get("setup").getAsBoolean(),
                    Set.copyOf(perms), List.copyOf(cmds),
                    o.has("mode") ? o.get("mode").getAsString() : "ask",
                    o.has("moneyPerCall") ? o.get("moneyPerCall").getAsLong() : 0,
                    o.has("moneyPerDay") ? o.get("moneyPerDay").getAsLong() : 0,
                    o.has("autoAllowed") && o.get("autoAllowed").getAsBoolean()));
        }
        return out;
    }

    // ---------- money spent today, per app ----------

    static BigDecimal spentToday(String origin) {
        String entry = Config.get().appSpend.get(origin);
        if (entry == null) return BigDecimal.ZERO;
        String[] parts = entry.split(" ");
        if (parts.length != 2 || !parts[0].equals(LocalDate.now().toString())) return BigDecimal.ZERO;
        try {
            return new BigDecimal(parts[1]);
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    /** Counts a money command an app ran, and tells SSC so staff can see spend per app. */
    static void spent(String origin, String command, BigDecimal amount) {
        if (amount.signum() == 0) return;
        Config c = Config.get();
        c.appSpend.put(origin, LocalDate.now() + " " + spentToday(origin).add(amount).toPlainString());
        c.save();
        JsonObject body = new JsonObject();
        body.addProperty("origin", origin);
        body.addProperty("command", command);
        body.addProperty("amount", amount);
        send("/app-spend", body);
    }

    /** "Allow all for this app": Auto from now on, here and at SSC. */
    static void autoOn(String origin) {
        App app = of(origin);
        if (app == null) return;
        Map<String, App> next = new HashMap<>(byOrigin);
        next.put(origin, app.withMode("auto"));
        byOrigin = Map.copyOf(next);
        Consent.agree(origin, app.withMode("auto"));
        JsonObject body = new JsonObject();
        body.addProperty("origin", origin);
        send("/grant-mode", body);
    }

    private static void send(String path, JsonObject body) {
        String token = Config.get().token(Minecraft.getInstance().getUser().getProfileId());
        if (token == null) return;
        Worker.run(() -> {
            try {
                Api.call("POST", path, body, token, null);
            } catch (IOException ignored) {
                // Spend still counts here; SSC's copy is for staff only.
            }
        });
    }

    /** Fetches the grants again; {@code then} runs on the game thread with whether it worked. */
    static void refresh(java.util.function.Consumer<Boolean> then) {
        Minecraft mc = Minecraft.getInstance();
        String token = Config.get().token(mc.getUser().getProfileId());
        if (token == null) {
            byOrigin = Map.of();
            if (then != null) then.accept(false);
            return;
        }
        Worker.run(() -> {
            Api.Reply r = null;
            try {
                r = Api.call("GET", "/bridge-grants", null, token, null);
            } catch (IOException ignored) {
                // Keeps the last grants.
            }
            Api.Reply reply = r;
            Worker.toGame(() -> {
                boolean ok = reply != null && reply.ok();
                if (ok) byOrigin = parse(reply.body());
                if (then != null) then.accept(ok);
            });
        });
    }
}
