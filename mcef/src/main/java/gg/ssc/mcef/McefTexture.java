/*
 *     MCEF (Minecraft Chromium Embedded Framework)
 *     Copyright (C) 2023 CinemaMod Group
 *
 *     This library is free software; you can redistribute it and/or
 *     modify it under the terms of the GNU Lesser General Public
 *     License as published by the Free Software Foundation; either
 *     version 2.1 of the License, or (at your option) any later version.
 *
 *     This library is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *     Lesser General Public License for more details.
 *
 *     You should have received a copy of the GNU Lesser General Public
 *     License along with this library; if not, write to the Free Software
 *     Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
 *     USA
 *
 * Modified by SSC (2026): replaces MCEFRenderer and MCEFDirectTexture. Minecraft
 * 26.3 draws through OpenGL or Vulkan, so the page goes into a DynamicTexture
 * and is uploaded through the game's own texture API instead of raw OpenGL.
 */
package gg.ssc.mcef;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/** The browser's picture as a game texture. Render thread only. */
public final class McefTexture {
    /** The colour a page paints where another page shows through it, as Chromium's BGRA read as an int. */
    static final int CLEAR = 0xFF010203;

    private static int next;

    private final Identifier id = Identifier.fromNamespaceAndPath("ssc-mcef", "browser/" + next++);
    private Picture texture;
    private boolean smooth;
    private boolean seeThrough;
    private int width;
    private int height;

    public Identifier id() {
        return id;
    }

    public boolean ready() {
        return texture != null;
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** Blends between pixels, for a picture seen from any distance; off, pixels stay exact, for one drawn flat on the screen. */
    public void smooth(boolean on) {
        smooth = on;
        if (texture != null) texture.smooth(on);
    }

    /** While on, pixels of the colour {@link #CLEAR} are written as see-through. */
    void seeThrough(boolean on) {
        seeThrough = on;
    }

    /** Whether another page shows through here. */
    public boolean clear(int x, int y) {
        return texture != null && x >= 0 && y >= 0 && x < width && y < height
                && MemoryUtil.memGetInt(texture.getPixels().getPointer() + ((long) y * width + x) * 4) == 0;
    }

    /** DynamicTexture picks its own filter and has no setter. */
    public static final class Picture extends DynamicTexture {
        public Picture(int w, int h) {
            super(() -> "ssc-mcef browser", w, h, true);
        }

        public void smooth(boolean on) {
            sampler = RenderSystem.getSamplerCache().getClampToEdge(on ? FilterMode.LINEAR : FilterMode.NEAREST);
        }
    }

    void resize(int w, int h) {
        if (texture != null && w == width && h == height) return;
        close();
        texture = new Picture(w, h);
        texture.smooth(smooth);
        Minecraft.getInstance().getTextureManager().register(id, texture);
        width = w;
        height = h;
    }

    /**
     * Copies a rectangle of Chromium's BGRA pixels ({@code stride} pixels a row)
     * to (dx, dy) in the texture, as RGBA.
     */
    void write(ByteBuffer bgra, int stride, int sx, int sy, int dx, int dy, int w, int h) {
        if (texture == null) return;
        w = Math.min(w, width - dx);
        h = Math.min(h, height - dy);
        if (w <= 0 || h <= 0 || dx < 0 || dy < 0) return;
        long src = MemoryUtil.memAddress(bgra);
        long dst = texture.getPixels().getPointer();
        long limit = (long) bgra.capacity();
        for (int row = 0; row < h; row++) {
            long from = ((long) (sy + row) * stride + sx) * 4;
            if (from + (long) w * 4 > limit) return;
            long to = ((long) (dy + row) * width + dx) * 4;
            for (int col = 0; col < w; col++) {
                int v = MemoryUtil.memGetInt(src + from + col * 4L);
                // BGRA to RGBA: swap the red and blue bytes.
                v = seeThrough && v == CLEAR ? 0 : (v & 0xFF00FF00) | ((v >>> 16) & 0xFF) | ((v & 0xFF) << 16);
                MemoryUtil.memPutInt(dst + to + col * 4L, v);
            }
        }
    }

    /** Copies a rectangle out, as ABGR ints. It must lie inside the picture. */
    public int[] read(int x, int y, int w, int h) {
        int[] out = new int[w * h];
        long from = texture.getPixels().getPointer();
        for (int row = 0; row < h; row++)
            MemoryUtil.memIntBuffer(from + ((long) (y + row) * width + x) * 4, w).get(out, row * w, w);
        return out;
    }

    void upload() {
        if (texture != null) texture.upload();
    }

    void close() {
        if (texture == null) return;
        Minecraft.getInstance().getTextureManager().release(id);
        texture = null;
    }
}
