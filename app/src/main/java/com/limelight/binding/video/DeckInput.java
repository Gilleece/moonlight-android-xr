package com.limelight.binding.video;

import com.limelight.binding.input.VrBindings;
import com.limelight.preferences.DeckProfile.Tile;

/** One XR input owner at a time. Use the keyboard's modifier order and
 * binding ledger so Game can also release the chord while frames are asleep. */
final class DeckInput {
    interface Sink extends VrBindings.Sink {
        void onVrModifiers(int modifiers);
    }

    private Tile held;

    void update(Sink sink, Tile hold, Tile tap) {
        if (held != hold) {
            if (held != null) release(sink, held);
            held = hold;
            if (held != null) press(sink, held);
        }
        if (held == null && tap != null && !tap.hold) {
            press(sink, tap);
            release(sink, tap);
        }
    }

    private static void press(Sink sink, Tile t) {
        if (t.mods != 0) sink.onVrModifiers(t.mods);
        if (t.key != 0) sink.onVrBinding(t.key, true);
    }

    private static void release(Sink sink, Tile t) {
        if (t.key != 0) sink.onVrBinding(t.key, false);
        if (t.mods != 0) sink.onVrModifiers(0);
    }
}
