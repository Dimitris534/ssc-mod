package gg.ssc.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import gg.ssc.Config;
import gg.ssc.io.Api;
import gg.ssc.io.Worker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Banking in game (design doc, Banking in game): your money on each server with a
 * Total row, a server's accounts, each account's Activity, Withdraw and Deposit, and for staff the
 * withdrawal requests waiting and Pay.
 */
final class Banking {
    private Banking() {}

    static String boardPath() { return "/bank?host=" + Screens.Remote.host(); }

    /** "120.50" from the API to cents. */
    static long cents(JsonElement amount) {
        return Math.round(Double.parseDouble(amount.getAsString()) * 100);
    }

    static Component money(long cents) {
        return Component.literal(Screens.coins(cents))
                .setStyle(Sk.BOLD.withColor(cents < 0 ? Sk.MONEY_LOSS : Sk.MONEY));
    }

    /** The server's vault, a claim or a player account, or null when it has none. */
    static JsonObject vault(JsonObject server) {
        JsonElement v = server.get("vault");
        return v == null || v.isJsonNull() ? null : v.getAsJsonObject();
    }

    /** The server's vault claim, or null when the vault is a player account or not set. */
    static String vaultClaim(JsonObject server) {
        JsonObject o = vault(server);
        return o != null && "claim".equals(o.get("kind").getAsString()) ? o.get("name").getAsString() : null;
    }

    /** The address the player joined, as typed, for SSC to tell which Discord server plays here. */
    static String rawHost() {
        net.minecraft.client.multiplayer.ServerData s = Minecraft.getInstance().getCurrentServer();
        return s == null || s.ip == null ? "none" : s.ip;
    }

    static String token() {
        return Config.get().token(Minecraft.getInstance().getUser().getProfileId());
    }

    static JsonObject server(String orgId) {
        JsonObject data = Screens.Remote.get(boardPath());
        if (data == null) return null;
        for (JsonElement e : data.getAsJsonArray("servers")) {
            JsonObject s = e.getAsJsonObject();
            if (s.get("id").getAsString().equals(orgId)) return s;
        }
        return null;
    }

    // ---------- Banking ----------

    /** Your money on every server, this Minecraft server's first, as the website's balance table. */
    static final class Board extends SscScreen {
        Board(Screen parent) { super("Banking", parent, true); }

        @Override
        protected void init() { Screens.Remote.load(boardPath()); }

        @Override
        protected void body(Ui ui) {
            ui.sub("Your money in every server");
            List<String> head = List.of("Server", "Balance");
            JsonObject data = Screens.Remote.get(boardPath());
            if (data == null) {
                if (Screens.Remote.failed(boardPath())) ui.empty("Can't reach SSC. Try again in a minute.");
                else ui.skeleton(head, 3);
                return;
            }
            JsonArray servers = data.getAsJsonArray("servers");
            if (servers.isEmpty()) {
                ui.empty("You aren't in a server with SSC yet.");
                return;
            }
            List<List<Ui.Cell>> rows = new ArrayList<>();
            List<Runnable> open = new ArrayList<>();
            for (JsonElement e : servers) {
                JsonObject s = e.getAsJsonObject();
                String id = s.get("id").getAsString();
                int waiting = s.get("waiting").getAsInt();
                rows.add(List.of(
                        Ui.Cell.chip(Sk.t(s.get("name").getAsString(), Sk.BOLD),
                                waiting > 0 ? Sk.t(waiting + " waiting", Sk.SMALL_BOLD) : null),
                        Ui.Cell.of(money(cents(s.get("balance"))))));
                open.add(() -> minecraft.gui.setScreen(new Server(this, id)));
            }
            rows.add(List.of(Ui.Cell.of(Sk.t("Total", Sk.BOLD)), Ui.Cell.of(money(cents(data.get("total"))))));
            open.add(null);
            maxScroll = ui.table(head, rows, open, 6, scroll);
        }
    }

    // ---------- A server ----------

    /** One server's accounts with their balances, Withdraw where you may, and the requests button for staff. */
    static final class Server extends SscScreen {
        private final String orgId;

        Server(Screen parent, String orgId) {
            super("Banking", parent, true);
            this.orgId = orgId;
        }

