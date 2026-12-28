package gg.ssc.desktop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The bridge trusts a caller by its origin, so the origin must be read exactly. */
class BridgeTest {
    @Test
    void readsTheOriginChromiumReports() {
        assertEquals("https://ssc.example", Bridge.originOf("https://ssc.example/api/desktop/enter?code=x"));
        assertEquals("https://ssc.example", Bridge.originOf("HTTPS://SSC.Example/"));
        assertEquals("http://localhost:5173", Bridge.originOf("http://localhost:5173/apps"));
    }

    @Test
    void lookalikesAreOtherOrigins() {
        assertEquals("https://ssc.example.evil.test", Bridge.originOf("https://ssc.example.evil.test/"));
        assertEquals("https://evil.test", Bridge.originOf("https://ssc.example@evil.test/"));
        assertEquals("https://ssc.example:8443", Bridge.originOf("https://ssc.example:8443/"));
    }

    @Test
    void onlyWebPagesHaveAnOrigin() {
        assertNull(Bridge.originOf("file:///C:/x.html"));
        assertNull(Bridge.originOf("data:text/html,hi"));
        assertNull(Bridge.originOf("about:blank"));
        assertNull(Bridge.originOf("not a url"));
    }

    @Test
    void everyActionNeedsItsPermission() {
        assertEquals("you.read", Bridge.permissionOf("player.get"));
        assertEquals("you.read", Bridge.permissionOf("sign.get"));
        assertEquals("world.show", Bridge.permissionOf("waypoint.set"));
        assertEquals("menus.act", Bridge.permissionOf("menu.click"));
        assertEquals("world.act", Bridge.permissionOf("block.use"));
        assertEquals("commands.run", Bridge.permissionOf("command.run"));
        assertEquals(Bridge.SSC_ONLY, Bridge.permissionOf("bank.deposit"), "money is never for other sites");
        assertEquals(Bridge.SSC_ONLY, Bridge.permissionOf("bank.pay"));
        assertEquals(Bridge.SSC_ONLY, Bridge.permissionOf("register.start"), "register mode is SSC's alone");
        assertEquals(Bridge.SSC_ONLY, Bridge.permissionOf("settings.set"), "game settings are SSC's alone");
        assertEquals(Bridge.SSC_ONLY, Bridge.permissionOf("grants.refresh"));
        assertNull(Bridge.permissionOf("anything.else"));
    }

    @Test
    void sitesThatAreNotAppsKeepOnlyTheOldActions() {
        assertEquals(Bridge.Level.READ, Bridge.levelOf("player.get"));
        assertEquals(Bridge.Level.WORLD, Bridge.levelOf("waypoint.set"));
        assertNull(Bridge.levelOf("command.run"));
        assertNull(Bridge.levelOf("menu.click"));
    }

    @Test
    void eventsNeedTheSamePermissions() {
        assertEquals("menus.act", AppEvents.permissionOf("menu.opened"));
        assertEquals("you.read", AppEvents.permissionOf("position"));
        assertNull(AppEvents.permissionOf("everything"));
    }

    @Test
    void noPageReadsOrSendsChat() {
        assertNull(Bridge.permissionOf("chat.send"));
        assertNull(AppEvents.permissionOf("chat.line"));
        assertNull(AppEvents.permissionOf("actionbar"));
        // An SSC that still sends the old permissions gives an app nothing.
        var app = Grants.parse(com.google.gson.JsonParser.parseString("""
                {"apps": [{"id": "a", "origin": "https://a.example", "name": "A", "setup": true,
                  "permissions": ["chat.read", "chat.send", "you.read"], "commands": []}]}""").getAsJsonObject()).get("https://a.example");
        assertEquals(java.util.Set.of("you.read"), app.permissions());
    }

