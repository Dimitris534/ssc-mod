package gg.ssc.capture;

import com.google.gson.JsonObject;
import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Uploads;
import gg.ssc.io.Worker;
import gg.ssc.link.Link;
import gg.ssc.ui.Toasts;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Walks /csn history after joining, one page a second, and sends every whitelisted
 * line. Then it sends csn_done and runs /csn clear only once SSC has answered for
 * that walk (docs/design/ingame-connection.md, Protocol). Game thread only; timers
 * run on ssc-io and hop back.
 *
 * The patterns are CorpNode's, which match this server's ChestShop Notifier.
 */
public final class HistoryWalk {
    private HistoryWalk() {}

    private static final long START_AFTER_MS = 30_000;
    private static final long PAGE_EVERY_MS = 1_000;
    // A page command can get eaten on a busy server: ask again, a few times (AbexTech audit #15).
    private static final long RETRY_AFTER_MS = 12_000;
    private static final int RETRIES = 3;
    private static final long HIDE_AFTER_CLEAR_MS = 5_000;
    private static final int MAX_PAGES = 500;

    // Loose in the middle on purpose: a stricter match drops trades without a trace.
    private static final Pattern ENTRY = Pattern.compile("^[+-] \\S+ (?:bought|sold you) .+ \\([+-][\\d,.]+ Coins\\)$");
    // As CSN's own jar reads it: spaces around the slash, and "?" when the total is unknown.
    // Anchored at the start, so another plugin's "Page 1 / 3" mid-line can't end a walk.
    private static final Pattern PAGE = Pattern.compile("^-?\\s*Page\\s+(\\d+)\\s*/\\s*(\\d+|\\?).*$");
    private static final String[] META = {
        "ChestShop Notifier", "Unread entries marked read!", "** You made", "** To see them", "- To remove all old entries",
        "History cleared!",
    };
    /** Closes page 1. With no Page footer before it, page 1 is the whole history. */
    private static final String CLEAR_HINT = "- To remove all old entries";
    /** CSN's whole reply on an account with no trades, under its header line. */
    private static final String EMPTY = "Nothing to show.";

    private static boolean walking;
    private static long hideUntil;
    private static String runId;
    private static int page;
    private static int tries;
    private static int entriesOnPage;
    /** This page's answer started, so asking again would only repeat it. */
    private static boolean answered;
    /** This page's Page footer came. */
    private static boolean footer;
    private static String awaiting;
    private static ScheduledFuture<?> timer;

    /** True while the chat gate should look at lines at all. */
    public static boolean listening() {
        return walking || System.currentTimeMillis() < hideUntil;
    }

    public static void joined() {
        stop();
        if (!Link.linked()) return;
        timer = Worker.later(START_AFTER_MS, () -> Worker.toGame(HistoryWalk::start));
    }

    public static void left() {
        stop();
    }

    private static void start() {
        if (walking || !Link.linked() || handler() == null) return;
        walking = true;
        runId = UUID.randomUUID().toString();
        page = 0;
        request(1);
    }

    private static void request(int p) {
        ClientPacketListener h = handler();
        if (h == null) {
            stop();
            return;
        }
        tries = page == p ? tries + 1 : 1;
        page = p;
        entriesOnPage = 0;
        answered = false;
        footer = false;
        h.sendCommand("csn history " + p);
        if (timer != null) timer.cancel(false);
        // No answer: ask again, then give up quietly and clear nothing (an account with no history ends here).
        timer = Worker.later(RETRY_AFTER_MS, () -> Worker.toGame(() -> {
            if (!walking || page != p) return;
            if (!answered && tries <= RETRIES) request(p);
            else stop();
        }));
    }

    /** A chat line while listening. Returns true when it is ours, so it stays out of chat. */
    static boolean line(String raw) {
        boolean meta = isMeta(raw);
        // Just after /csn clear: hide its reply, send nothing.
        if (!walking) return meta || PAGE.matcher(raw).matches();
        // No trades: nothing to send or clear, and no retries.
        if (raw.trim().equals(EMPTY)) {
            stop();
            return true;
        }
        Matcher pm = PAGE.matcher(raw);
        if (pm.matches()) {
            answered = true;
            footer = true;
            send(raw);
            int n = Integer.parseInt(pm.group(1));
            boolean known = !"?".equals(pm.group(2));
            int of = known ? Integer.parseInt(pm.group(2)) : 0;
            if (known) Toasts.progress("walk", "Reading trade history", "Page " + n + " of " + of, n / (float) of);
            else Toasts.show("walk", "Reading trade history", "Page " + n);
            // With the total unknown, a page with no trades is the end.
            boolean last = known ? n >= of : entriesOnPage == 0;
            if (timer != null) timer.cancel(false);
            if (last || n >= MAX_PAGES) finish();
            else timer = Worker.later(PAGE_EVERY_MS, () -> Worker.toGame(() -> {
                if (walking) request(n + 1);
            }));
            return true;
        }
        if (meta || ENTRY.matcher(raw).matches()) {
            answered = true;
            send(raw);
            if (!meta) entriesOnPage++;
            if (onlyPage(raw, page, footer)) finish();
            return true;
        }
        return false;
    }

    /** CSN prints no Page footer when the history fits on one page; its clear hint is the last line then. */
    static boolean onlyPage(String raw, int page, boolean footer) {
        return page == 1 && !footer && raw.startsWith(CLEAR_HINT);
    }

    private static void send(String raw) {
        JsonObject e = new JsonObject();
        e.addProperty("runId", runId);
        e.addProperty("page", page);
        Uploads.send("csn_history", raw, e);
    }

    private static void finish() {
        stop();
        awaiting = runId;
        JsonObject e = new JsonObject();
        e.addProperty("runId", runId);
        Uploads.send("csn_done", "", e);
    }

    /** SSC answered for a walk (game thread): only now may its history be cleared. */
    public static void booked(JsonObject run) {
        String id = run.get("runId").getAsString();
        if (!id.equals(awaiting)) return;
        awaiting = null;
        int booked = run.get("booked").getAsInt();
        Toasts.show("walk", Toasts.Kind.OK, booked + (booked == 1 ? " trade recorded" : " trades recorded"), null);
        ClientPacketListener h = handler();
        if (h == null) return;
        h.sendCommand("csn clear");
        hideUntil = System.currentTimeMillis() + HIDE_AFTER_CLEAR_MS;
        String token = Config.get().token(Minecraft.getInstance().getUser().getProfileId());
        Worker.run(() -> {
            JsonObject body = new JsonObject();
            body.addProperty("runId", id);
            if (Api.call("POST", "/csn/cleared", body, token, null).ok())
                Toasts.show("walk", Toasts.Kind.OK, "Trade history cleared", null);
        });
    }

    private static boolean isMeta(String raw) {
        for (String p : META) if (raw.startsWith(p)) return true;
        return false;
    }

    private static void stop() {
        walking = false;
        if (timer != null) timer.cancel(false);
        timer = null;
    }

    private static ClientPacketListener handler() {
        return Minecraft.getInstance().getConnection();
    }
}
