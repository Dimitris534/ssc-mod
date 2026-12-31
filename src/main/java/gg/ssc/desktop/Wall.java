package gg.ssc.desktop;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * Where a block screen sits (ADR-0075): a rectangle of block sides on a wall.
 * {@code corner} is the block behind its top left, as seen by someone facing it.
 * Geometry only, so it can be tested without a game.
 */
record Wall(String dim, BlockPos corner, Direction face, int height, int width) {
    /** The most blocks a screen can be high or wide: a player's game also checks and draws the screens of others. */
    static final int MOST = 512;

    /** Where on the screen a ray lands, 0 to 1 from the left and from the top, and how far away. */
    record Spot(double u, double v, double distance) {}

    static Wall one(String dim, BlockPos block, Direction face) {
        return new Wall(dim, block.immutable(), face, 1, 1);
    }

    /** Whether this is a size and side a screen can have; for walls that come from elsewhere. */
    static boolean allowed(Direction face, int height, int width) {
        return face.getAxis().isHorizontal() && height >= 1 && height <= MOST && width >= 1 && width <= MOST;
    }

    /** To the right, for someone facing the wall. */
    Direction right() {
        return face.getCounterClockWise();
    }

    BlockPos block(int column, int row) {
        return corner.relative(right(), column).below(row);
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

    /** Stretched to take in this side too. Null when the side is on another wall or already covered. */
    Wall stretched(BlockPos b, Direction side) {
        if (!samePlane(b, side) || covers(b, side)) return null;
        int left = Math.min(0, column(b)), top = Math.min(0, row(b));
        int right = Math.max(width - 1, column(b)), bottom = Math.max(height - 1, row(b));
        return new Wall(dim, block(left, top), face, bottom - top + 1, right - left + 1);
    }

    /** Without the block at this spot and all between it and the nearest edge. Null when it is one block. */
    Wall cut(Spot at) {
        if (height == 1 && width == 1) return null;
        double sideways = Math.min(at.u(), 1 - at.u()), upright = Math.min(at.v(), 1 - at.v());
        if (height == 1 || width > 1 && sideways <= upright) {
            int column = Math.clamp((int) (at.u() * width), 0, width - 1);
            return at.u() < 0.5 ? new Wall(dim, block(column + 1, 0), face, height, width - column - 1)
                    : new Wall(dim, corner, face, height, column);
        }
        int row = Math.clamp((int) (at.v() * height), 0, height - 1);
        return at.v() < 0.5 ? new Wall(dim, block(0, row + 1), face, height - row - 1, width)
                : new Wall(dim, corner, face, row, width);
    }

    /** The screen's page: pixels drawn, and how much smaller that is than its layout. */
    record Page(int width, int height, double factor) {}

    // A page is laid out 1080 high, taller where it would get narrower than a phone,
    // and never longer than four of those: a strip then gets a thin page, not a huge one.
    private static final int PAGE_H = 1080, PAGE_LEAST_W = 360, PAGE_MOST = 4 * PAGE_H;
    /** The most pixels drawn: those of a page twice as wide as high. Longer ones are less sharp instead. */
    private static final double PAGE_PIXELS = 2.0 * PAGE_H * PAGE_H;

    Page page(int resolution) {
        double shape = (double) width / height;
        double h = Math.min(Math.max(PAGE_H, PAGE_LEAST_W / shape), Math.min(PAGE_MOST, PAGE_MOST / shape));
        double factor = Math.min(Math.min(1, (double) resolution / PAGE_H), Math.sqrt(PAGE_PIXELS / (h * h * shape)));
        return new Page((int) Math.max(1, Math.round(h * shape * factor)), (int) Math.max(1, Math.round(h * factor)), factor);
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
