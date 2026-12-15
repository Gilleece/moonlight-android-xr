package com.limelight.binding.input;

import org.junit.Test;
import static org.junit.Assert.*;

public class VrBindingsTest {
    @Test public void sharedKeysReleaseOnceAndMouseButtonsCombine() {
        VrBindings mapping = new VrBindings(65, 65, -1, -2, -3, 0);
        StringBuilder events = new StringBuilder();
        VrBindings.Sink sink = (code, down) -> events.append(code).append(down ? "+" : "-");
        assertEquals(0, mapping.update(1, sink));
        assertEquals(0, mapping.update(1, sink));
        assertEquals(1, mapping.update(7, sink));
        assertEquals(7, mapping.update(62, sink));
        assertEquals("65+", events.toString());
        assertEquals(0, mapping.update(0, sink));
        assertEquals(0, mapping.update(0, sink));
        assertEquals("65+65-", events.toString());
    }

    @Test public void disabledUnlessExplicitlySelected() {
        assertEquals(-1, VrBindings.side(null));
        assertEquals(-1, VrBindings.side("off"));
        assertEquals(0, VrBindings.side("left"));
        assertEquals(1, VrBindings.side("right"));
        assertEquals(88, VrBindings.parse(null, 88));
        assertEquals(88, VrBindings.parse("-99", 88));
        assertEquals(0, VrBindings.parse("0", 88));
    }
}
