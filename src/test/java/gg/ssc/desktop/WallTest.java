package gg.ssc.desktop;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Block screens: how they are resized, what they cover, and where a ray lands on the page. */
class WallTest {
    private static final BlockPos START = new BlockPos(-7, 70, 12);

    private static Wall one(Direction face) {
        return Wall.one("overworld", START, face);
    }

    private static void is(Wall w, int column, int row, int height, int width, Wall from) {
        assertEquals(new Wall("overworld", from.block(column, row), from.face(), height, width), w);
    }

    @ParameterizedTest
    @EnumSource(value = Direction.class, names = {"NORTH", "SOUTH", "EAST", "WEST"})
    void stretchesToTheClickedSide(Direction face) {
        Wall w = one(face);
        is(w.stretched(w.block(1, 0), face), 0, 0, 1, 2, w);
        is(w.stretched(w.block(0, -9), face), 0, -9, 10, 1, w);
        Wall big = w.stretched(w.block(-30, 4), face);
        is(big, -30, 0, 5, 31, w);
        // The far edges stay where they were.
        is(big.stretched(big.block(35, -2), face), 0, -2, 7, 36, big);
        assertNull(big.stretched(w.block(-3, 2), face), "already on it");
        assertNull(w.stretched(w.block(1, 0), face.getOpposite()));
        assertNull(w.stretched(w.block(1, 0).relative(face), face), "another wall");
    }

    @ParameterizedTest
    @EnumSource(value = Direction.class, names = {"NORTH", "SOUTH", "EAST", "WEST"})
    void cutsFromTheNearestEdge(Direction face) {
        Wall w = new Wall("overworld", START, face, 10, 20);
        is(w.cut(new Wall.Spot(3.5 / 20, 0.5, 5)), 4, 0, 10, 16, w);
        is(w.cut(new Wall.Spot(12.5 / 20, 0.5, 5)), 0, 0, 10, 12, w);
        is(w.cut(new Wall.Spot(0.5, 0.01, 5)), 0, 1, 9, 20, w);
        is(w.cut(new Wall.Spot(0.5, 6.5 / 10, 5)), 0, 0, 6, 20, w);
    }

    @Test
    void cutsDownToOneBlockAndNoFurther() {
        for (double u = 0; u <= 1; u += 0.1)
            for (double v = 0; v <= 1; v += 0.1)
                for (int h = 1; h <= 5; h++)
                    for (int width = 1; width <= 5; width++) {
                        Wall w = new Wall("overworld", START, Direction.SOUTH, h, width);
                        Wall less = w.cut(new Wall.Spot(u, v, 5));
                        if (h == 1 && width == 1) {
                            assertNull(less);
                            continue;
                        }
                        assertTrue(Wall.allowed(less.face(), less.height(), less.width()), less.toString());
                        assertTrue(less.height() * less.width() < h * width);
                        assertTrue(w.covers(less.corner(), less.face())
                                && w.covers(less.block(less.width() - 1, less.height() - 1), less.face()));
                    }
    }

    @Test
    void aPageKeepsItsShapeAndABoundedSize() {
        Wall.Page square = new Wall("overworld", START, Direction.SOUTH, 2, 2).page(1080);
        assertEquals(new Wall.Page(1080, 1080, 1), square);
        assertEquals(new Wall.Page(2160, 1080, 1), new Wall("overworld", START, Direction.SOUTH, 6, 12).page(1080));
        assertEquals(new Wall.Page(960, 480, 480 / 1080.0), new Wall("overworld", START, Direction.SOUTH, 3, 6).page(480));
        // As narrow as a phone, and taller for it.
        assertEquals(new Wall.Page(360, 2160, 1), new Wall("overworld", START, Direction.SOUTH, 12, 2).page(1080));
        for (int h : new int[]{1, 2, 3, 7, 40, Wall.MOST})
            for (int w : new int[]{1, 2, 3, 7, 40, Wall.MOST})
                for (int resolution : Desktop.RESOLUTIONS) {
                    Wall.Page p = new Wall("overworld", START, Direction.SOUTH, h, w).page(resolution);
                    String what = h + "x" + w + " " + p;
                    assertTrue(p.width() * p.height() <= 2160 * 1080 * 1.01, what);
                    assertTrue(Math.max(p.width(), p.height()) <= 4320, what);
                    // Chromium zooms out to a quarter at most.
                    assertTrue(p.factor() >= 0.25 && p.factor() <= 1, what);
                    // Every tile of a shared picture has something to show.
                    Tiles.Grid grid = Tiles.grid(new Wall("overworld", START, Direction.SOUTH, h, w));
                    assertTrue(p.width() >= grid.columns() && p.height() >= grid.rows(), what);
                }
    }

