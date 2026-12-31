package gg.ssc.desktop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WatchTest {
    @Test
    void soundFadesWithDistance() {
        assertEquals(100, Watch.volume(1, 0));
        assertEquals(100, Watch.volume(1, 8));
        assertEquals(50, Watch.volume(1, 24));
        assertEquals(0, Watch.volume(1, 40));
        assertEquals(0, Watch.volume(1, 48));
        assertEquals(25, Watch.volume(0.5, 24));
        assertEquals(0, Watch.volume(0, 0));
    }

    @Test
    void onlyAVideosIdGoesIntoThePage() {
        assertTrue(Watch.video("aqz-KE-bpKQ"));
        for (String no : new String[]{"", "aqz-KE-bpK", "aqz-KE-bpKQQ", "aqz-KE-bpK'", "https://a.example"}) assertFalse(Watch.video(no), no);
    }

    @Test
    void followsWhatYouTubesPageSays() {
        for (String no : new String[]{"hello", "ssc-watch", "ssc-watch a b c", "ssc-watch aqz-KE-bpKQ x true", "ssc-watch aqz-KE-bpKQ 1.00", "ssc-watch aqz-KE-bpK' 1.00 true"}) {
            Watch.said(no);
            assertFalse(Watch.hosting(), no);
        }
        Watch.said("ssc-watch aqz-KE-bpKQ 31.90 false");
        assertEquals("{\"video\":\"aqz-KE-bpKQ\",\"at\":31.9,\"playing\":false}", Watch.state().toString());
        Watch.stop();
        assertFalse(Watch.hosting());
    }

    @Test
    void timeStandsStillWhilePaused() {
        long tenSecondsAgo = System.nanoTime() - 10_000_000_000L;
        assertEquals(30, Watch.now(30, false, tenSecondsAgo));
        assertEquals(40, Watch.now(30, true, tenSecondsAgo), 0.5);
    }
}
