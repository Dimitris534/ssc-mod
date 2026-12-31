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
 * Modified by SSC (2026): ported to Minecraft 26.3. Painting goes through
 * McefTexture instead of raw OpenGL, mouse buttons follow 26.3's numbering
 * (left 1, middle 2, right 3), keys arrive from SDL and are translated by
 * McefKeys, cursors go through the game's own, and the browser shortcuts (reload, zoom, back,
 * forward) are gone: the SSC desktop has its own.
 */
package gg.ssc.mcef;

import net.minecraft.client.Minecraft;
import org.cef.CefBrowserSettings;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefBrowserOsr;
import org.cef.browser.CefFrame;
import org.cef.callback.CefDragData;
import org.cef.event.CefKeyEvent;
import org.cef.event.CefMouseEvent;
import org.cef.event.CefMouseWheelEvent;
import org.cef.misc.CefCursorType;
import com.mojang.blaze3d.platform.cursor.CursorType;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import org.lwjgl.system.MemoryUtil;

import java.awt.Point;
import java.awt.Rectangle;
import java.nio.ByteBuffer;

/** One off-screen Chromium browser, drawn into a game texture. */
public class McefBrowser extends CefBrowserOsr {
    private final McefTexture texture = new McefTexture();
    private final McefDragContext dragContext = new McefDragContext();
    // CEF keeps mouse buttons in the modifier flags.
    private int buttons;

    // A dropdown or other popup, kept so it can be redrawn over each page paint.
    private ByteBuffer popupPixels;
    private Rectangle popupRect;
    private boolean popupShown;

    // The part painted since last asked, as one rectangle; null for none.
    private Rectangle dirty;

    // Only the page under the pointer sets the game's cursor.
    private boolean pointed = true;
    private CefCursorType cursor = CefCursorType.POINTER;

    // While true, new paints are dropped and the last picture stays.
    private boolean frozen;

    // The picture cut into a grid, and which of its tiles were painted since last asked.
    private int tileColumns = 1, tileRows = 1;
    private long tilesPainted;

    McefBrowser(CefClient client, String url) {
        super(client, url, false, null, settings());
    }

    // ADR-0043: 30 frames a second is plenty for a desktop and halves the copying.
    private static CefBrowserSettings settings() {
        CefBrowserSettings s = new CefBrowserSettings();
        s.windowless_frame_rate = 30;
        return s;
    }

    public McefTexture texture() {
        return texture;
    }

    public void resize(int width, int height) {
        browser_rect_.setBounds(0, 0, width, height);
        wasResized(width, height);
    }

    /** Keeps the last picture on the texture whatever the page does; off again, Chromium repaints all of it. Render thread. */
    public void freeze(boolean on) {
        if (frozen == on) return;
        frozen = on;
        if (!on) invalidate();
    }

    /** While on, another page shows through this one wherever it paints {@link McefTexture#CLEAR}. Render thread. */
    public void seeThrough(boolean on) {
        texture.seeThrough(on);
        invalidate();
    }

    /** The part painted since the last call, or null. Render thread. */
    public Rectangle takeDirty() {
        Rectangle r = dirty;
        dirty = null;
        return r;
    }

    /** Whether the pointer is on this page, so its cursor is the one to show. Render thread. */
    public void pointed(boolean on) {
        if (pointed == on) return;
        pointed = on;
        if (on) setCursor(cursor);
    }

    /** Counts what gets painted in a grid of this many tiles, 64 at most. */
    public void tiles(int columns, int rows) {
        if (columns == tileColumns && rows == tileRows) return;
        tileColumns = columns;
        tileRows = rows;
        // Counted in the old grid: all of it, to be safe.
        tilesPainted = -1;
    }

    /** The tiles painted since the last call, a bit each, row by row. Render thread. */
    public long takePainted() {
        long painted = tilesPainted;
        tilesPainted = 0;
        return painted;
    }

    private void painted(Rectangle r, int width, int height) {
        dirty = dirty == null ? new Rectangle(r) : dirty.union(r);
        int left = Math.max(0, r.x) * tileColumns / width, right = (Math.min(width, r.x + r.width) - 1) * tileColumns / width;
        int top = Math.max(0, r.y) * tileRows / height, bottom = (Math.min(height, r.y + r.height) - 1) * tileRows / height;
        for (int row = top; row <= bottom; row++)
            for (int column = left; column <= right; column++) tilesPainted |= 1L << row * tileColumns + column;
    }