    @Test
    void onlySidesNextToItCount() {
        Wall w = one(Direction.EAST);
        assertTrue(w.nextTo(w.block(1, 0), Direction.EAST));
        assertTrue(w.nextTo(w.block(-1, -1), Direction.EAST));
        assertFalse(w.nextTo(w.block(2, 0), Direction.EAST));
        assertFalse(w.nextTo(START, Direction.EAST));
        assertFalse(w.nextTo(w.block(1, 0), Direction.WEST));
        assertFalse(w.nextTo(w.block(1, 0).relative(Direction.EAST), Direction.EAST));
    }

    @ParameterizedTest
    @EnumSource(value = Direction.class, names = {"NORTH", "SOUTH", "EAST", "WEST"})
    void aRayLandsWhereThePointIs(Direction face) {
        Wall w = new Wall("overworld", START, face, 3, 6);
        // Someone standing 5 blocks in front of the middle.
        double ex = w.x(3, 5), ey = w.y(1.5), ez = w.z(3, 5);
        for (double[] p : new double[][]{{0, 0}, {6, 0}, {0, 3}, {6, 3}, {1.5, 0.75}}) {
            Wall.Spot s = w.hit(ex, ey, ez, w.x(p[0], 0) - ex, w.y(p[1]) - ey, w.z(p[0], 0) - ez);
            assertEquals(p[0] / 6, s.u(), 1e-9);
            assertEquals(p[1] / 3, s.v(), 1e-9);
        }
        Wall.Spot middle = w.hit(ex, ey, ez, -face.getStepX(), 0, -face.getStepZ());
        assertEquals(5, middle.distance(), 1e-9);
        // The left of the page is on the viewer's left.
        BlockPos left = w.block(0, 0), right = w.block(5, 0);
        assertEquals(face.getCounterClockWise(), Direction.getNearest(right.subtract(left), null));
        // Not from behind, and not when looking away.
        assertNull(w.hit(ex, ey, ez, face.getStepX(), 0, face.getStepZ()));
        assertNull(w.hit(w.x(3, -5), ey, w.z(3, -5), face.getStepX(), 0, face.getStepZ()));
    }

    @Test
    void measuresDistanceToTheNearestPart() {
        Wall w = new Wall("overworld", START, Direction.SOUTH, 2, 2);
        assertEquals(0, w.distanceSq(w.x(1, 0), w.y(1), w.z(1, 0)), 1e-9);
        assertEquals(25, w.distanceSq(w.x(1, 5), w.y(1), w.z(1, 5)), 1e-9);
        assertEquals(9, w.distanceSq(w.x(5, 0), w.y(1), w.z(5, 0)), 1e-9);
    }

    @Test
    void refusesImpossibleSizesAndSides() {
        assertTrue(Wall.allowed(Direction.NORTH, 6, 3));
        assertTrue(Wall.allowed(Direction.NORTH, Wall.MOST, Wall.MOST));
        assertFalse(Wall.allowed(Direction.UP, 1, 1));
        assertFalse(Wall.allowed(Direction.NORTH, 0, 1));
        assertFalse(Wall.allowed(Direction.NORTH, 1, -1));
        assertFalse(Wall.allowed(Direction.NORTH, Wall.MOST + 1, 1));
    }
}
