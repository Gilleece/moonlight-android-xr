package com.limelight.binding.input;

import android.content.Context;
import android.content.SharedPreferences;

import com.limelight.R;

/** The secondary controller in pointer mode. Positive codes are virtual keys,
 * negative codes are mouse buttons, and zero leaves a button unused. */
public final class VrBindings {
    public static final String SIDE = "vr_binding_side";
    public static final String PREFIX = "vr_binding_";
    public static final String[] CONTROLS = {"X / A", "Y / B", "LT / RT", "LS / RS",
            "↑", "↓", "←", "→"};
    public static final int[] DEFAULTS = {'X', 'Y', 'Z', 'C', 38, 40, 37, 39};

    public interface Sink {
        void onVrBinding(int key, boolean down);
    }

    private final int[] codes;
    private int previous;

    public VrBindings(SharedPreferences prefs) {
        codes = new int[DEFAULTS.length];
        for (int i = 0; i < codes.length; i++) {
            codes[i] = parse(prefs.getString(PREFIX + i, null), DEFAULTS[i]);
        }
    }

    public VrBindings(int... keys) {
        codes = keys.clone();
    }

    public int code(int index) {
        return codes[index];
    }

    private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final int[] SPECIAL = {0, -1, -2, -3, 27, 9, 13, 32, 38, 40, 37, 39, 16, 162, 164};

    public static int[] choices() {
        int[] keys = new int[SPECIAL.length + LETTERS.length() + 12];
        System.arraycopy(SPECIAL, 0, keys, 0, SPECIAL.length);
        int next = SPECIAL.length;
        for (int i = 0; i < LETTERS.length(); i++) keys[next++] = LETTERS.charAt(i);
        for (int i = 0; i < 12; i++) keys[next++] = 112 + i;
        return keys;
    }

    public static String label(Context context, int code) {
        switch (code) {
            case 0: return context.getString(R.string.vr_panel_off);
            case -1: case -2: case -3: return "Mouse " + -code;
            case 27: return "Esc";
            case 9: return "Tab";
            case 13: return context.getString(R.string.vr_key_enter);
            case 32: return context.getString(R.string.vr_key_space);
            case 38: return "↑";
            case 40: return "↓";
            case 37: return "←";
            case 39: return "→";
            case 16: return "Shift";
            case 162: return "Ctrl";
            case 164: return "Alt";
            default: return code >= 112 ? "F" + (code - 111) : Character.toString((char)code);
        }
    }

    public static int side(String value) {
        return "left".equals(value) ? 0 : "right".equals(value) ? 1 : -1;
    }

    static int parse(String value, int fallback) {
        try {
            int code = Integer.parseInt(value);
            return code >= -3 && code <= 255 ? code : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private boolean active(int mask, int code) {
        for (int i = 0; i < codes.length; i++) {
            if ((mask & (1 << i)) != 0 && codes[i] == code) return true;
        }
        return false;
    }

    // A second button for the same key must not release it early. Merge mouse
    // buttons before the normal pointer dispatch for the same reason.
    public int update(int mask, Sink sink) {
        int mouse = 0;
        for (int i = 0; i < codes.length; i++) {
            int code = codes[i];
            if (code < 0 && (mask & (1 << i)) != 0) mouse |= 1 << (-code - 1);
            if (code <= 0 || mask == previous) continue;
            boolean first = true;
            for (int j = 0; j < i; j++) {
                if (codes[j] == code) first = false;
            }
            if (first && active(mask, code) != active(previous, code)) {
                sink.onVrBinding(code, active(mask, code));
            }
        }
        previous = mask;
        return mouse;
    }
}