    // ---------- painting (render thread: Mcef.pump runs the callbacks) ----------

    @Override
    public void onPopupShow(CefBrowser browser, boolean show) {
        super.onPopupShow(browser, show);
        popupShown = show;
        if (!show) {
            popupPixels = null;
            popupRect = null;
            // Chromium repaints the page under the closed popup.
            invalidate();
        }
    }

    @Override
    public void onPopupSize(CefBrowser browser, Rectangle size) {
        super.onPopupSize(browser, size);
        popupRect = size;
        popupPixels = ByteBuffer.allocateDirect(size.width * size.height * 4);
    }

    @Override
    public void onPaint(CefBrowser browser, boolean popup, Rectangle[] dirtyRects, ByteBuffer buffer, int width, int height) {
        if (dirtyRects.length == 0) return;
        // A frozen page still gets its first picture, and one in its new size.
        if (frozen && texture.ready() && (popup || texture.width() == width && texture.height() == height)) return;
        if (!popup) {
            if (!texture.ready() || texture.width() != width || texture.height() != height) {
                texture.resize(width, height);
                texture.write(buffer, width, 0, 0, 0, 0, width, height);
                tilesPainted = -1;
                dirty = new Rectangle(0, 0, width, height);
            } else {
                for (Rectangle r : dirtyRects) {
                    texture.write(buffer, width, r.x, r.y, r.x, r.y, r.width, r.height);
                    painted(r, width, height);
                }
            }
            if (popupShown && popupPixels != null && popupRect != null)
                texture.write(popupPixels, popupRect.width, 0, 0, popupRect.x, popupRect.y, popupRect.width, popupRect.height);
        } else if (popupRect != null && popupPixels != null) {
            int bytes = Math.min(buffer.capacity(), popupPixels.capacity());
            MemoryUtil.memCopy(MemoryUtil.memAddress(buffer), MemoryUtil.memAddress(popupPixels), bytes);
            texture.write(popupPixels, popupRect.width, 0, 0, popupRect.x, popupRect.y, popupRect.width, popupRect.height);
            painted(popupRect, texture.width(), texture.height());
        }
        texture.upload();
    }

    // ---------- input ----------

    /** A key from Minecraft 26.3: an SDL scancode and SDL modifiers. */
    public void sendKeyPress(int sdlKey, int sdlModifiers) {
        sendKey(CefKeyEvent.KEY_PRESS, sdlKey, sdlModifiers);
        // The game reports no character for Enter, and without one Chromium sends no form and starts no new line.
        if (McefKeys.enter(sdlKey)) sendKeyTyped('\r', sdlModifiers);
        if (McefPlatform.getPlatform().isMacOS()) edit(getFocusedFrame(), McefKeys.macEdit(sdlKey, sdlModifiers));
    }

    private static void edit(CefFrame frame, McefKeys.Edit edit) {
        if (frame == null || edit == null) return;
        switch (edit) {
            case UNDO -> frame.undo();
            case REDO -> frame.redo();
            case CUT -> frame.cut();
            case COPY -> frame.copy();
            case PASTE -> frame.paste();
            case SELECT_ALL -> frame.selectAll();
        }
    }

    public void sendKeyRelease(int sdlKey, int sdlModifiers) {
        sendKey(CefKeyEvent.KEY_RELEASE, sdlKey, sdlModifiers);
    }

    private void sendKey(int id, int sdlKey, int sdlModifiers) {
        int key = McefKeys.key(sdlKey);
        if (key < 0) return;
        CefKeyEvent e = new CefKeyEvent(id, key, (char) key, McefKeys.modifiers(sdlModifiers));
        // On Windows the natives find the key from the hardware scancode (MapVirtualKey).
        e.scancode = McefKeys.windowsScancode(sdlKey);
        sendKeyEvent(e);
    }

    public void sendKeyTyped(int codepoint, int sdlModifiers) {
        for (char c : Character.toChars(codepoint))
            sendKeyEvent(new CefKeyEvent(CefKeyEvent.KEY_TYPE, c, c, McefKeys.modifiers(sdlModifiers)));
    }

    public void sendMouseMove(int x, int y) {
        sendMouseEvent(new CefMouseEvent(CefMouseEvent.MOUSE_MOVED, x, y, 0, 0, dragContext.getVirtualModifiers(buttons)));
        if (dragContext.isDragging()) dragTargetDragOver(new Point(x, y), 0, dragContext.getMask());
    }

