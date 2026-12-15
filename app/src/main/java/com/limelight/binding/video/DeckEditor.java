package com.limelight.binding.video;

import com.limelight.preferences.DeckProfile;
import com.limelight.preferences.DeckProfile.Tile;

import static com.limelight.binding.video.XrShared.*;

/** Local-only actions. Editor buttons never share an ID with a host shortcut. */
final class DeckEditor {
    static final int PLAY = 0, EDIT = 12, BUTTON = 13, LABEL = 14, KEY = 15,
            RESET = 16, CONFIRM = 17, BACK = 18, SAVE = 19, CLEAR = 20,
            TAP = 21, HOLD = 22, SHIFT = 23, DELETE = 24, DONE = 25,
            PAGE = 30, MOUNT = 33, SLOT = 40, MOD = 50, ICON = 60,
            CHARACTER = 100, VK = 200;
    static final int[] MODS = {KB_MOD_CTRL, KB_MOD_ALT, KB_MOD_SHIFT, KB_MOD_WIN};
    final DeckProfile profile;
    private final String layout;
    int mode, slot, icon, key, mods;
    boolean hold, upper, fallback;
    String label;

    DeckEditor(DeckProfile profile, String layout) {
        this.profile = profile;
        this.layout = layout;
    }

    boolean kana() { return "ja".equals(layout); }

    String letters() {
        return "1234567890" + KeyboardLayout.letters(layout, upper) + "-+";
    }

    int mount() { return mode == PLAY && !fallback ? profile.mount() : 0; }

    void act(int action) {
        if (action == 0) {
            mode = PLAY;
            fallback = false;
            return;
        }
        if (action == DECK_FALLBACK) {
            fallback = true;
            return;
        }
        if (mode == PLAY || mode == EDIT) {
            if (action >= PAGE && action < PAGE + DeckProfile.PAGES) {
                profile.select(action - PAGE, profile.mount());
            } else if (action == EDIT) mode = mode == PLAY ? EDIT : PLAY;
            else if (mode == PLAY && action >= MOUNT && action < MOUNT + 3) {
                fallback = false;
                profile.select(profile.page(), action - MOUNT);
            } else if (mode == EDIT && action == RESET) mode = RESET;
            else if (action >= SLOT && action < SLOT + DECK_SLOTS) {
                slot = action - SLOT;
                Tile t = profile.tile(slot);
                label = t == null ? "" : t.label;
                key = t == null ? 0 : t.key;
                mods = t == null ? 0 : t.mods;
                icon = t == null ? 0 : t.icon;
                hold = t != null && t.hold;
                mode = BUTTON;
            }
        } else if (mode == RESET) {
            if (action == CONFIRM) {
                profile.reset();
                fallback = false;
            }
            mode = EDIT;
        } else if (mode == BUTTON) {
            if (action == LABEL || action == KEY) {
                mode = action;
                upper = !kana() && label.isEmpty();
            } else if (action == SAVE && (key | mods) != 0) {
                profile.put(slot, new Tile(label, icon, key, mods, hold));
                mode = EDIT;
            } else if (action == BACK) mode = EDIT;
            else if (action == CLEAR) {
                label = "";
                icon = key = mods = 0;
                hold = false;
            } else if (action == DONE && (key | mods) == 0) {
                profile.put(slot, null);
                mode = EDIT;
            } else if (action == TAP || action == HOLD) hold = action == HOLD;
            else if (action >= MOD && action < MOD + MODS.length) mods ^= MODS[action - MOD];
            else if (action >= ICON && action < ICON + DeckProfile.ICONS) icon = action - ICON;
        } else if (mode == KEY) {
            if (action >= VK && DeckProfile.validKey(action - VK)) {
                key = action - VK;
                mode = BUTTON;
            } else if (action == BACK) mode = BUTTON;
        } else if (mode == LABEL) {
            if (action == SHIFT) upper = !upper;
            else if (action == DELETE && !label.isEmpty()) label = label.substring(0, label.length() - 1);
            else if (action == CLEAR) label = "";
            else if (action == BACK) mode = BUTTON;
            else if (action >= CHARACTER && action <= CHARACTER + letters().length()
                    && label.length() < DeckProfile.LABEL_MAX) {
                label += (letters() + " ").charAt(action - CHARACTER);
                if (!kana()) upper = false;
            }
        }
    }
}