    /** docs/access-list.md tells players what a page can ask for: it has to be the whole truth. */
    @Test
    void everyActionAndEventIsInTheAccessList() throws java.io.IOException {
        compare("What a web page can ask the mod for", Bridge.ACTIONS, Bridge.SSC_PAGE);
        compare("What a web page can listen for", AppEvents.EVENTS, AppEvents.SSC_PAGE);
    }

    private static void compare(String heading, java.util.Map<String, String> code, java.util.Set<String> ssc) throws java.io.IOException {
        var page = gg.ssc.AccessListTest.rows(heading);
        assertEquals(new java.util.TreeSet<>(code.keySet()), new java.util.TreeSet<>(page.keySet()), heading);
        assertTrue(code.keySet().containsAll(ssc), "SSC's page only gets things that exist");
        page.forEach((name, cells) -> {
            assertEquals(ssc.contains(name), cells.get(0).startsWith("yes"), name + " for SSC's own page");
            String permission = code.get(name).equals(Bridge.SSC_ONLY) ? "never" : code.get(name);
            assertEquals(permission, cells.get(1), name + " for third-party apps");
        });
    }

    @Test
    void sscsOwnPageCannotPlayForYou() {
        for (String action : java.util.List.of("command.run", "commands.plan", "player.get", "inventory.get", "inventory.move",
                "menu.click", "block.use", "entity.use", "desktop.stepAside"))
            assertFalse(Bridge.SSC_PAGE.contains(action), action);
        assertEquals(java.util.Set.of("app.setup"), AppEvents.SSC_PAGE);
    }

    private static Grants.App app(java.util.Set<String> permissions, java.util.List<String> commands, String mode, long perCall, long perDay) {
        return new Grants.App("id", "Shop", true, permissions, commands, mode, perCall, perDay, true);
    }

    @Test
    void sscCannotGiveAnAppMoreThanThePlayerAgreedTo() {
        var both = java.util.Set.of("you.read", "commands.run");
        var pay = java.util.List.of("pay <to:player> <amount:money>");
        var asked = app(both, pay, "ask", 100, 300);
        assertFalse(Consent.covers((gg.ssc.Config.AppConsent) null, asked), "nothing before the player's yes");
        var agreed = Consent.of(asked);
        assertTrue(Consent.covers(agreed, asked));
        assertTrue(Consent.covers(agreed, app(java.util.Set.of("you.read"), java.util.List.of(), "ask", 0, 0)), "less needs no question");
        assertFalse(Consent.covers(agreed, app(java.util.Set.of("you.read", "commands.run", "menus.act"), pay, "ask", 100, 300)), "a new permission");
        assertFalse(Consent.covers(agreed, app(both, java.util.List.of("pay <to:player> <amount:money>", "spawn"), "ask", 100, 300)), "a new command");
        assertFalse(Consent.covers(agreed, app(both, pay, "auto", 100, 300)), "Auto switched on by SSC alone");

        var auto = Consent.of(app(both, pay, "auto", 100, 300));
        assertTrue(Consent.covers(auto, app(both, pay, "auto", 50, 300)));
        assertFalse(Consent.covers(auto, app(both, pay, "auto", 101, 300)), "a higher limit per command");
        assertFalse(Consent.covers(auto, app(both, pay, "auto", 100, 301)), "a higher limit per day");
        assertTrue(Consent.covers(auto, asked), "back to asking");
    }

    @Test
    void theQuestionListsEverythingTheAppGets() {
        var lines = Consent.lines(app(java.util.Set.of("you.read", "commands.run"), java.util.List.of("pay <to:player> <amount:money>"), "auto", 100, 300));
        assertEquals(java.util.List.of("See your name, position and items", "Run these commands without asking you:",
                "   /pay <to:player> <amount:money>", "Money without asking: up to 100 per command and 300 a day."), lines);
        // Every permission an action or event needs has words for the question.
        var needed = new java.util.HashSet<>(Bridge.ACTIONS.values());
        needed.addAll(AppEvents.EVENTS.values());
        needed.remove(Bridge.SSC_ONLY);
        assertEquals(needed, Consent.LABELS.keySet());
    }

