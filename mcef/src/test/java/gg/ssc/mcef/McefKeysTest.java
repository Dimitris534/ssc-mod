package gg.ssc.mcef;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McefKeysTest {
    // SDL scancodes and modifier bits.
    private static final int A = 4, C = 6, Q = 20, V = 25, X = 27, Z = 29;
    private static final int SHIFT = 0x1, CTRL = 0x40, CMD = 0x400;

    @Test
    void commandLettersAreEditsOnAMac() {
        assertEquals(McefKeys.Edit.SELECT_ALL, McefKeys.macEdit(A, CMD));
        assertEquals(McefKeys.Edit.COPY, McefKeys.macEdit(C, CMD));
        assertEquals(McefKeys.Edit.PASTE, McefKeys.macEdit(V, CMD));
        assertEquals(McefKeys.Edit.CUT, McefKeys.macEdit(X, CMD));
        assertEquals(McefKeys.Edit.UNDO, McefKeys.macEdit(Z, CMD));
        assertEquals(McefKeys.Edit.REDO, McefKeys.macEdit(Z, CMD | SHIFT));
    }

    @Test
    void otherKeysAreNotEdits() {
        assertNull(McefKeys.macEdit(C, 0));
        assertNull(McefKeys.macEdit(C, CTRL));
        assertNull(McefKeys.macEdit(C, CMD | CTRL));
        assertNull(McefKeys.macEdit(C, CMD | SHIFT));
        assertNull(McefKeys.macEdit(Q, CMD));
        assertNull(McefKeys.macEdit(-1, CMD));
    }

    @Test
    void bothEnterKeysCount() {
        assertTrue(McefKeys.enter(40));
        assertTrue(McefKeys.enter(88));
        assertFalse(McefKeys.enter(44), "space");
        assertFalse(McefKeys.enter(-1));
    }
}
