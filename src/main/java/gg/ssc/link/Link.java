package gg.ssc.link;

import com.google.gson.JsonObject;
import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Uploads;
import gg.ssc.io.Worker;
import gg.ssc.ui.Toasts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;

/**
 * Links this Minecraft account to SSC with the device code flow in the design doc's
 * Protocol section. It polls only while a link is in progress, and stops when the
 * code is entered, expires or the player cancels.
 */
public final class Link {
    private Link() {}

    public enum State { IDLE, WAITING, LINKED, FAILED }

    // Written on ssc-io; the link screen reads them.
    private static volatile State state = State.IDLE;
    private static volatile String userCode;
    private static volatile String problem;
    private static volatile long expiresAtMs;
    private static ScheduledFuture<?> polling;

    public static State state() { return state; }
    public static String userCode() { return userCode; }
    public static String problem() { return problem; }
    /** When the shown code expires, for the link screen's countdown. */
    public static long expiresAt() { return expiresAtMs; }

    public static boolean linked() {
        return Config.get().token(session().getProfileId()) != null;
    }

    /** Asks SSC for a code and waits for it to be entered on the website. */
    public static void start() {
        User s = session();
        UUID uuid = s.getProfileId();
        String name = s.getName();
        String accessToken = s.getAccessToken();
        Worker.run(() -> {
            cancelPolling();
            JsonObject body = new JsonObject();
            body.addProperty("mcName", name);
            body.addProperty("mcUuid", uuid.toString());
            Api.Reply r;
            try {
                r = Api.call("POST", "/link/start", body, null, null);
            } catch (IOException e) {
                fail("Can't reach SSC. Try again in a minute.");
                return;
            }
            if (!r.ok()) {
                fail(r.reason("SSC could not start linking."));
                return;
            }
            if (!r.body().has("deviceCode") || !r.body().has("userCode")) {
                fail("SSC could not start linking.");
                return;
            }
            String deviceCode = r.body().get("deviceCode").getAsString();
            String serverId = r.body().get("serverId").getAsString();
            long intervalMs = r.body().get("interval").getAsLong() * 1000;
            long expiresAt = System.currentTimeMillis() + r.body().get("expiresIn").getAsLong() * 1000;
            // Proves to Mojang that this client plays the account, as a server login would.
            try {
                Minecraft.getInstance().services().sessionService().joinServer(uuid, accessToken, serverId);
            } catch (Exception e) {
                fail("Minecraft could not confirm this account. Restart the game and try again.");
                return;
            }
            userCode = r.body().get("userCode").getAsString();
            expiresAtMs = expiresAt;
            problem = null;
            state = State.WAITING;
            Toasts.show("link", "Link code " + userCode, "Enter it on the SSC website, Account page");
            polling = Worker.later(intervalMs, () -> poll(uuid, deviceCode, intervalMs, expiresAt));
        });
    }

    /**
     * Mods up to 0.3.9 kept the token in the game folder, where a shared config or backup
     * may still hold a copy: SSC swaps it for a new one, and the copy stops working.
     * An SSC that can't yet, or can't be reached, is asked again on the next join.
     */
    public static void replaceToken() {
        UUID uuid = session().getProfileId();
        if (!Config.get().replaceDue(uuid)) return;
        Worker.run(() -> {
            String old = Config.get().token(uuid);
            if (old == null) return;
            Api.Reply r = Api.call("POST", "/link/replace", null, old, null);
            if (r.ok() && r.body().has("token")) Config.get().setToken(uuid, r.body().get("token").getAsString());
        });
    }

    /** The link screen closed: stop asking. */
    public static void cancel() {
        Worker.run(() -> {
            cancelPolling();
            if (state == State.WAITING) state = State.IDLE;
        });
    }

    private static void poll(UUID uuid, String deviceCode, long intervalMs, long expiresAt) {
        if (state != State.WAITING) return;
        if (System.currentTimeMillis() > expiresAt) {
            fail("This code expired. Press " + gg.ssc.SscClient.keyName() + " to get a new one.");
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("deviceCode", deviceCode);
        Api.Reply r;
        try {
            r = Api.call("POST", "/link/poll", body, null, null);
        } catch (IOException e) {
            // A blip: keep waiting until the code expires.
            polling = Worker.later(intervalMs, () -> poll(uuid, deviceCode, intervalMs, expiresAt));
            return;
        }
        if (r.status() == 202) {
            polling = Worker.later(intervalMs, () -> poll(uuid, deviceCode, intervalMs, expiresAt));
            return;
        }
        if (r.status() != 200) {
            fail(r.reason("Linking failed. Press " + gg.ssc.SscClient.keyName() + " to try again."));
            return;
        }
        Config.get().setToken(uuid, r.body().get("token").getAsString());
        state = State.LINKED;
        userCode = null;
        Toasts.show("link", Toasts.Kind.OK, "Linked as " + r.body().get("mcName").getAsString(), null);
        Uploads.kick();
    }

    private static void fail(String reason) {
        cancelPolling();
        problem = reason;
        state = State.FAILED;
        Toasts.show("link", Toasts.Kind.ERR, "Not linked", reason);
    }

    private static void cancelPolling() {
        if (polling != null) polling.cancel(false);
        polling = null;
    }

    private static User session() {
        return Minecraft.getInstance().getUser();
    }
}