    @Test
    void commandsMustFitAnApprovedPattern() {
        var app = new Grants.App("id", "Shop", true, java.util.Set.of("commands.run"),
                java.util.List.of("pay <to:player> <amount:money>", "spawn"), "ask", 0, 0, true);
        assertEquals(new java.math.BigDecimal("250"), app.match("/pay Steve 250"));
        assertEquals(java.math.BigDecimal.ZERO, app.match("spawn"));
        assertNull(app.match("pay Steve 1k"), "only plain numbers count as money");
        assertNull(app.match("ban Steve"));
        var off = new Grants.App("id", "Shop", true, java.util.Set.of(), java.util.List.of("spawn"), "ask", 0, 0, true);
        assertNull(off.match("spawn"), "the switch has to be on");
        var notSetUp = new Grants.App("id", "Shop", false, java.util.Set.of("commands.run"), java.util.List.of("spawn"), "ask", 0, 0, true);
        assertNull(notSetUp.match("spawn"), "nothing before the setup wizard");
        assertFalse(notSetUp.has("commands.run"));
    }

    @Test
    void moneyAsksInAskModeAndAboveTheLimitsInAuto() {
        var zero = java.math.BigDecimal.ZERO;
        var fifty = new java.math.BigDecimal("50");
        assertEquals(Money.Decision.ASK, Money.decide("ask", zero, 100, 300, zero));
        assertEquals(Money.Decision.RUN, Money.decide("auto", zero, 0, 0, zero), "no money, no limit");
        assertEquals(Money.Decision.RUN, Money.decide("auto", fifty, 100, 300, new java.math.BigDecimal("250")));
        assertEquals(Money.Decision.OVER_DAY, Money.decide("auto", fifty, 100, 300, new java.math.BigDecimal("250.01")));
        assertEquals(Money.Decision.OVER_CALL, Money.decide("auto", new java.math.BigDecimal("100.5"), 100, 300, zero));
        assertEquals(Money.Decision.OVER_CALL, Money.decide("auto", fifty, 0, 0, zero), "a ceiling of 0 always asks");
    }

    @Test
    void readsGrantsByOriginInBothShapes() {
        var body = com.google.gson.JsonParser.parseString("""
                {"apps": [{"id": "a1", "origin": "https://Shop.Example/", "name": "Shop", "setup": true,
                  "permissions": ["you.read", "commands.run"], "commands": [{"pattern": "pay <to:player> <amount:money>"}],
                  "mode": "auto", "moneyPerCall": 100, "moneyPerDay": 300, "autoAllowed": true},
                 {"id": "a2", "origin": "https://new.example", "name": "New", "setup": false,
                  "permissions": [], "commands": [], "mode": "ask", "moneyPerCall": 0, "moneyPerDay": 0, "autoAllowed": false}]}""").getAsJsonObject();
        var grants = Grants.parse(body);
        var app = grants.get("https://shop.example");
        assertEquals("Shop", app.name());
        assertTrue(app.has("you.read"));
        assertEquals("auto", app.mode());
        assertEquals(300, app.moneyPerDay());
        assertFalse(grants.get("https://new.example").setup());
        // An API from before the setup wizard: command roots, no setup flag.
        var old = Grants.parse(com.google.gson.JsonParser.parseString("""
                {"apps": [{"origin": "https://old.example", "name": "Old",
                  "permissions": ["commands.run"], "commands": ["spawn"]}]}""").getAsJsonObject());
        assertTrue(old.get("https://old.example").setup());
        assertEquals("ask", old.get("https://old.example").mode());
        assertTrue(Grants.parse(new com.google.gson.JsonObject()).isEmpty());
    }

    @Test
    void appSetupIsForSscAlone() {
        assertEquals(Bridge.SSC_ONLY, AppEvents.permissionOf("app.setup"));
        assertEquals("commands.run", Bridge.permissionOf("commands.plan"));
    }
}
