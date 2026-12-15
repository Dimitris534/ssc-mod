package gg.ssc.dev;

import gg.ssc.ui.Screens;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.Screenshot;

import java.util.List;
import java.util.function.Supplier;

/**
 * Dev builds only, with SSC_PREVIEW set: opens each SSC screen over the title screen,
 * saves a screenshot of it to run/screenshots, then quits. A way to see the screens
 * without a server or a world. Players never reach this.
 */
public final class Preview {
    private Preview() {}

    private record Shot(String name, Supplier<Screen> screen) {}

    private static final List<Shot> SHOTS = List.of(
            new Shot("welcome", Screens.Welcome::new),
            new Shot("link", Screens.LinkAccount::new),
            new Shot("home", Screens.Home::new),
            new Shot("logistics", () -> Screens.logisticsFrom(new Screens.Home())),
            new Shot("picker", () -> Screens.pickerFrom(new Screens.Home())),
            new Shot("location", () -> Screens.locationFrom(new Screens.Home(), "l1", "Iron Farm Shop")),
            new Shot("market-high", () -> Screens.marketFrom(new Screens.Home(), "High demand", "Diamond")),
            new Shot("market-scan", () -> Screens.marketFrom(new Screens.Home(), "Scan", "Diamond Corner")),
            new Shot("banking", () -> Screens.bankingFrom(new Screens.Home())),
            new Shot("bank-server", () -> Screens.bankServerFrom(new Screens.Home(), "o1")),
            new Shot("withdraw", () -> Screens.withdrawFrom(new Screens.Home(), "o1", "a1", "Personal account")),
            new Shot("deposit", () -> Screens.depositFrom(new Screens.Home(), "o1", "a1", "Personal account", true, "Ardarris")),
            new Shot("bank-requests", () -> Screens.bankRequestsFrom(new Screens.Home(), "o1", "Stoneworks")),
            new Shot("pay", () -> Screens.payFrom(new Screens.Home(), "o1", "Steve", "1500.00", 2, "Ardarris")));

    // Sample answers, the preview's own data (mod/ui-preview/mod-screens.js).
    private static String request(String kind, String item, int amount, int dealAmount, String price, String loc, String spawn, String server, boolean here, int x) {
        return "{\"kind\":\"" + kind + "\",\"item\":\"" + item + "\",\"amount\":" + amount
                + ",\"deal\":{\"amount\":" + dealAmount + ",\"price\":\"" + price + "\"}"
                + ",\"chest\":{\"x\":" + x + ",\"y\":64,\"z\":-340,\"dim\":\"overworld\"}"
                + ",\"location\":{\"name\":\"" + loc + "\",\"spawn\":\"" + spawn + "\"},\"server\":\"" + server + "\",\"here\":" + here + "}";
    }

