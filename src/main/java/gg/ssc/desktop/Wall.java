package gg.ssc.desktop;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * Where a block screen sits (ADR-0075): a rectangle of block sides on a wall.
 * {@code corner} is the block behind its top left, as seen by someone facing it.
 * Geometry only, so it can be tested without a game.
 */
record Wall(String dim, BlockPos corner, Direction face, int height, int width) {
    /** The sizes a screen grows through, height then width. */
    private static final int[][] SIZES = {{1, 1}, {2, 2}, {3, 6}, {6, 12}};

    /** Where on the screen a ray lands, 0 to 1 from the left and from the top, and how far away. */
    record Spot(double u, double v, double distance) {}

    static Wall one(String dim, BlockPos block, Direction face) {
        return new Wall(dim, block.immutable(), face, 1, 1);
    }

    /** Whether this is a size and side a screen can have; for walls that come from elsewhere. */
    static boolean allowed(Direction face, int height, int width) {
        if (!face.getAxis().isHorizontal()) return false;
        for (int[] s : SIZES) if (s[0] == height && s[1] == width) return true;
        return false;
    }

    /** To the right, for someone facing the wall. */
    Direction right() {
        return face.getCounterClockWise();
    }

    BlockPos block(int column, int row) {
        return corner.relative(right(), column).below(row);
    }

    List<BlockPos> blocks() {
        List<BlockPos> out = new ArrayList<>(height * width);
        for (int row = 0; row < height; row++)
            for (int column = 0; column < width; column++) out.add(block(column, row));
        return out;
    }

    private int column(BlockPos b) {
        Direction r = right();
        return (b.getX() - corner.getX()) * r.getStepX() + (b.getZ() - corner.getZ()) * r.getStepZ();
    }

    private int row(BlockPos b) {
        return corner.getY() - b.getY();
    }

    private boolean samePlane(BlockPos b, Direction side) {
        return side == face && (b.getX() - corner.getX()) * face.getStepX() + (b.getZ() - corner.getZ()) * face.getStepZ() == 0;
    }

    boolean covers(BlockPos b, Direction side) {
        int c = column(b), r = row(b);
        return samePlane(b, side) && c >= 0 && c < width && r >= 0 && r < height;
    }

    /** Whether this side touches the screen's edge or a corner of it, on the same wall. */
    boolean nextTo(BlockPos b, Direction side) {
        int c = column(b), r = row(b);
        return samePlane(b, side) && !covers(b, side) && c >= -1 && c <= width && r >= -1 && r <= height;
    }

    boolean largest() {
        return height == SIZES[SIZES.length - 1][0];
    }

    /**
     * The next size up, holding the whole of this screen and the clicked side. It
     * reaches towards that side, and upwards when the click does not say; if that
     * spot is not {@code free}, the nearest one that is. Null when none is.
     */
    Wall grown(BlockPos clicked, Direction side, Predicate<Wall> free) {
        if (!nextTo(clicked, side) || largest()) return null;
        int at = 0;
        while (SIZES[at][0] != height) at++;
        int h = SIZES[at + 1][0], w = SIZES[at + 1][1];
        int c = column(clicked), r = row(clicked);
        int wantColumn = c < 0 ? width - w : c >= width ? 0 : -(w - width) / 2;
        int wantRow = r >= height ? 0 : height - h;
        record Try(int column, int row) {}
        List<Try> tries = new ArrayList<>();
        for (int col = Math.max(width, c + 1) - w; col <= Math.min(0, c); col++)
            for (int row = Math.max(height, r + 1) - h; row <= Math.min(0, r); row++) tries.add(new Try(col, row));
        tries.sort(Comparator.comparingInt(t -> Math.abs(t.column() - wantColumn) + Math.abs(t.row() - wantRow)));
        for (Try t : tries) {
            Wall next = new Wall(dim, block(t.column(), t.row()), face, h, w);
            if (free.test(next)) return next;
        }
        return null;
    }

    // The front plane's place on its axis, and the left edge's on the other.
    private double plane() {
        int at = face.getAxis() == Direction.Axis.X ? corner.getX() : corner.getZ();
        return at + (face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0);
    }

    private double left() {
        Direction r = right();
        int at = r.getAxis() == Direction.Axis.X ? corner.getX() : corner.getZ();
        return at + (r.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 0 : 1);
    }

    private int rightStep() {
        return right().getAxisDirection().getStep();
    }

    /** A point {@code across} blocks from the left, {@code down} from the top and {@code out} from the wall. */
    double x(double across, double out) {
        return face.getAxis() == Direction.Axis.X ? plane() + out * face.getStepX() : left() + across * rightStep();
    }

    double y(double down) {
        return corner.getY() + 1 - down;
    }

    double z(double across, double out) {
        return face.getAxis() == Direction.Axis.Z ? plane() + out * face.getStepZ() : left() + across * rightStep();
    }

    /** Where a ray from (x, y, z) meets the screen's plane from the front; null when it never does. May lie off the screen. */
    Spot hit(double x, double y, double z, double dx, double dy, double dz) {
        boolean onX = face.getAxis() == Direction.Axis.X;
        double towards = onX ? dx * face.getStepX() : dz * face.getStepZ();
        // Only from the front: the ray has to run against the way the wall faces.
        if (towards >= -1e-9) return null;
        double t = onX ? (plane() - x) / dx : (plane() - z) / dz;
        if (t < 0) return null;
        double across = ((onX ? z + dz * t : x + dx * t) - left()) * rightStep();
        double down = corner.getY() + 1 - (y + dy * t);
        return new Spot(across / width, down / height, t * Math.sqrt(dx * dx + dy * dy + dz * dz));
    }

    /** Distance from a point to the nearest part of the screen, squared. */
    double distanceSq(double x, double y, double z) {
        double ax = x(0, 0), bx = x(width, 0), az = z(0, 0), bz = z(width, 0);
        double dx = x - Math.clamp(x, Math.min(ax, bx), Math.max(ax, bx));
        double dy = y - Math.clamp(y, y(height), y(0));
        double dz = z - Math.clamp(z, Math.min(az, bz), Math.max(az, bz));
        return dx * dx + dy * dy + dz * dz;
    }
}
