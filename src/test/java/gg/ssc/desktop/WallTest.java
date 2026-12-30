package gg.ssc.desktop;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Block screens: how they grow, what they cover, and where a ray lands on the page. */
class WallTest {
    private static final BlockPos START = new BlockPos(-7, 70, 12);

    private static Wall one(Direction face) {
        return Wall.one("overworld", START, face);
    }

    private static void contains(Wall big, Wall small, BlockPos clicked) {
        for (BlockPos b : small.blocks()) assertTrue(big.covers(b, small.face()), "lost " + b);
        assertTrue(big.covers(clicked, small.face()), "missed the clicked side");
    }

    @ParameterizedTest
    @EnumSource(value = Direction.class, names = {"NORTH", "SOUTH", "EAST", "WEST"})
    void growsTowardsTheClickThroughEverySize(Direction face) {
        for (int towards : new int[]{-1, 1}) {
            Wall w = one(face);
            for (int[] size : new int[][]{{2, 2}, {3, 6}, {6, 12}}) {
                BlockPos clicked = w.block(towards < 0 ? -1 : w.width(), 0);
                Wall next = w.grown(clicked, face, any -> true);
                assertNotNull(next);
                assertEquals(size[0], next.height());
                assertEquals(size[1], next.width());
                contains(next, w, clicked);
                // The far edge stays where it was.
                int kept = towards < 0 ? w.width() - 1 : 0;
                int edge = towards < 0 ? next.width() - 1 : 0;
                BlockPos a = w.block(kept, w.height() - 1), b = next.block(edge, next.height() - 1);
                assertEquals(a, b, "grew the wrong way");
                w = next;
            }
            assertTrue(w.largest());
            assertNull(w.grown(w.block(-1, 0), face, any -> true));
        }
    }

    @ParameterizedTest
    @EnumSource(value = Direction.class, names = {"NORTH", "SOUTH", "EAST", "WEST"})
    void growsUpAndDown(Direction face) {
        Wall w = one(face);
        Wall up = w.grown(START.above(), face, any -> true);
        contains(up, w, START.above());
        assertEquals(START.getY() + 1, up.corner().getY());
        Wall down = w.grown(START.below(), face, any -> true);
        contains(down, w, START.below());
        assertEquals(START.getY(), down.corner().getY());
    }

    @Test
    void movesAsideWhenTheFirstSpotIsBlocked() {
        Wall w = one(Direction.SOUTH);
        BlockPos clicked = w.block(1, 0);
        // Nothing above may be covered, so it has to grow down instead of up.
        Wall next = w.grown(clicked, Direction.SOUTH, x -> !x.covers(START.above(), Direction.SOUTH));
        contains(next, w, clicked);
        assertEquals(START, next.corner());
        assertNull(w.grown(clicked, Direction.SOUTH, x -> false));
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
        assertNull(w.grown(w.block(2, 0), Direction.EAST, any -> true));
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
    void refusesOtherSizesAndSides() {
        assertTrue(Wall.allowed(Direction.NORTH, 3, 6));
        assertFalse(Wall.allowed(Direction.NORTH, 6, 3));
        assertFalse(Wall.allowed(Direction.UP, 1, 1));
        assertFalse(Wall.allowed(Direction.NORTH, 100, 200));
    }
}