    private static void seed() {
        String days8 = java.time.Instant.now().minus(java.time.Duration.ofDays(8)).toString();
        String days9 = java.time.Instant.now().minus(java.time.Duration.ofDays(9)).toString();
        String days12 = java.time.Instant.now().minus(java.time.Duration.ofDays(12)).toString();
        String market = "{\"requests\":["
                + request("wanted", "Blue Wool", 512, 64, "30.00", "Wool and Dyes", "/la spawn wool", "Eastwatch", false, 1) + ","
                + request("wanted", "Diamond", 128, 64, "5800.00", "Diamond Corner", "/la spawn diamonds", "Stoneworks", true, 130) + ","
                + request("wanted", "Diamond", 64, 64, "5600.00", "Spawn Market", "/la spawn market", "Northgate", false, 2) + ","
                + request("wanted", "Iron Ingot", 1498, 64, "100.00", "Iron Farm Shop", "/la spawn ironfarm", "Stoneworks", true, 124) + ","
                + request("plenty", "Raw Iron", 1700, 64, "40.00", "Iron Farm Shop", "/la spawn ironfarm", "Stoneworks", true, 120)
                + "],\"scans\":["
                + "{\"location\":{\"name\":\"Diamond Corner\",\"spawn\":\"/la spawn diamonds\"},\"server\":\"Stoneworks\",\"here\":true,\"reward\":\"50.00\",\"chests\":["
                + "{\"item\":\"Diamond\",\"dim\":\"overworld\",\"x\":130,\"y\":70,\"z\":-210,\"lastScannedAt\":\"" + days8 + "\"},"
                + "{\"item\":\"Diamond Block\",\"dim\":\"overworld\",\"x\":134,\"y\":70,\"z\":-210,\"lastScannedAt\":\"" + days9 + "\"}]},"
                + "{\"location\":{\"name\":\"Wool and Dyes\",\"spawn\":\"/la spawn wool\"},\"server\":\"Eastwatch\",\"here\":false,\"reward\":\"20.00\",\"chests\":["
                + "{\"item\":\"Blue Wool\",\"dim\":\"overworld\",\"x\":-40,\"y\":68,\"z\":300,\"lastScannedAt\":\"" + days12 + "\"}]}]}";
        Screens.Remote.seed("/market?host=none", JsonParser.parseString(market).getAsJsonObject());
        Screens.Remote.seed("/locations?host=none", JsonParser.parseString("""
                {"locations":[
                 {"id":"l1","name":"Iron Farm Shop","server":"Stoneworks","spawn":"/la spawn ironfarm","yours":true,"here":true,"chests":4},
                 {"id":"l2","name":"Spawn Market","server":"Northgate","spawn":"/la spawn market","yours":true,"here":true,"chests":2},
                 {"id":"l3","name":"Diamond Corner","server":"Stoneworks","spawn":"/la spawn diamonds","yours":false,"here":true,"chests":4},
                 {"id":"l4","name":"Wool and Dyes","server":"Eastwatch","spawn":"/la spawn wool","yours":false,"here":false,"chests":3},
                 {"id":"l5","name":"Sand and Glass","server":"Stoneworks","spawn":"/la spawn sand","yours":false,"here":true,"chests":6},
                 {"id":"l6","name":"Nether Goods","server":"Northgate","spawn":"/la spawn nether","yours":false,"here":true,"chests":2},
                 {"id":"l7","name":"Redstone Lab","server":"Eastwatch","spawn":null,"yours":false,"here":false,"chests":0}]}""").getAsJsonObject());
        Screens.Remote.seed("/locations/l1/chests?host=none", JsonParser.parseString("""
                {"name":"Iron Farm Shop","server":"Stoneworks","here":true,"stock":true,"chests":[
                 {"item":"Iron Ingot","buy":{"amount":64,"cents":12000},"sell":{"amount":64,"cents":10000},"stock":224,"full":13,"dim":"overworld","x":124,"y":64,"z":-340},
                 {"item":"Raw Iron","buy":{"amount":64,"cents":4000},"sell":{"amount":64,"cents":3200},"stock":1700,"full":98,"dim":"overworld","x":120,"y":64,"z":-340},
                 {"item":"Gold Ingot","buy":null,"sell":{"amount":64,"cents":26000},"stock":0,"full":0,"dim":"overworld","x":116,"y":64,"z":-340},
                 {"item":"Iron Block","buy":{"amount":8,"cents":110000},"sell":{"amount":8,"cents":90000},"stock":96,"full":55,"dim":"overworld","x":112,"y":64,"z":-340},
                 {"item":"Anvil","buy":{"amount":1,"cents":240000},"sell":{"amount":1,"cents":200000},"stock":12,"full":44,"dim":"overworld","x":108,"y":64,"z":-340},
                 {"item":"Hopper","buy":{"amount":1,"cents":60000},"sell":null,"stock":40,"full":62,"dim":"overworld","x":104,"y":64,"z":-340}]}""").getAsJsonObject());
        Screens.Remote.seed("/bank?host=none", JsonParser.parseString("""
                {"total":"14820.50","servers":[
                 {"id":"o1","name":"Stoneworks","currency":"Stoneworks dollar","here":true,"balance":"12400.00","canApprove":true,"waiting":3,"vault":{"kind":"claim","name":"Ardarris"},"accounts":[
                  {"id":"a1","kind":"personal","name":"Personal account","balance":"12400.00","withdraw":true,"pending":"100.00"},
                  {"id":"a2","kind":"server","name":"Server fund","balance":"230500.00","withdraw":true},
                  {"id":"a3","kind":"fund","name":"Iron Farm","balance":"8120.75","withdraw":false}]},
                 {"id":"o2","name":"Northgate","currency":"Stoneworks dollar","here":false,"balance":"2420.50","canApprove":false,"waiting":0,"accounts":[]},
                 {"id":"o3","name":"Eastwatch","currency":"Stoneworks dollar","here":false,"balance":"0.00","canApprove":false,"waiting":0,"accounts":[]}]}""").getAsJsonObject());
        Screens.Remote.seed("/bank/o1/requests", JsonParser.parseString("""
                {"players":[
                 {"ign":"Steve","name":"Steve","requests":2,"total":"1500.00"},
                 {"ign":null,"name":"alex_m","requests":1,"total":"250.50"}]}""").getAsJsonObject());
    }

    private static int step = -1;
    private static int wait;

    public static void tick(Minecraft mc) {
        if (step == -1) {
            if (!(mc.gui.screen() instanceof TitleScreen)) return;
            step = 0;
            seed();
            // SSC_PREVIEW_LOOK=amber,forest shows the screens in that Personalization.
            String look = System.getenv("SSC_PREVIEW_LOOK");
            if (look != null && look.contains(",")) {
                String[] p = look.split(",", 2);
                gg.ssc.ui.Look.apply(p[0], p[1], null);
            }
            // Past the resource reload overlay.
            wait = 160;
        }
        if (wait-- > 0) return;
        int shot = step / 2;
        if (shot >= SHOTS.size()) {
            // Last, a deposit proof as the mod sends it, to check its colours and size.
            if (step == SHOTS.size() * 2) {
                step++;
                wait = 40;
                gg.ssc.capture.Proof.take(b64 -> {
                    try {
                        java.nio.file.Files.write(mc.gameDirectory.toPath().resolve("screenshots/ssc-proof.jpg"),
                                java.util.Base64.getDecoder().decode(b64));
                    } catch (Exception e) {
                        gg.ssc.SscClient.LOG.warn("[SSC] preview proof failed", e);
                    }
                });
                return;
            }
            mc.stop();
            return;
        }
        if (step % 2 == 0) mc.gui.setScreen(SHOTS.get(shot).screen().get());
        else Screenshot.grab(mc.gameDirectory, "ssc-" + SHOTS.get(shot).name() + ".png", mc.gameRenderer.mainRenderTarget(), 1, t -> {});
        step++;
        wait = 10;
    }
}
