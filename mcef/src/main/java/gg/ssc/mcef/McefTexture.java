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

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/** The browser's picture as a game texture. Render thread only. */
public final class McefTexture {
    private static int next;

    private final Identifier id = Identifier.fromNamespaceAndPath("ssc-mcef", "browser/" + next++);
    private DynamicTexture texture;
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

    void resize(int w, int h) {
        if (texture != null && w == width && h == height) return;
        close();
        texture = new DynamicTexture(() -> "ssc-mcef browser", w, h, true);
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
                v = (v & 0xFF00FF00) | ((v >>> 16) & 0xFF) | ((v & 0xFF) << 16);
                MemoryUtil.memPutInt(dst + to + col * 4L, v);
            }
        }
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
