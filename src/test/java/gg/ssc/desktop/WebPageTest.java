package gg.ssc.desktop;

import gg.ssc.mcef.McefWebPage;
import org.junit.jupiter.api.Test;

import java.awt.Rectangle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SSC Browser goes to websites only, and its place on the page is worked out to the pixel. */
class WebPageTest {
    @Test
    void onlyWebsitesOpen() {
        assertTrue(McefWebPage.allowed("https://www.google.com/search?q=a|b"));
        assertTrue(McefWebPage.allowed("HTTP://example.com"));
        for (String no : new String[]{null, "", "file:///C:/Users", "chrome://settings", "javascript:alert(1)", "data:text/html,hi",
                "view-source:https://a.example", "https://", "https:///etc", " https://a.example"})
            assertFalse(McefWebPage.allowed(no), String.valueOf(no));
    }

    @Test
    void discordStaysOnDiscord() {
        for (String yes : new String[]{"https://discord.com/app", "https://discord.com", "https://ptb.discord.com/login", "HTTPS://Discord.com/channels/@me"})
            assertTrue(McefWebPage.Site.DISCORD.allows(yes), yes);
        for (String no : new String[]{null, "", "http://discord.com/app", "https://discord.com.example/", "https://notdiscord.com/", "https://discord.com@a.example/",
                "https://a.example/discord.com/", "https://a.example/https://discord.com/", "https://discord.com:8443/", "https://discord.gg/x", "javascript:alert(1)"})
            assertFalse(McefWebPage.Site.DISCORD.allows(no), String.valueOf(no));
        assertTrue(McefWebPage.Site.ANY.allows("https://a.example"));
        assertFalse(McefWebPage.Site.ANY.allows("file:///C:/Windows/win.ini"));
    }

    @Test
    void watchTogetherStaysOnYouTube() {
        for (String yes : new String[]{"https://www.youtube.com/", "https://youtube.com/watch?v=x", "https://consent.youtube.com/m?x=1", "https://accounts.google.com/ServiceLogin",
                "https://accounts.google.gr/x", "https://accounts.google.co.uk/x"})
            assertTrue(McefWebPage.Site.YOUTUBE.allows(yes), yes);
        for (String no : new String[]{null, "http://www.youtube.com/", "https://youtube.com.example/", "https://notyoutube.com/", "https://www.google.com/",
                "https://accounts.google.com.a.example/", "https://accounts.google.example/"})
            assertFalse(McefWebPage.Site.YOUTUBE.allows(no), String.valueOf(no));
    }

    @Test
    void itsPlaceFollowsThePagesSize() {
        double[] half = {0.25, 0.1, 0.5, 0.8};
        assertEquals(new Rectangle(250, 50, 500, 400), WebPage.at(half, 1000, 500));
        assertEquals(new Rectangle(125, 25, 250, 200), WebPage.at(half, 500, 250));
        // Never past the page, whatever it is told.
        assertEquals(new Rectangle(900, 0, 100, 500), WebPage.at(new double[]{0.9, -1, 5, 9}, 1000, 500));
        assertNull(WebPage.at(new double[]{1.5, 0, 0.5, 0.5}, 1000, 500));
        assertNull(WebPage.at(new double[]{Double.NaN, 0, Double.NaN, 1}, 1000, 500));
    }

    @Test
    void paintingMarksTheTilesItTouches() {
        Tiles.Grid grid = new Tiles.Grid(6, 3);
        assertEquals(1, WebPage.tiles(new Rectangle(0, 0, 100, 100), 600, 300, grid));
        assertEquals(0b11, WebPage.tiles(new Rectangle(99, 0, 2, 1), 600, 300, grid));
        assertEquals(1L << 17, WebPage.tiles(new Rectangle(599, 299, 1, 1), 600, 300, grid));
        assertEquals(grid.all(), WebPage.tiles(new Rectangle(0, 0, 600, 300), 600, 300, grid));
        assertEquals(0, WebPage.tiles(new Rectangle(), 600, 300, grid));
    }
}
