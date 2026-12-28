package gg.ssc.io;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.ssc.Config;
import gg.ssc.SscClient;
import gg.ssc.capture.HistoryWalk;
import gg.ssc.ui.Toasts;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;

/**
 * Sends spooled events to POST /mod/events. Nothing runs while the spool is empty:
 * an event schedules one upload 10 s later, so a burst of events goes up as one
 * call. A scan session holds uploads until it ends, so a whole run of scans or
 * registrations goes up in one call at the end. When SSC can't be reached the wait
 * doubles up to 5 minutes, with one toast (docs/design/ingame-connection.md).
 */
public final class Uploads {
    private Uploads() {}

    private static final int BATCH = 500;
    private static final long WAIT_MS = 10_000;
    private static final long MAX_WAIT_MS = 5 * 60_000;

    // Read and written only on ssc-io.
    private static ScheduledFuture<?> pending;
    private static long waitMs = WAIT_MS;
    private static boolean offline;
    private static boolean held;

    /** A scan session started: keep its events on disk until release(). Safe from any thread. */
    public static void hold() {
        Worker.run(() -> {
            held = true;
            if (pending != null) pending.cancel(false);
            pending = null;
        });
    }

    /** The scan session ended: upload everything it spooled, now. Safe from any thread. */
    public static void release() {
        Worker.run(() -> {
            held = false;
            if (pending != null && !pending.isDone()) return;
            if (Spool.size() == 0 || token() == null) return;
            pending = Worker.later(offline ? waitMs : 1_000, Uploads::flush);
        });
    }

    /**
     * ssc-io only: uploads the spool now, even mid-session, so a call that needs SSC to
     * know this session's chests (a removal) finds them. True when the spool is empty after.
     */
    public static boolean flushNow() throws IOException {
        boolean was = held;
        held = false;
        try {
            flush();
        } finally {
            held = was;
        }
        return Spool.size() == 0;
    }

    /** Spools one event and schedules an upload. Safe from any thread. */
    public static void send(String kind, String raw, JsonObject extra) {
        JsonObject e = extra == null ? new JsonObject() : extra;
        e.addProperty("id", UUID.randomUUID().toString());
        e.addProperty("kind", kind);
        e.addProperty("raw", raw);
        e.addProperty("clientTs", Instant.now().toString());
        String line = e.toString();
        Worker.run(() -> {
            Spool.append(line);
            schedule();
        });
    }

    /** Uploads anything left from an earlier session, e.g. after joining or linking. */
    public static void kick() {
        Worker.run(Uploads::schedule);
    }

    private static void schedule() throws IOException {
        if (held) return;
        if (pending != null && !pending.isDone()) return;
        if (Spool.size() == 0 || token() == null) return;
        pending = Worker.later(waitMs, Uploads::flush);
    }

    private static void flush() throws IOException {
        String token = token();
        if (token == null || held) return;
        List<String> batch;
        while (!(batch = Spool.head(BATCH)).isEmpty()) {
            JsonArray events = new JsonArray(batch.size());
            for (String line : batch) events.add(JsonParser.parseString(line));
            JsonObject body = new JsonObject();
            body.add("events", events);

            Api.Reply reply;
            try {
                reply = Api.call("POST", "/events", body, token, null);
            } catch (IOException e) {
                failed();
                return;
            }
            if (reply.status() == 401) {
                // The link was removed on the website: stop until they link again.
                if (!Config.get().dropToken(uuid(), token)) {
                    // A newer token took its place: try again with that one.
                    pending = Worker.later(waitMs, Uploads::flush);
                    return;
                }
                Toasts.show("link", Toasts.Kind.WARN, "Link removed", "Press " + gg.ssc.SscClient.keyName() + " to link again");
                return;
            }
            if (reply.status() == 400) {
                // SSC refuses these the same way every time; keeping them would block the rest.
                SscClient.LOG.warn("[SSC] SSC refused {} events: {}", batch.size(), reply.reason("bad request"));
                Spool.dropHead(batch.size());
                continue;
            }
            if (!reply.ok()) {
                failed();
                return;
            }
            Spool.dropHead(batch.size());
            // A booked walk may now be cleared in game.
            if (reply.body().has("runs")) {
                for (JsonElement run : reply.body().getAsJsonArray("runs")) {
                    JsonObject r = run.getAsJsonObject();
                    Worker.toGame(() -> HistoryWalk.booked(r));
                }
            }
            if (offline) {
                offline = false;
                Toasts.show("uploads", Toasts.Kind.OK, "Back online", null);
            }
            waitMs = WAIT_MS;
            // Scans reach SSC when their session ends: show them in an open desktop now.
            Worker.toGame(gg.ssc.desktop.Desktop::refreshPage);
        }
    }

    private static void failed() throws IOException {
        if (!offline) {
            offline = true;
            Toasts.show("uploads", Toasts.Kind.WARN, "Can't reach SSC", Spool.size() + " events saved");
        }
        waitMs = Math.min(waitMs * 2, MAX_WAIT_MS);
        pending = Worker.later(waitMs, Uploads::flush);
    }

    private static UUID uuid() {
        return Minecraft.getInstance().getUser().getProfileId();
    }

    private static String token() {
        return Config.get().token(uuid());
    }
}
