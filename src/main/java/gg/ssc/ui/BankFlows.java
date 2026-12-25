package gg.ssc.ui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import gg.ssc.Config;
import gg.ssc.capture.BankRun;
import gg.ssc.capture.Proof;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The two banking flows that run commands in game (design doc, Banking in game),
 * for the in-game desktop's game bridge (ADR-0043): a deposit into the server's vault
 * with a screenshot for staff, and staff paying a player's withdrawal requests.
 */
public final class BankFlows {
    private BankFlows() {}

    /** How a flow ended: done (with what to tell the player, or null) or failed (with why). */
    public interface Done {
        void ok(String message);

        void fail(String message);
    }

    public static final Pattern AMOUNT = Pattern.compile("^\\d{1,13}(\\.\\d{1,2})?$");
    private static final Pattern ONLY = Pattern.compile("You only have \\$[\\d,]+\\.\\d\\d\\.");

    /** The bank board for the server the player is on, from SSC, on the I/O thread. Null when SSC can't be reached. */
    public static JsonObject board() {
        try {
            Api.Reply r = Api.call("GET", "/bank?host=" + URLEncoder.encode(host(), StandardCharsets.UTF_8), null, token(), null);
            return r.ok() ? r.body() : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** One server of a board, or null. */
    public static JsonObject server(JsonObject board, String orgId) {
        if (board == null || !board.has("servers")) return null;
        for (JsonElement e : board.getAsJsonArray("servers")) {
            JsonObject s = e.getAsJsonObject();
            if (s.get("id").getAsString().equals(orgId)) return s;
        }
        return null;
    }

    /** The server's vault, a claim or a player account, or null when it has none. */
    public static JsonObject vault(JsonObject server) {
        JsonElement v = server.get("vault");
        return v == null || v.isJsonNull() ? null : v.getAsJsonObject();
    }

    /** The server's vault claim, or null when the vault is a player account or not set. */
    public static String vaultClaim(JsonObject server) {
        JsonObject o = vault(server);
        return o != null && "claim".equals(o.get("kind").getAsString()) ? o.get("name").getAsString() : null;
    }

    /** The address the player joined, as typed, for SSC to tell which Discord server plays here. */
    private static String host() {
        ServerData s = Minecraft.getInstance().getCurrentServer();
        return s == null || s.ip == null ? "none" : s.ip;
    }

    private static String token() {
        return Config.get().token(Minecraft.getInstance().getUser().getProfileId());
    }

    /**
     * Deposits {@code amount} into an account: /la deposit into a claim vault, or /pay to a
     * player vault. When the money moves, {@code beforeProof} clears the screen so the
     * reply shows in chat, a screenshot goes to staff, and SSC records the deposit.
     * Returns false when another banking command is still running. Game thread.
     */
    public static boolean deposit(String orgId, String accountId, String accountName, boolean claim, String vault,
                                  String amount, Runnable beforeProof, Done done) {
        BiReply answered = (reply, line) -> {
            switch (reply) {
                case PUT, PAID -> {
                    // The reply stays in chat; clear the screen so the screenshot shows it.
                    Toasts.show("bank", Toasts.Kind.INFO, "Taking a screenshot for staff", "Wait a moment.");
                    beforeProof.run();
                    Worker.later(1_500, () -> Worker.toGame(() ->
                            Proof.take(image -> report(orgId, accountId, accountName, line, image, done))));
                }
                case ONLY_HAVE -> {
                    Matcher m = ONLY.matcher(line);
                    done.fail(m.find() ? m.group() : "You don't have that much.");
                }
                case PAY_LOW -> done.fail("You don't have that much.");
                case NOT_FOUND -> done.fail("The server doesn't know the player " + vault + ". Tell an admin to check the vault.");
                case NO_PERMISSION -> done.fail("The server refused the deposit.");
                default -> done.fail(claim
                        ? "No answer from the server. Check the claim with /la bank " + vault + " before you try again."
                        : "No answer from the server. Check your balance with /bal before you try again.");
            }
        };
        return claim
                ? BankRun.run("la deposit " + amount + " " + vault, BankRun.DEPOSIT, Set.of(BankRun.Reply.PUT), answered::on)
                : BankRun.run("pay " + vault + " " + amount, BankRun.PAY, Set.of(BankRun.Reply.PAID), answered::on);
    }

    /** The money moved in game; tell SSC, trying a few times, never running the command again. I/O thread. */
    private static void report(String orgId, String accountId, String accountName, String line, String image, Done done) {
        if (image == null) {
            gg.ssc.SscClient.LOG.warn("[SSC] deposit not recorded, no screenshot: {}", line);
            String why = "The money went to the vault, but the screenshot failed. Ask staff to add it.";
            Toasts.show("bank", Toasts.Kind.ERR, "Deposit not recorded", why);
            Worker.toGame(() -> done.fail(why));
            return;
        }
        JsonObject body = new JsonObject();
        body.addProperty("org", orgId);
        body.addProperty("account", accountId);
        body.addProperty("host", host());
        body.addProperty("line", line);
        body.addProperty("clientRef", java.util.UUID.randomUUID().toString());
        body.addProperty("image", image);
        String token = token();
        Api.Reply r = null;
        for (int i = 0; i < 3 && (r == null || r.status() >= 500); i++) {
            try {
                if (i > 0) Thread.sleep(2_000);
                r = Api.call("POST", "/bank/deposits", body, token, null);
            } catch (IOException ignored) {
                // Tried again.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (r != null && r.ok()) {
            Toasts.show("bank", Toasts.Kind.OK, "Deposit sent to staff", "You get a Discord DM once they approve it.");
            Worker.toGame(() -> done.ok("Deposit sent to staff. You get a Discord DM once they approve it."));
        } else {
            gg.ssc.SscClient.LOG.warn("[SSC] deposit not recorded: {}", line);
            String why = r == null ? "The money went to the vault, but SSC couldn't be reached. Ask staff to add it."
                    : r.reason("The money went to the vault, but SSC couldn't record it.") + " Ask staff to add it.";
            Toasts.show("bank", Toasts.Kind.ERR, "Deposit not recorded", why);
            Worker.toGame(() -> done.fail(why));
        }
    }

    /**
     * Staff pay one player's withdrawal requests: with a claim as the vault, /la withdraw
     * takes the total out first; if the claim refuses, /pay runs alone from the staff
     * member's own money (ADR-0022). Returns false when another banking command is
     * still running. Game thread.
     */
    public static boolean pay(String orgId, String ign, String name, String total, String claim, Done done) {
        String[] withdrawLine = {null};
        String[] skipped = {null};
        BiReply paid = (reply, line) -> {
            if (reply != BankRun.Reply.PAID) {
                String why = switch (reply) {
                    case PAY_LOW -> "You don't have enough money to pay this.";
                    case NOT_FOUND -> "The server can't find " + ign + ".";
                    case NO_PERMISSION -> "The server refused /pay.";
                    default -> "No answer to /pay. Check your wallet before you try again.";
                };
                done.fail((withdrawLine[0] != null ? "The money is in your wallet now. " : "") + why);
                return;
            }
            JsonObject body = new JsonObject();
            body.addProperty("ign", ign);
            body.addProperty("total", total);
            body.addProperty("payLine", line);
            if (withdrawLine[0] != null) body.addProperty("withdrawLine", withdrawLine[0]);
            String token = token();
            Worker.run(() -> {
                Api.Reply r = null;
                try {
                    r = Api.call("POST", "/bank/" + orgId + "/requests/paid", body, token, null);
                } catch (IOException ignored) {
                    // Shown below.
                }
                Api.Reply reply2 = r;
                Worker.toGame(() -> {
                    if (reply2 != null && reply2.ok()) {
                        Toasts.show("bank", Toasts.Kind.OK, "Paid " + name, skipped[0] == null ? null : "From your own money: " + skipped[0]);
                        done.ok(skipped[0] == null ? "Paid " + name + "." : "Paid " + name + " from your own money: " + skipped[0]);
                    } else {
                        done.fail((reply2 == null ? "Paid in game, but SSC couldn't be reached." : reply2.reason("Paid in game, but SSC couldn't mark it."))
                                + " Mark the requests paid on the website.");
                    }
                });
            });
        };
        Runnable payNow = () -> {
            if (!BankRun.run("pay " + ign + " " + total, BankRun.PAY, paid::on))
                done.fail((withdrawLine[0] != null ? "The money is in your wallet now. " : "") + "Pay " + ign + " by hand.");
        };
        if (claim == null) return BankRun.run("pay " + ign + " " + total, BankRun.PAY, paid::on);
        return BankRun.run("la withdraw " + total + " " + claim, BankRun.WITHDRAW, (reply, line) -> {
            switch (reply) {
                case TOOK -> withdrawLine[0] = line;
                case ROLE -> skipped[0] = "your role can't take money out of " + claim + ".";
                case OVER -> skipped[0] = claim + " doesn't hold that much.";
                case NO_PERMISSION -> skipped[0] = "you can't take money out of " + claim + ".";
                default -> {
                    done.fail("No answer to /la withdraw. Check your wallet before you try again.");
                    return;
                }
            }
            payNow.run();
        });
    }

    @FunctionalInterface
    private interface BiReply {
        void on(BankRun.Reply reply, String line);
    }

    /** Runs {@code then} with a fresh board on the game thread. */
    public static void withBoard(Consumer<JsonObject> then) {
        Worker.run(() -> {
            JsonObject b = board();
            Worker.toGame(() -> then.accept(b));
        });
    }
}
