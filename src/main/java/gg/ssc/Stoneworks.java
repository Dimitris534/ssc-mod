package gg.ssc;

import com.google.gson.JsonElement;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where the mod works (ADR-0044): only on the servers SSC lists, Stoneworks by
 * default. Anywhere else, singleplayer included, the mod does nothing: no
 * screens, toasts, outlines, chat changes, scans or uploads.
 */
public final class Stoneworks {
    private Stoneworks() {}

    /** Dev runs (runClient) work anywhere, so the mod can be tried in singleplayer. */
    private static final boolean ANYWHERE = Boolean.getBoolean("ssc.anywhere");

    /** True while the player is on a server the mod works on. */
    public static boolean here() {
        if (ANYWHERE) return true;
        ServerData server = Minecraft.getInstance().getCurrentServer();
        return server != null && allowed(server.ip, Config.get().serverHosts);
    }

    /** Whether a server address, as typed in Minecraft, is one of the hosts or a subdomain of one. */
    static boolean allowed(String address, List<String> hosts) {
        String host = hostOf(address);
        if (host.isEmpty() || hosts == null) return false;
        for (String h : hosts) {
            String want = h.toLowerCase(Locale.ROOT);
            if (host.equals(want) || host.endsWith("." + want)) return true;
        }
        return false;
    }

    /** "Play.Stoneworks.gg:25565" to "play.stoneworks.gg". */
    static String hostOf(String address) {
        if (address == null) return "";
        String a = address.trim().toLowerCase(Locale.ROOT);
        if (a.startsWith("[")) {
            int end = a.indexOf(']');
            return end > 0 ? a.substring(1, end) : "";
        }
        int colon = a.indexOf(':');
        if (colon >= 0 && a.indexOf(':', colon + 1) < 0) a = a.substring(0, colon);
        while (a.endsWith(".")) a = a.substring(0, a.length() - 1);
        return a;
    }

    /** At launch: the current list from SSC, which owners change in the staff panel. No token, nothing about the player. */
    public static void refresh() {
        Worker.run(() -> {
            Api.Reply r;
            try {
                r = Api.call("GET", "/servers", null, null, null);
            } catch (IOException e) {
                return; // keep the list from last time
            }
            if (!r.ok() || !r.body().has("hosts")) return;
            List<String> hosts = new ArrayList<>();
            for (JsonElement h : r.body().getAsJsonArray("hosts")) hosts.add(h.getAsString());
            if (hosts.isEmpty() || hosts.equals(Config.get().serverHosts)) return;
            Worker.toGame(() -> {
                Config c = Config.get();
                c.serverHosts = hosts;
                c.save();
            });
        });
    }
}
