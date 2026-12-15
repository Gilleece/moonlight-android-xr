package com.limelight.binding.video;

import org.junit.Test;
import static org.junit.Assert.*;

public class RecoveryGestureTest {
    private final RecoveryGesture gesture = new RecoveryGesture();

    @Test public void aHeldTriggerCannotCancelOnDisconnectOrWake() {
        for (int mask : new int[]{1, 1, 0, 1, -1, 1, 1, 0, 3, 1, 1}) {
            assertEquals(0, gesture.update(mask, System.nanoTime()));
        }
        assertEquals(0, gesture.update(1, Long.MAX_VALUE));
    }

    @Test public void releaseAndHoldEachHandOnce() {
        for (int action : new int[]{RecoveryGesture.CANCEL, RecoveryGesture.LOWER}) {
            assertEquals(0, gesture.update(0, 0));
            assertEquals(0, gesture.update(action, 1));
            assertEquals(0, gesture.update(action, 600000000));
            assertEquals(action, gesture.update(action, 700000000));
            assertEquals(0, gesture.update(action, 1500000000));
        }
    }
}
