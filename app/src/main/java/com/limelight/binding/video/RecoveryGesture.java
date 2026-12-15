package com.limelight.binding.video;

/** A deliberate single-handed hold after neutral. Ignore a press carried over from play. */
final class RecoveryGesture {
    static final int CANCEL = 1, LOWER = 2;
    private static final long HOLD_NS = 650_000_000L;
    private boolean armed;
    private int pressed;
    private long since;

    int update(int mask, long now) {
        if (mask <= 0 || mask > LOWER) {
            armed = mask == 0;
            pressed = 0;
        } else if (armed) {
            if (pressed != mask) {
                pressed = mask;
                since = now;
            } else if (now - since >= HOLD_NS) {
                armed = false;
                return mask;
            }
        }
        return 0;
    }
}
