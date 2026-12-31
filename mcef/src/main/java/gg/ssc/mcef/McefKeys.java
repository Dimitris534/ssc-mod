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
 * Added by SSC (2026). Minecraft 26.3 reads input through SDL: keys arrive as
 * SDL scancodes with SDL modifier bits. CinemaMod's java-cef natives expect
 * GLFW key codes and GLFW modifier bits, so keys are translated here.
 */
package gg.ssc.mcef;

/** SDL scancodes and modifiers (Minecraft 26.3) to GLFW ones (java-cef). */
public final class McefKeys {
    private McefKeys() {}

    private static final int[] GLFW = new int[232];

    static {
        java.util.Arrays.fill(GLFW, -1);
        for (int i = 0; i < 26; i++) GLFW[4 + i] = 65 + i;      // A to Z
        for (int i = 0; i < 9; i++) GLFW[30 + i] = 49 + i;      // 1 to 9
        GLFW[39] = 48;                                         // 0
        int[][] pairs = {
                {40, 257}, {41, 256}, {42, 259}, {43, 258}, {44, 32},     // enter, escape, backspace, tab, space
                {45, 45}, {46, 61}, {47, 91}, {48, 93}, {49, 92},         // - = [ ] \
                {51, 59}, {52, 39}, {53, 96}, {54, 44}, {55, 46}, {56, 47}, // ; ' ` , . /
                {57, 280}, {70, 283}, {71, 281}, {72, 284},               // caps, print, scroll, pause
                {73, 260}, {74, 268}, {75, 266}, {76, 261}, {77, 269}, {78, 267}, // insert, home, pgup, delete, end, pgdn
                {79, 262}, {80, 263}, {81, 264}, {82, 265},               // right, left, down, up
                {83, 282}, {84, 331}, {85, 332}, {86, 333}, {87, 334}, {88, 335}, // numlock, kp / * - + enter
                {98, 320}, {99, 330},                                     // kp 0, kp .
                {224, 341}, {225, 340}, {226, 342}, {227, 343},           // left ctrl, shift, alt, super
                {228, 345}, {229, 344}, {230, 346}, {231, 347},           // right ctrl, shift, alt, super
        };
        for (int[] p : pairs) GLFW[p[0]] = p[1];
        for (int i = 0; i < 12; i++) GLFW[58 + i] = 290 + i;    // F1 to F12
        for (int i = 0; i < 9; i++) GLFW[89 + i] = 321 + i;     // kp 1 to 9
    }

    // Windows keyboard scancodes (set 1, without the 0xE0 prefix of extended keys).
    // java-cef's natives on Windows find the key with MapVirtualKey(scancode), so a
    // key press without one reaches Chromium as no key at all.
    private static final int[] WIN = new int[232];

    static {
        int[] letters = {0x1E, 0x30, 0x2E, 0x20, 0x12, 0x21, 0x22, 0x23, 0x17, 0x24, 0x25, 0x26, 0x32,
                0x31, 0x18, 0x19, 0x10, 0x13, 0x1F, 0x14, 0x16, 0x2F, 0x11, 0x2D, 0x15, 0x2C};
        for (int i = 0; i < 26; i++) WIN[4 + i] = letters[i];      // A to Z
        for (int i = 0; i < 9; i++) WIN[30 + i] = 0x02 + i;       // 1 to 9
        WIN[39] = 0x0B;                                         // 0
        int[][] pairs = {
                {40, 0x1C}, {41, 0x01}, {42, 0x0E}, {43, 0x0F}, {44, 0x39},       // enter, escape, backspace, tab, space
                {45, 0x0C}, {46, 0x0D}, {47, 0x1A}, {48, 0x1B}, {49, 0x2B},       // - = [ ] \
                {51, 0x27}, {52, 0x28}, {53, 0x29}, {54, 0x33}, {55, 0x34}, {56, 0x35}, // ; ' ` , . /
                {57, 0x3A}, {68, 0x57}, {69, 0x58}, {70, 0x37}, {71, 0x46}, {72, 0x45}, // caps, F11, F12, print, scroll, pause
                {73, 0x52}, {74, 0x47}, {75, 0x49}, {76, 0x53}, {77, 0x4F}, {78, 0x51}, // insert, home, pgup, delete, end, pgdn
                {79, 0x4D}, {80, 0x4B}, {81, 0x50}, {82, 0x48},                   // right, left, down, up
                {83, 0x45}, {84, 0x35}, {85, 0x37}, {86, 0x4A}, {87, 0x4E}, {88, 0x1C}, // numlock, kp / * - + enter
                {89, 0x4F}, {90, 0x50}, {91, 0x51}, {92, 0x4B}, {93, 0x4C}, {94, 0x4D}, // kp 1 to 6
                {95, 0x47}, {96, 0x48}, {97, 0x49}, {98, 0x52}, {99, 0x53},       // kp 7, 8, 9, 0, .
                {224, 0x1D}, {225, 0x2A}, {226, 0x38}, {227, 0x5B},               // left ctrl, shift, alt, super
                {228, 0x1D}, {229, 0x36}, {230, 0x38}, {231, 0x5C},               // right ctrl, shift, alt, super
        };
        for (int[] p : pairs) WIN[p[0]] = p[1];
        for (int i = 0; i < 10; i++) WIN[58 + i] = 0x3B + i;     // F1 to F10
    }

    /** The Windows scancode for an SDL scancode, or 0 when there is none. */
    public static int windowsScancode(int sdlScancode) {
        return sdlScancode >= 0 && sdlScancode < WIN.length ? WIN[sdlScancode] : 0;
    }

    /** The GLFW key for an SDL scancode, or -1 when there is none. */
    public static int key(int sdlScancode) {
        return sdlScancode >= 0 && sdlScancode < GLFW.length ? GLFW[sdlScancode] : -1;
    }

    /** Enter, on the main keys or the number pad. */
    static boolean enter(int sdlScancode) {
        return key(sdlScancode) == 257 || key(sdlScancode) == 335;
    }

    /** What Command and a letter do on a Mac. */
    public enum Edit { UNDO, REDO, CUT, COPY, PASTE, SELECT_ALL }

    /**
     * The edit a Mac key press asks for, or null. Mac apps get these from their Edit
     * menu, which the game does not have, so Chromium never does them by itself.
     */
    public static Edit macEdit(int sdlScancode, int sdlModifiers) {
        int m = modifiers(sdlModifiers);
        if (m == (8 | 1)) return key(sdlScancode) == 'Z' ? Edit.REDO : null;
        if (m != 8) return null;
        return switch (key(sdlScancode)) {
            case 'Z' -> Edit.UNDO;
            case 'X' -> Edit.CUT;
            case 'C' -> Edit.COPY;
            case 'V' -> Edit.PASTE;
            case 'A' -> Edit.SELECT_ALL;
            default -> null;
        };
    }

    /** SDL modifier bits to GLFW's: shift 1, control 2, alt 4, super 8. */
    public static int modifiers(int sdl) {
        int m = 0;
        if ((sdl & 0x0003) != 0) m |= 1;
        if ((sdl & 0x00C0) != 0) m |= 2;
        if ((sdl & 0x0300) != 0) m |= 4;
        if ((sdl & 0x0C00) != 0) m |= 8;
        return m;
    }
}