        @Override
        protected void init() { Screens.Remote.load(boardPath()); }

        @Override
        protected void body(Ui ui) {
            JsonObject s = server(orgId);
            if (s == null) {
                if (Screens.Remote.failed(boardPath())) ui.empty("Can't reach SSC. Try again in a minute.");
                else ui.skeleton(List.of("Account"), 3);
                return;
            }
            String name = s.get("name").getAsString();
            ui.title(name);
            JsonObject vault = vault(s);
            boolean toClaim = vault != null && "claim".equals(vault.get("kind").getAsString());
            String vaultName = vault == null ? null : vault.get("name").getAsString();
            boolean canDeposit = vault != null && s.get("here").getAsBoolean();
            String currency = s.get("currency").getAsString();
            if (canDeposit) ui.sub(currency + (toClaim ? ". Deposits go into the claim " : ". Deposits are paid to ")
                    + vaultName + ". Staff check each one before it counts.");
            else if (vault == null) ui.sub(currency + ". In-game deposits start once an admin sets the vault.");
            else ui.sub(currency + ". Deposit while you play on this server's Minecraft server.");
            int waiting = s.get("waiting").getAsInt();
            if (s.get("canApprove").getAsBoolean() && waiting > 0)
                ui.action(new Ui.Btn(waiting + (waiting == 1 ? " withdrawal request" : " withdrawal requests"),
                        () -> minecraft.gui.setScreen(new Requests(this, orgId, name))));
            List<List<Ui.Cell>> rows = new ArrayList<>();
            Ui.Cell none = Ui.Cell.of(Sk.t("", Sk.SMALL));
            for (JsonElement e : s.getAsJsonArray("accounts")) {
                JsonObject a = e.getAsJsonObject();
                String id = a.get("id").getAsString();
                String account = a.get("name").getAsString();
                JsonElement pending = a.get("pending");
                Component balance = money(cents(a.get("balance")));
                rows.add(List.of(
                        Ui.Cell.of(Sk.t(account, Sk.BOLD)),
                        pending == null || pending.isJsonNull()
                                ? Ui.Cell.of(balance)
                                : Ui.Cell.chip(balance, Sk.t(Screens.coins(cents(pending)) + " waiting", Sk.SMALL_BOLD)),
                        Ui.Cell.button("Activity", () -> minecraft.gui.setScreen(new Activity(this, orgId, id, name))),
                        canDeposit
                                ? Ui.Cell.button("Deposit", () -> minecraft.gui.setScreen(new Deposit(this, orgId, id, account, toClaim, vaultName)))
                                : none,
                        a.get("withdraw").getAsBoolean()
                                ? Ui.Cell.button("Withdraw", () -> minecraft.gui.setScreen(new Withdraw(this, orgId, id, account)))
                                : none));
            }
            maxScroll = ui.table(List.of("Account", "Balance", "", "", ""), rows, null, 6, scroll);
        }
    }

    // ---------- Activity ----------

    /** One account's latest payments in and out, newest first, as the website's Activity, with their total. */
    static final class Activity extends SscScreen {
        private final String path, serverName;

        Activity(Screen parent, String orgId, String accountId, String serverName) {
            super("Banking", parent, true);
            this.path = "/bank/" + orgId + "/accounts/" + accountId + "/ledger";
            this.serverName = serverName;
        }

        @Override
        protected void init() { Screens.Remote.load(path); }

