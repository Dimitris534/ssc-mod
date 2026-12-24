package gg.ssc.capture;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HistoryWalkTest {
    private static final String CLEAR_HINT = "- To remove all old entries, type /csn clear";

    @Test
    void aHistoryWithNoFooterEndsAtTheClearHint() {
        assertTrue(HistoryWalk.onlyPage(CLEAR_HINT, 1, false));
        assertFalse(HistoryWalk.onlyPage("+ Steve bought 64xHoneycomb 137d18h12m ago (+3500 Coins)", 1, false));
        assertFalse(HistoryWalk.onlyPage("ChestShop Notifier // Latest Commissions", 1, false));
    }

    @Test
    void aLongerHistoryGoesOnPastTheClearHint() {
        assertFalse(HistoryWalk.onlyPage(CLEAR_HINT, 1, true));
    }
}
