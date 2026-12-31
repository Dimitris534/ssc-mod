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