        @Override
        protected void body(Ui ui) {
            ui.title("Activity");
            List<String> head = List.of("Date", "What", "Amount");
            JsonObject data = Screens.Remote.get(path);
            if (data == null) {
                ui.sub(serverName);
                if (Screens.Remote.failed(path)) ui.empty("Can't reach SSC. Try again in a minute.");
                else ui.skeleton(head, 3);
                return;
            }
            ui.sub(data.get("account").getAsString() + ", " + serverName);
            JsonArray lines = data.getAsJsonArray("lines");
            if (lines.isEmpty()) {
                ui.empty("No payments yet.");
                return;
            }
            List<List<Ui.Cell>> rows = new ArrayList<>();
            for (JsonElement e : lines) {
                JsonObject l = e.getAsJsonObject();
                JsonElement memo = l.get("memo");
                Component what = memo == null || memo.isJsonNull()
                        ? Sk.t(l.get("label").getAsString(), Sk.SMALL)
                        : Sk.t(l.get("label").getAsString(), Sk.SMALL).copy()
                                .append(Component.literal(", " + memo.getAsString()).setStyle(Sk.SMALL.withColor(Sk.MUTED)));
                rows.add(List.of(
                        Ui.Cell.of(Sk.t(l.get("at").getAsString().substring(0, 10), Sk.SMALL)),
                        Ui.Cell.of(what),
                        Ui.Cell.of(money(cents(l.get("amount"))))));
            }
            int n = lines.size();
            rows.add(List.of(
                    Ui.Cell.of(Sk.t("Total", Sk.BOLD)),
                    Ui.Cell.of(Component.literal(n == 1 ? "The line above" : "The " + n + " lines above")
                            .setStyle(Sk.SMALL.withColor(Sk.MUTED))),
                    Ui.Cell.of(money(cents(data.get("total"))))));
            maxScroll = ui.table(head, rows, null, 8, scroll);
        }
    }

    // ---------- Withdraw ----------

    /** How much to take out of one account; the money leaves at once and staff pay it in game. */
    static final class Withdraw extends SscScreen {
        private static final Pattern AMOUNT = Pattern.compile("^\\d{1,13}(\\.\\d{1,2})?$");
        private final String orgId, accountId, accountName;
        private final StringBuilder amount = new StringBuilder();
        private String error;
        private boolean sending;

        Withdraw(Screen parent, String orgId, String accountId, String accountName) {
            super("Banking", parent, true);
            this.orgId = orgId;
            this.accountId = accountId;
            this.accountName = accountName;
        }

        @Override
        protected void body(Ui ui) {
            ui.title("Withdraw");
            ui.sub("From " + accountName + ". You get paid in game once staff handle the request.");
            ui.field("Amount", amount.toString(), "0.00");
            if (error != null) ui.error(error);
            ui.footer(new Ui.Btn("Cancel", this::back).left(),
                    new Ui.Btn(sending ? "Sending" : "Withdraw", this::submit).confirm().disabled(sending || amount.isEmpty()));
        }

        @Override
        protected boolean takesText() { return true; }

        @Override
        protected boolean typed(int codepoint) {
            boolean digit = codepoint >= '0' && codepoint <= '9';
            if (!digit && codepoint != '.' && codepoint != ',') return false;
            if (amount.length() < 16) amount.append(codepoint == ',' ? '.' : (char) codepoint);
            error = null;
            return true;
        }

        @Override
        protected boolean edit(int key) {
            if (key == InputConstants.KEY_BACKSPACE) {
                if (!amount.isEmpty()) amount.setLength(amount.length() - 1);
                error = null;
                return true;
            }
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                submit();
                return true;
            }
            return false;
        }

