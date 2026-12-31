package gg.ssc.desktop;

import gg.ssc.io.Jpeg;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A shared screen's picture: there and back, and what a viewer's game refuses. */
class TilesTest {
    // ABGR: a strong orange, so swapped colours show.
    private static final int ORANGE = 0xFF1080F0;

    private static final int SIZE = Tiles.NORMAL.size();

    /** A 3x6 screen's picture. */
    private static final Tiles.Grid WIDE = new Tiles.Grid(6, 3);

    private static int[] plain(int color, int n) {
        int[] out = new int[n];
        Arrays.fill(out, color);
        return out;
    }

    private static byte[] one(int column, int row, byte[] jpeg) {
        return one(column, row, jpeg, Tiles.NORMAL);
    }

    private static byte[] one(int column, int row, byte[] jpeg, Tiles.Quality q) {
        ByteBuffer b = Tiles.start(WIDE, q);
        assertTrue(Tiles.add(b, column, row, jpeg));
        return Arrays.copyOf(b.array(), b.position());
    }

    @Test
    void anyShapeHas9To18Tiles() {
        // Height, width, then columns, rows. mod-walls.test.ts in the API has the same list.
        int[][] sizes = {{1, 1, 3, 3}, {2, 2, 3, 3}, {3, 6, 6, 3}, {6, 12, 6, 3}, {5, 7, 4, 3}, {7, 5, 3, 4},
                {6, 13, 6, 3}, {6, 18, 9, 2}, {12, 1, 1, 18}, {1, 512, 18, 1}};
        for (int[] s : sizes)
            assertEquals(new Tiles.Grid(s[2], s[3]), Tiles.grid(new Wall("overworld", BlockPos.ZERO, Direction.SOUTH, s[0], s[1])));
        assertEquals(18, Long.bitCount(WIDE.all()));
    }

    @Test
    void aTallPictureComesBack() throws IOException {
        Tiles.Grid tall = new Tiles.Grid(1, 18);
        ByteBuffer b = Tiles.start(tall, Tiles.NORMAL);
        assertTrue(Tiles.add(b, 0, 17, Tiles.jpeg(plain(ORANGE, SIZE * SIZE), Tiles.NORMAL)));
        byte[] bytes = Arrays.copyOf(b.array(), b.position());
        var got = Tiles.read(bytes, tall);
        assertEquals(SIZE, got.size());
        assertEquals(17, got.tiles().getFirst().row());
        assertNull(Tiles.read(bytes, new Tiles.Grid(18, 1)));
    }

    @Test
    void aTileComesBackTheSameColour() throws IOException {
        for (Tiles.Quality q : Tiles.QUALITIES) {
            var got = Tiles.read(one(5, 2, Tiles.jpeg(plain(ORANGE, q.size() * q.size()), q), q), WIDE);
            assertEquals(q.size(), got.size());
            assertEquals(1, got.tiles().size());
            var tile = got.tiles().getFirst();
            assertEquals(5, tile.column());
            assertEquals(2, tile.row());
            assertEquals(q.size() * q.size(), tile.pixels().length);
            int p = tile.pixels()[q.size() * 80 + 80];
            for (int shift = 0; shift < 32; shift += 8)
                assertTrue(Math.abs((p >>> shift & 0xFF) - (ORANGE >>> shift & 0xFF)) <= 4, Integer.toHexString(p));
        }
    }

    @Test
    void anUnknownQualityIsTheNormalOne() {
        assertEquals("High quality", Tiles.quality(720).name());
        assertEquals(Tiles.NORMAL, Tiles.quality(480));
        assertEquals(Tiles.NORMAL, Tiles.quality(0));
    }

    @Test
    void shrinkingAveragesAndStretchingRepeats() {
        // Black and white columns, two to a pixel, turn grey.
        int[] stripes = new int[320 * 320];
        for (int i = 0; i < stripes.length; i++) stripes[i] = i % 2 == 0 ? 0xFF000000 : 0xFFFFFFFF;
        assertEquals(0xFF7F7F7F, Tiles.fit(stripes, 320, 320, SIZE)[1000]);
        int[] small = plain(ORANGE, 120 * 120);
        assertEquals(ORANGE, Tiles.fit(small, 120, 120, SIZE)[SIZE * SIZE - 1]);
    }

    @Test
    void refusesWhatIsNotAPictureOfTheScreen() throws IOException {
        byte[] jpeg = Tiles.jpeg(plain(ORANGE, SIZE * SIZE), Tiles.NORMAL);
        byte[] good = one(0, 0, jpeg);
        assertNull(Tiles.read(good, new Tiles.Grid(3, 3)), "another shape");
        byte[] huge = good.clone();
        ByteBuffer.wrap(huge).putShort(4, (short) 8640).putShort(6, (short) 4320);
        assertNull(Tiles.read(huge, WIDE), "no quality is this high");
        assertTrue(Tiles.read(one(0, 0, jpeg, Tiles.quality(720)), WIDE).tiles().isEmpty(), "a tile of another quality");
        assertNull(Tiles.read(new byte[0], WIDE));
        assertNull(Tiles.read(Arrays.copyOf(good, good.length - 1), WIDE), "cut short");
        assertNull(Tiles.read(one(6, 0, jpeg), WIDE), "off the right");
        assertNull(Tiles.read(one(0, 3, jpeg), WIDE), "off the bottom");
        assertTrue(Tiles.read(one(0, 0, new byte[]{1, 2, 3, 4}), WIDE).tiles().isEmpty(), "no JPEG");
        BufferedImage wide = new BufferedImage(4000, 160, BufferedImage.TYPE_INT_RGB);
        assertTrue(Tiles.read(one(0, 0, Jpeg.encode(wide, 0.1f)), WIDE).tiles().isEmpty(), "another size");
    }

    @Test
    void stopsBeforeSscsLimit() {
        ByteBuffer b = Tiles.start(WIDE, Tiles.NORMAL);
        assertTrue(Tiles.add(b, 0, 0, new byte[280_000]));
        assertFalse(Tiles.add(b, 1, 0, new byte[20_000]));
        assertTrue(b.position() < 300_000);
    }
}