    /** {@code button} as Minecraft 26.3 numbers it: left 1, middle 2, right 3. */
    public void sendMousePress(int x, int y, int button) {
        int cef = cefButton(button);
        if (cef < 0) return;
        // A navigation to another site (the sign-in redirect) drops the page's focus,
        // and an unfocused page opens no dropdowns and matches no :focus styles.
        setFocus(true);
        buttons |= mask(cef);
        sendMouseEvent(new CefMouseEvent(PRESS, x, y, 1, cef, buttons));
    }

    public void sendMouseRelease(int x, int y, int button) {
        int cef = cefButton(button);
        if (cef < 0) return;
        buttons &= ~mask(cef);
        sendMouseEvent(new CefMouseEvent(RELEASE, x, y, 1, cef, buttons));
        if (cef == 0 && dragContext.isDragging()) finishDragging(x, y);
    }

    public void sendMouseWheel(int x, int y, double amount, int modifiers) {
        if (!McefPlatform.getPlatform().isMacOS()) amount = (amount < 0 ? Math.floor(amount) : Math.ceil(amount)) * 3;
        sendMouseWheelEvent(new CefMouseWheelEvent(CefMouseWheelEvent.WHEEL_UNIT_SCROLL, x, y, amount, modifiers));
    }

    // java-cef's natives take GLFW's press and release values as the event id.
    private static final int PRESS = 1;
    private static final int RELEASE = 0;

    // Chromium: left 0, middle 1, right 2.
    private static int cefButton(int minecraftButton) {
        return switch (minecraftButton) {
            case 1 -> 0;
            case 2 -> 1;
            case 3 -> 2;
            default -> -1;
        };
    }

    private static int mask(int cefButton) {
        return switch (cefButton) {
            case 0 -> CefMouseEvent.BUTTON1_MASK;
            case 1 -> CefMouseEvent.BUTTON2_MASK;
            default -> CefMouseEvent.BUTTON3_MASK;
        };
    }

    // ---------- drag and drop (inside the page only) ----------

    @Override
    public boolean startDragging(CefBrowser browser, CefDragData dragData, int mask, int x, int y) {
        dragContext.startDragging(dragData, mask);
        dragTargetDragEnter(dragContext.getDragData(), new Point(x, y), buttons, dragContext.getMask());
        // Off-screen browsers cannot drag natively.
        return false;
    }

    @Override
    public void updateDragCursor(CefBrowser browser, int operation) {
        if (dragContext.updateCursor(operation))
            onCursorChange(this, dragContext.getVirtualCursor(dragContext.getActualCursor()));
        super.updateDragCursor(browser, operation);
    }

    private void finishDragging(int x, int y) {
        dragTargetDrop(new Point(x, y), buttons);
        dragTargetDragLeave();
        dragContext.stopDragging();
        onCursorChange(this, dragContext.getActualCursor());
    }

    // ---------- cursor and closing ----------

    @Override
    public boolean onCursorChange(CefBrowser browser, int cursorType) {
        cursorType = dragContext.getVirtualCursor(cursorType);
        cursor = CefCursorType.fromId(cursorType);
        if (pointed) setCursor(cursor);
        return super.onCursorChange(browser, cursorType);
    }

    private static void setCursor(CefCursorType type) {
        Minecraft.getInstance().getWindow().selectCursor(cursor(type));
    }

    private static CursorType cursor(CefCursorType type) {
        return switch (type) {
            case HAND -> CursorTypes.POINTING_HAND;
            case IBEAM, VERTICAL_IBEAM -> CursorTypes.IBEAM;
            case CROSS, CELL -> CursorTypes.CROSSHAIR;
            case NORTH_RESIZE, SOUTH_RESIZE, NORTH_SOUTH_RESIZE, ROW_RESIZE -> CursorTypes.RESIZE_NS;
            case EAST_RESIZE, WEST_RESIZE, EAST_WEST_RESIZE, COLUMN_RESIZE -> CursorTypes.RESIZE_EW;
            case MOVE, GRAB, GRABBING, MIDDLE_PANNING -> CursorTypes.RESIZE_ALL;
            case NOT_ALLOWED, NO_DROP -> CursorTypes.NOT_ALLOWED;
            default -> CursorTypes.ARROW;
        };
    }

    /** Closes the page and frees its texture. Render thread. */
    public void close() {
        texture.close();
        setCursor(CefCursorType.POINTER);
        super.close(true);
    }
}
