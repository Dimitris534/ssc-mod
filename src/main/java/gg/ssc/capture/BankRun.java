package gg.ssc.capture;

import gg.ssc.io.Worker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

/**
 * Runs one banking command (/la deposit, /la withdraw, /la bank, /pay) and waits
 * for the server's answer, which stays out of chat (ADR-0026). One run at a time;
 * no answer in 10 s ends it as TIMEOUT. Replies as recorded in the design doc,
 * open question 6. Only the answer the run expects is read; other lines pass.
 */
public final class BankRun {
    private BankRun() {}

    public enum Reply { PUT, ONLY_HAVE, TOOK, ROLE, OVER, BANK, PAID, PAY_LOW, NOT_FOUND, NO_PERMISSION, TIMEOUT }

    private static final String MC = "^MapClaims » ";
    private static final String USD = "\\$[\\d,]+\\.\\d\\d";
    private static final Pattern PUT = Pattern.compile(MC + "You put " + USD + " into the bank of \\S+\\. It now holds " + USD + "\\.$");
    private static final Pattern ONLY_HAVE = Pattern.compile(MC + "You only have " + USD + "\\..*");
    private static final Pattern TOOK = Pattern.compile(MC + "You took " + USD + " from the bank of \\S+\\. It now holds " + USD + "\\.$");
    private static final Pattern ROLE = Pattern.compile(MC + "Your role in this land does not allow that \\(balance_withdraw\\)\\.$");
    private static final Pattern OVER = Pattern.compile(MC + "\\S+'s bank has " + USD + "; you asked for " + USD + "\\..*");
    private static final Pattern BANK = Pattern.compile(MC + "\\S+ bank " + USD + ".*");
    private static final Pattern PAID = Pattern.compile("^You paid \\S+ [\\d,]+(\\.\\d{1,2})? Coins?$");
    private static final long WAIT_MS = 10_000;

    public static final Set<Reply> DEPOSIT = EnumSet.of(Reply.PUT, Reply.ONLY_HAVE, Reply.NO_PERMISSION);
    public static final Set<Reply> WITHDRAW = EnumSet.of(Reply.TOOK, Reply.ROLE, Reply.OVER, Reply.NO_PERMISSION);
    public static final Set<Reply> PAY = EnumSet.of(Reply.PAID, Reply.PAY_LOW, Reply.NOT_FOUND, Reply.NO_PERMISSION);
    public static final Set<Reply> BALANCE = EnumSet.of(Reply.BANK, Reply.NO_PERMISSION);

    private static Set<Reply> expect;
    /** Answers that stay in chat, so a screenshot can show them. */
    private static Set<Reply> keep = Set.of();
    private static BiConsumer<Reply, String> done;
    private static ScheduledFuture<?> timer;
    private static int run;

    /** True while a run waits for its answer. */
    public static boolean listening() {
        return expect != null;
    }

    /** Sends the command (without its slash). False when another run is waiting or there is no server. */
    public static boolean run(String command, Set<Reply> replies, BiConsumer<Reply, String> then) {
        return run(command, replies, Set.of(), then);
    }

    /** As run, but the answers in shown stay in chat (a deposit's reply, for its screenshot). */
    public static boolean run(String command, Set<Reply> replies, Set<Reply> shown, BiConsumer<Reply, String> then) {
        ClientPacketListener h = Minecraft.getInstance().getConnection();
        if (expect != null || h == null) return false;
        expect = replies;
        keep = shown;
        done = then;
        int mine = ++run;
        timer = Worker.later(WAIT_MS, () -> Worker.toGame(() -> {
            if (run == mine && expect != null) finish(Reply.TIMEOUT, null);
        }));
        h.sendCommand(command);
        return true;
    }

    /** A chat line while listening; true when it is the answer and stays out of chat. */
    static boolean line(String raw) {
        Reply r = kind(raw);
        if (r == null || expect == null || !expect.contains(r)) return false;
        boolean hide = !keep.contains(r);
        finish(r, raw);
        return hide;
    }

    private static Reply kind(String raw) {
        if (PUT.matcher(raw).matches()) return Reply.PUT;
        if (ONLY_HAVE.matcher(raw).matches()) return Reply.ONLY_HAVE;
        if (TOOK.matcher(raw).matches()) return Reply.TOOK;
        if (ROLE.matcher(raw).matches()) return Reply.ROLE;
        if (OVER.matcher(raw).matches()) return Reply.OVER;
        if (BANK.matcher(raw).matches()) return Reply.BANK;
        if (PAID.matcher(raw).matches()) return Reply.PAID;
        if (raw.equals("You do not have enough money!")) return Reply.PAY_LOW;
        if (raw.equals("Player not found!")) return Reply.NOT_FOUND;
        if (raw.equals("You can't do that. Insufficent permissions.")) return Reply.NO_PERMISSION;
        return null;
    }

    private static void finish(Reply r, String line) {
        BiConsumer<Reply, String> then = done;
        stop();
        if (then != null) then.accept(r, line);
    }

    /** Leaving the server drops a waiting run without an answer. */
    public static void stop() {
        expect = null;
        keep = Set.of();
        done = null;
        if (timer != null) timer.cancel(false);
        timer = null;
    }
}
