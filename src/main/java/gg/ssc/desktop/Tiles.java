package gg.ssc.desktop;

import gg.ssc.io.Jpeg;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * A shared block screen's picture on its way to and from SSC (ADR-0075): three
 * rows of square tiles, so only those that changed travel. The quality its owner
 * picked says how many pixels a tile has. Same bytes as apps/api/src/mod/walls.ts:
 * picture number (4), width (2), height (2), then per tile column (1), row (1),
 * length (4) and its JPEG.
 */
final class Tiles {
    private Tiles() {}

    static final int ROWS = 3;

    /** A tile is size by size pixels; jpeg is how much of them the JPEG keeps, 0 to 1. */
    record Quality(String name, int size, float jpeg) {
        int height() {
            return size * ROWS;
        }
    }

    static final Quality NORMAL = new Quality("Normal quality", 160, 0.6f);
    /** What a player can pick, in the order the button goes through them. */
    static final List<Quality> QUALITIES = List.of(new Quality("Low quality", 120, 0.5f), NORMAL, new Quality("High quality", 240, 0.75f));

    static Quality quality(int height) {
        for (Quality q : QUALITIES) if (q.height() == height) return q;
        return NORMAL;
    }

    /** SSC takes 300 KB at once. */
    static final int MOST_BYTES = 290_000;

    /** A tile's pixels, size by size, as the game's textures want them: ABGR. */
    record Tile(int column, int row, int[] pixels) {}

    /** What a viewer was sent. */
    record Picture(long number, int size, List<Tile> tiles) {}

    static int columns(Wall wall) {
        return ROWS * wall.width() / wall.height();
    }

    /** Every tile, a bit each, row by row. */
    static long all(int columns) {
        return (1L << columns * ROWS) - 1;
    }

    /** Shrinks (or stretches) w by h pixels to one tile: each pixel is the average of those it covers. */
    static int[] fit(int[] from, int w, int h, int size) {
        int[] out = new int[size * size];
        for (int y = 0; y < size; y++) {
            int top = y * h / size, bottom = Math.max(top + 1, (y + 1) * h / size);
            for (int x = 0; x < size; x++) {
                int left = x * w / size, right = Math.max(left + 1, (x + 1) * w / size);
                int a = 0, b = 0, c = 0, n = (bottom - top) * (right - left);
                for (int sy = top; sy < bottom; sy++)
                    for (int sx = left; sx < right; sx++) {
                        int p = from[sy * w + sx];
                        a += p & 0xFF;
                        b += p >> 8 & 0xFF;
                        c += p >> 16 & 0xFF;
                    }
                out[y * size + x] = 0xFF000000 | c / n << 16 | b / n << 8 | a / n;
            }
        }
        return out;
    }

    static byte[] jpeg(int[] pixels, Quality q) throws IOException {
        BufferedImage image = new BufferedImage(q.size(), q.size(), BufferedImage.TYPE_INT_BGR);
        System.arraycopy(pixels, 0, ((DataBufferInt) image.getRaster().getDataBuffer()).getData(), 0, pixels.length);
        return Jpeg.encode(image, q.jpeg());
    }

    static ByteBuffer start(int columns, Quality q) {
        return ByteBuffer.allocate(MOST_BYTES).putInt(0).putShort((short) (columns * q.size())).putShort((short) q.height());
    }

    /** False when it no longer fits. */
    static boolean add(ByteBuffer to, int column, int row, byte[] jpeg) {
        if (to.remaining() < jpeg.length + 6) return false;
        to.put((byte) column).put((byte) row).putInt(jpeg.length).put(jpeg);
        return true;
    }

    /** Reads what SSC sent. Null when it is not a picture with this many columns; a tile that is no JPEG of its size is left out. */
    static Picture read(byte[] bytes, int columns) {
        try {
            ByteBuffer in = ByteBuffer.wrap(bytes);
            long number = in.getInt() & 0xFFFFFFFFL;
            int width = in.getShort(), height = in.getShort();
            int size = height / ROWS;
            if (quality(height).height() != height || width != columns * size) return null;
            List<Tile> tiles = new ArrayList<>();
            while (in.hasRemaining()) {
                int column = in.get(), row = in.get(), length = in.getInt();
                if (column < 0 || column >= columns || row < 0 || row >= ROWS || length < 0 || length > in.remaining()) return null;
                byte[] jpeg = new byte[length];
                in.get(jpeg);
                BufferedImage image = Jpeg.decode(jpeg, size, size);
                if (image == null) continue;
                BufferedImage plain = new BufferedImage(size, size, BufferedImage.TYPE_INT_BGR);
                plain.getGraphics().drawImage(image, 0, 0, null);
                int[] pixels = ((DataBufferInt) plain.getRaster().getDataBuffer()).getData();
                for (int i = 0; i < pixels.length; i++) pixels[i] |= 0xFF000000;
                tiles.add(new Tile(column, row, pixels));
            }
            return new Picture(number, size, tiles);
        } catch (BufferUnderflowException e) {
            return null;
        }
    }
}
