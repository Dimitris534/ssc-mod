/*
 * Added by SSC (2026) to SSC's MCEF fork, LGPL-2.1 like the rest of it.
 *
 * Minecraft 26.3 replaced GLFW with SDL, so LWJGL's GLFW class is no longer on
 * the classpath. java-cef's natives (CinemaMod builds) look this class up by
 * name and read the constants below for every mouse and key event; without it
 * they drop the event. This class holds only those constants, with GLFW's own
 * values. It has no methods and opens no window.
 */
package org.lwjgl.glfw;

public final class GLFW {
    private GLFW() {}

    public static final int GLFW_RELEASE = 0;
    public static final int GLFW_PRESS = 1;
    public static final int GLFW_REPEAT = 2;

    public static final int GLFW_MOUSE_BUTTON_1 = 0;
    public static final int GLFW_MOUSE_BUTTON_2 = 1;
    public static final int GLFW_MOUSE_BUTTON_3 = 2;

    public static final int GLFW_MOD_SHIFT = 0x1;
    public static final int GLFW_MOD_CONTROL = 0x2;
    public static final int GLFW_MOD_ALT = 0x4;
    public static final int GLFW_MOD_SUPER = 0x8;

    public static final int GLFW_KEY_ESCAPE = 256;
    public static final int GLFW_KEY_ENTER = 257;
    public static final int GLFW_KEY_TAB = 258;
    public static final int GLFW_KEY_BACKSPACE = 259;
    public static final int GLFW_KEY_INSERT = 260;
    public static final int GLFW_KEY_DELETE = 261;
    public static final int GLFW_KEY_RIGHT = 262;
    public static final int GLFW_KEY_LEFT = 263;
    public static final int GLFW_KEY_DOWN = 264;
    public static final int GLFW_KEY_UP = 265;
    public static final int GLFW_KEY_PAGE_UP = 266;
    public static final int GLFW_KEY_PAGE_DOWN = 267;
    public static final int GLFW_KEY_HOME = 268;
    public static final int GLFW_KEY_END = 269;
    public static final int GLFW_KEY_CAPS_LOCK = 280;
    public static final int GLFW_KEY_SCROLL_LOCK = 281;
    public static final int GLFW_KEY_NUM_LOCK = 282;
    public static final int GLFW_KEY_PRINT_SCREEN = 283;
    public static final int GLFW_KEY_PAUSE = 284;
    public static final int GLFW_KEY_KP_2 = 322;
    public static final int GLFW_KEY_KP_4 = 324;
    public static final int GLFW_KEY_KP_6 = 326;
    public static final int GLFW_KEY_KP_8 = 328;
    public static final int GLFW_KEY_KP_ENTER = 335;
    public static final int GLFW_KEY_LEFT_CONTROL = 341;
    public static final int GLFW_KEY_RIGHT_CONTROL = 345;
}