        private void submit() {
            if (sending || amount.isEmpty()) return;
            String text = amount.toString();
            if (!AMOUNT.matcher(text).matches() || Double.parseDouble(text) <= 0) {
                error = "Amounts are numbers with up to two decimals, like 12.50.";
                return;
            }
            sending = true;
            JsonObject body = new JsonObject();
            body.addProperty("org", orgId);
            body.addProperty("account", accountId);
            body.addProperty("amount", text);
            String token = Config.get().token(Minecraft.getInstance().getUser().getProfileId());
            Worker.run(() -> {
                Api.Reply r = null;
                try {
                    r = Api.call("POST", "/bank/withdrawals", body, token, null);
                } catch (IOException ignored) {
                    // Shown as Can't reach SSC.
                }
                Api.Reply reply = r;
                Worker.toGame(() -> {
                    sending = false;
                    if (reply != null && reply.ok()) {
                        Toasts.show("bank", Toasts.Kind.OK, "Withdrawal requested", "Staff pay you in game.");
                        Screens.Remote.load(boardPath());
                        if (minecraft != null && minecraft.gui.screen() == this) back();
                    } else {
                        error = reply == null ? "Can't reach SSC. Try again in a minute." : reply.reason("Withdraw failed.");
                    }
                });
            });
        }
    }

    // ---------- Deposit ----------

    /**
     * How much to put into one account. The mod runs /la deposit into a claim vault
     * or /pay to a player vault, leaves the reply in chat, closes SSC and takes a
     * screenshot. The bot posts it to staff, who approve or decline it (ADR-0026).
     */
    static final class Deposit extends SscScreen {
        private static final Pattern AMOUNT = Pattern.compile("^\\d{1,13}(\\.\\d{1,2})?$");
        private static final Pattern ONLY = Pattern.compile("You only have \\$[\\d,]+\\.\\d\\d\\.");
        private final String orgId, accountId, accountName, vault;
        /** True for a claim vault (/la deposit), false for a player vault (/pay). */
        private final boolean claim;
        private final StringBuilder amount = new StringBuilder();
        private String error;
        private boolean sending;

        Deposit(Screen parent, String orgId, String accountId, String accountName, boolean claim, String vault) {
            super("Banking", parent, true);
            this.orgId = orgId;
            this.accountId = accountId;
            this.accountName = accountName;
            this.claim = claim;
            this.vault = vault;
        }

        @Override
        protected void body(Ui ui) {
            ui.title("Deposit");
            ui.sub("Into " + accountName + (claim ? ", through the claim " : ", paid to ") + vault + ".");
            ui.sub("Your mod runs " + (claim ? "/la deposit" : "/pay") + ", then sends staff a screenshot of the reply. The money shows in your account once staff approve it.");
            ui.field("Amount", amount.toString(), "0.00");
            if (error != null) ui.error(error);
            ui.footer(new Ui.Btn("Cancel", this::back).left(),
                    new Ui.Btn(sending ? "Depositing" : "Deposit", this::submit).confirm().disabled(sending || amount.isEmpty()));
        }

        @Override
        protected boolean takesText() { return true; }

        @Override
        protected boolean typed(int codepoint) {
            if (sending) return true;
            boolean digit = codepoint >= '0' && codepoint <= '9';
            if (!digit && codepoint != '.' && codepoint != ',') return false;
            if (amount.length() < 16) amount.append(codepoint == ',' ? '.' : (char) codepoint);
            error = null;
            return true;
        }

        @Override
        protected boolean edit(int key) {
            if (key == InputConstants.KEY_BACKSPACE) {
                if (!sending && !amount.isEmpty()) amount.setLength(amount.length() - 1);
                error = null;
                return true;
            }
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                submit();
                return true;
            }
            return false;
        }

        private void submit() {
            if (sending || amount.isEmpty()) return;
            String text = amount.toString();
            if (!AMOUNT.matcher(text).matches() || Double.parseDouble(text) <= 0) {
                error = "Amounts are numbers with up to two decimals, like 12.50.";
                return;
            }
            sending = true;
            boolean started = claim
                    ? gg.ssc.capture.BankRun.run("la deposit " + text + " " + vault, gg.ssc.capture.BankRun.DEPOSIT,
                            java.util.Set.of(gg.ssc.capture.BankRun.Reply.PUT), this::answered)
                    : gg.ssc.capture.BankRun.run("pay " + vault + " " + text, gg.ssc.capture.BankRun.PAY,
                            java.util.Set.of(gg.ssc.capture.BankRun.Reply.PAID), this::answered);
            if (!started) {
                sending = false;
                error = "Another banking command is still running. Try again in a moment.";
            }
        }

        private void answered(gg.ssc.capture.BankRun.Reply reply, String line) {
            switch (reply) {
                case PUT, PAID -> {
                    // The reply stays in chat; close SSC so the screenshot shows it.
                    Toasts.show("bank", Toasts.Kind.INFO, "Taking a screenshot for staff", "Wait a moment.");
                    onClose();
                    String org = orgId, account = accountId, name = accountName;
                    Worker.later(1_500, () -> Worker.toGame(() ->
                            gg.ssc.capture.Proof.take(image -> report(org, account, name, line, image))));
                }
                case ONLY_HAVE -> {
                    sending = false;
                    java.util.regex.Matcher m = ONLY.matcher(line);
                    error = m.find() ? m.group() : "You don't have that much.";
                }
                case PAY_LOW -> {
                    sending = false;
                    error = "You don't have that much.";
                }
                case NOT_FOUND -> {
                    sending = false;
                    error = "The server doesn't know the player " + vault + ". Tell an admin to check the vault.";
                }
                case NO_PERMISSION -> {
                    sending = false;
                    error = "The server refused the deposit.";
                }
                default -> {
                    sending = false;
                    error = claim
                            ? "No answer from the server. Check the claim with /la bank " + vault + " before you try again."
                            : "No answer from the server. Check your balance with /bal before you try again.";
                }
            }
        }

        /** The money moved in game; tell SSC, trying a few times, never running the command again. I/O thread. */
        private static void report(String orgId, String accountId, String accountName, String line, String image) {
            if (image == null) {
                gg.ssc.SscClient.LOG.warn("[SSC] deposit not recorded, no screenshot: {}", line);
                Toasts.show("bank", Toasts.Kind.ERR, "Deposit not recorded",
                        "The money went to the vault, but the screenshot failed. Ask staff to add it.");
                return;
            }
            JsonObject body = new JsonObject();
            body.addProperty("org", orgId);
            body.addProperty("account", accountId);
            body.addProperty("host", rawHost());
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
                Worker.toGame(() -> Screens.Remote.load(boardPath()));
            } else {
                gg.ssc.SscClient.LOG.warn("[SSC] deposit not recorded: {}", line);
                Toasts.show("bank", Toasts.Kind.ERR, "Deposit not recorded",
                        r == null ? "The money went to the vault, but SSC couldn't be reached. Ask staff to add it."
                                : r.reason("The money went to the vault, but SSC couldn't record it.") + " Ask staff to add it.");
            }
        }
    }

    // ---------- Pay ----------

    /**
     * For staff: pay one player's withdrawal requests in game. With a claim as the
     * vault, /la withdraw takes the total out first; if the claim refuses, /pay runs
     * alone from the staff member's own money (ADR-0022).
     */
    static final class Pay extends SscScreen {
        private final String orgId, ign, name, total, claim;
        private final int count;
        private String error, withdrawLine, skipped;
        private boolean sending;

        Pay(Screen parent, String orgId, String ign, String name, String total, int count, String claim) {
            super("Banking", parent, true);
            this.orgId = orgId;
            this.ign = ign;
            this.name = name;
            this.total = total;
            this.count = count;
            this.claim = claim;
        }

        @Override
        protected void body(Ui ui) {
            ui.title("Pay " + name);
            ui.sub(Screens.coins(cents(new com.google.gson.JsonPrimitive(total))) + " for "
                    + (count == 1 ? "1 withdrawal request." : count + " withdrawal requests."));
            ui.sub(claim != null
                    ? "Runs /la withdraw " + total + " " + claim + ", then /pay " + ign + " " + total + "."
                    : "Runs /pay " + ign + " " + total + ", from your own money.");
            if (error != null) ui.error(error);
            ui.footer(new Ui.Btn("Cancel", this::back).left(),
                    new Ui.Btn(sending ? "Paying" : "Pay", this::submit).confirm().disabled(sending));
        }

        private void submit() {
            if (sending) return;
            sending = true;
            error = null;
            withdrawLine = null;
            skipped = null;
            boolean started = claim != null
                    ? gg.ssc.capture.BankRun.run("la withdraw " + total + " " + claim, gg.ssc.capture.BankRun.WITHDRAW, this::withdrawn)
                    : pay();
            if (!started) {
                sending = false;
                error = "Another banking command is still running. Try again in a moment.";
            }
        }

        private void withdrawn(gg.ssc.capture.BankRun.Reply reply, String line) {
            switch (reply) {
                case TOOK -> withdrawLine = line;
                case ROLE -> skipped = "your role can't take money out of " + claim + ".";
                case OVER -> skipped = claim + " doesn't hold that much.";
                case NO_PERMISSION -> skipped = "you can't take money out of " + claim + ".";
                default -> {
                    sending = false;
                    error = "No answer to /la withdraw. Check your wallet before you try again.";
                    return;
                }
            }
            if (!pay()) {
                sending = false;
                error = (withdrawLine != null ? "The money is in your wallet now. " : "") + "Pay " + ign + " by hand.";
            }
        }

        private boolean pay() {
            return gg.ssc.capture.BankRun.run("pay " + ign + " " + total, gg.ssc.capture.BankRun.PAY, this::paid);
        }

        private void paid(gg.ssc.capture.BankRun.Reply reply, String line) {
            if (reply != gg.ssc.capture.BankRun.Reply.PAID) {
                sending = false;
                String why = switch (reply) {
                    case PAY_LOW -> "You don't have enough money to pay this.";
                    case NOT_FOUND -> "The server can't find " + ign + ".";
                    case NO_PERMISSION -> "The server refused /pay.";
                    default -> "No answer to /pay. Check your wallet before you try again.";
                };
                error = (withdrawLine != null ? "The money is in your wallet now. " : "") + why;
                return;
            }
            JsonObject body = new JsonObject();
            body.addProperty("ign", ign);
            body.addProperty("total", total);
            body.addProperty("payLine", line);
            if (withdrawLine != null) body.addProperty("withdrawLine", withdrawLine);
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
                    sending = false;
                    if (reply2 != null && reply2.ok()) {
                        Toasts.show("bank", Toasts.Kind.OK, "Paid " + name, skipped == null ? null : "From your own money: " + skipped);
                        Screens.Remote.load("/bank/" + orgId + "/requests");
                        Screens.Remote.load(boardPath());
                        if (minecraft != null && minecraft.gui.screen() == this) back();
                    } else {
                        error = (reply2 == null ? "Paid in game, but SSC couldn't be reached." : reply2.reason("Paid in game, but SSC couldn't mark it."))
                                + " Mark the requests paid on the website.";
                    }
                });
            });
        }
    }

    // ---------- Withdrawal requests ----------

    /** For staff: a server's waiting withdrawals, one row per player with how many and the total. */
    static final class Requests extends SscScreen {
        private final String orgId, path, serverName;

        Requests(Screen parent, String orgId, String serverName) {
            super("Banking", parent, true);
            this.orgId = orgId;
            this.path = "/bank/" + orgId + "/requests";
            this.serverName = serverName;
        }

        @Override
        protected void init() { Screens.Remote.load(path); }

        @Override
        protected void body(Ui ui) {
            ui.title("Withdrawal requests");
            ui.sub(serverName + ". Pay marks a player's requests paid and tells them on Discord.");
            List<String> head = List.of("Player", "Requests", "Total", "");
            JsonObject s = server(orgId);
            String claim = s == null ? null : vaultClaim(s);
            JsonObject data = Screens.Remote.get(path);
            if (data == null) {
                if (Screens.Remote.failed(path)) ui.empty("Can't reach SSC. Try again in a minute.");
                else ui.skeleton(head, 3);
                return;
            }
            JsonArray players = data.getAsJsonArray("players");
            if (players.isEmpty()) {
                ui.empty("No withdrawal requests waiting.");
                return;
            }
            List<List<Ui.Cell>> rows = new ArrayList<>();
            for (JsonElement e : players) {
                JsonObject p = e.getAsJsonObject();
                JsonElement ign = p.get("ign");
                String name = p.get("name").getAsString();
                boolean named = ign != null && !ign.isJsonNull();
                int count = p.get("requests").getAsInt();
                String total = p.get("total").getAsString();
                rows.add(List.of(
                        named
                                ? Ui.Cell.copy(Sk.t(name, Sk.BOLD), () -> Screens.copy(ign.getAsString()))
                                : Ui.Cell.of(Sk.t(name, Sk.BOLD)),
                        Ui.Cell.of(Sk.t(String.valueOf(count), Sk.SMALL)),
                        Ui.Cell.of(money(cents(p.get("total")))),
                        // No Minecraft name, no /pay: those stay on the website.
                        named
                                ? Ui.Cell.button("Pay", () -> minecraft.gui.setScreen(new Pay(this, orgId, ign.getAsString(), name, total, count, claim)))
                                : Ui.Cell.of(Sk.t("", Sk.SMALL))));
            }
            maxScroll = ui.table(head, rows, null, 6, scroll);
        }
    }
}
