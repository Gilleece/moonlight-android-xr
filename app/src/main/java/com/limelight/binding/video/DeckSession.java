package com.limelight.binding.video;

import android.content.Context;

import com.limelight.preferences.DeckProfile;
import com.limelight.preferences.DeckProfile.Tile;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import static com.limelight.binding.video.XrShared.*;

/** Native retires the old hit map on every edit. Only publish bindings from
 * the exact sheet accepted by the renderer. No host events on the painter. */
final class DeckSession {
    private static final Executor PAINTER = Executors.newSingleThreadExecutor(
            task -> new Thread(task, "Video - XR shortcuts"));

    private final Context context;
    private final DeckProfile profile;
    private final String layout;
    private DeckPanel panel;
    private volatile int ready;
    private volatile int serial;
    private volatile boolean failed;
    private boolean visible;
    private final Tile[] live = new Tile[DECK_SLOTS];

    DeckSession(Context context, DeckProfile profile, String layout) {
        this.context = context;
        this.profile = profile;
        this.layout = layout;
    }

    Tile shortcut(int id, boolean hold) {
        Tile tile = id > 0 && id <= live.length ? live[id - 1] : null;
        return tile != null && tile.hold == hold ? tile : null;
    }

    DeckPanel frame(int event) {
        boolean open = event > 0;
        int action = event - 1;
        if (visible != open || action > DECK_SLOTS) {
            visible = open;
            int ticket = ++serial;
            ready = 0;
            failed = false;
            java.util.Arrays.fill(live, null);
            if (open) PAINTER.execute(() -> {
                try {
                    if (panel == null) panel = new DeckPanel(context, profile, layout);
                    // Complete explicit saves in order even if the user
                    // closed the sheet as the worker was being scheduled.
                    panel.act(action);
                    if (ticket != serial) return;
                    panel.draw();
                    ready = ticket;
                } catch (RuntimeException | OutOfMemoryError e) {
                    if (ticket == serial) failed = true;
                }
            });
        }
        return open && ready == serial ? panel : null;
    }

    boolean failed() { return visible && failed; }

    void uploaded(DeckPanel result) {
        ready = 0;
        System.arraycopy(result.live, 0, live, 0, live.length);
    }
}
