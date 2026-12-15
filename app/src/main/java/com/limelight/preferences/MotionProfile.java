package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;

import com.limelight.R;
import com.limelight.binding.input.VrBindings;

import java.util.Arrays;

import static com.limelight.binding.video.XrShared.MOTION_ACCEL_MAX;
import static com.limelight.binding.video.XrShared.MOTION_GAIN_MAX;

/** A game's controller calibration stays with it through streaming templates,
 * duplication and VR snapshot changes. Only explicit edits write to disk. */
public final class MotionProfile implements ControllerSettings {
    public static final int HAND = 0, X = 1, Y = 2, ACCEL = 3, PRECISION = 4, DEAD = 5, FIRST_BUTTON = 6;
    private static final int SLOW = -4, CLUTCH = -5, SLOW_RIGHT = -6;
    private static final int[] DEFAULTS = {1, 10, 10, 0, 40, 1,
            -1, CLUTCH, 32, 'R', -2, SLOW, 'E', 27, 'W', 'S', 'A', 'D'};
    private static final int[] MIN = {0, 1, 1, 0, 10, 0};
    private static final int[] MAX = {1, MOTION_GAIN_MAX, MOTION_GAIN_MAX, MOTION_ACCEL_MAX, 100, 10};
    private static final int[] STEP = {1, 1, 1, 10, 5, 1};
    private static final int[] ACTIONS;
    static {
        int[] keys = VrBindings.choices();
        ACTIONS = new int[keys.length + 3];
        ACTIONS[0] = SLOW;
        ACTIONS[1] = CLUTCH;
        ACTIONS[2] = SLOW_RIGHT;
        System.arraycopy(keys, 0, ACTIONS, 3, keys.length);
    }

    private final SharedPreferences store;
    private final String key;
    private final int[] values = DEFAULTS.clone();
    private boolean dirty;

    public static MotionProfile load(Context context, String host, int id) {
        if (XrProfile.name(host, id) == null) return new MotionProfile(null, 0, null);
        SharedPreferences store = StreamProfile.store(context, host);
        return new MotionProfile(store, id, store.getAll().get(id + ".motion"));
    }

    MotionProfile(SharedPreferences store, int id, Object saved) {
        this.store = store;
        key = id + ".motion";
        if (!(saved instanceof String) || ((String)saved).length() > 128) return;
        String[] parts = ((String)saved).split(",", -1);
        if (parts.length != values.length) return;
        for (int i = 0; i < parts.length; i++) {
            try {
                int n = Integer.parseInt(parts[i]);
                if (valid(i, n)) values[i] = n;
            } catch (NumberFormatException ignored) {}
        }
    }

    public int count() { return values.length; }
    public int get(int field) { return values[field]; }

    private static boolean valid(int field, int value) {
        if (field < FIRST_BUTTON) return value >= MIN[field] && value <= MAX[field]
                && (value - MIN[field]) % STEP[field] == 0;
        for (int action : ACTIONS) if (action == value) return true;
        return false;
    }

    public int[] choices(int field) {
        if (field >= FIRST_BUTTON) return ACTIONS.clone();
        int[] options = new int[1 + (MAX[field] - MIN[field]) / STEP[field]];
        for (int i = 0; i < options.length; i++) options[i] = MIN[field] + STEP[field] * i;
        return options;
    }

    public void set(int field, int value) {
        if (valid(field, value) && values[field] != value) {
            values[field] = value;
            dirty = true;
        }
    }

    public void reset() {
        System.arraycopy(DEFAULTS, 0, values, 0, values.length);
        dirty = true;
    }

    void importSecondary(SharedPreferences prefs) {
        VrBindings source = new VrBindings(prefs);
        // The off-hand stick click stays reserved for returning to the pointer.
        int[] slots = {6, 7, 4, -1, 8, 9, 10, 11};
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] >= 0) set(FIRST_BUTTON + slots[i], source.code(i));
        }
    }

    String encode() {
        if (Arrays.equals(values, DEFAULTS)) return null;
        StringBuilder out = new StringBuilder();
        for (int value : values) {
            if (out.length() > 0) out.append(',');
            out.append(value);
        }
        return out.toString();
    }

    public void save() {
        if (!dirty || store == null) return;
        store.edit().putString(key, encode()).apply();
        dirty = false;
    }

    public VrBindings bindings() {
        int[] codes = Arrays.copyOfRange(values, FIRST_BUTTON, values.length);
        for (int i = 0; i < codes.length; i++) {
            if (codes[i] == SLOW_RIGHT) codes[i] = -2;
            else if (codes[i] < -3) codes[i] = 0;
        }
        return new VrBindings(codes);
    }

    public int mask(boolean clutch) {
        int mask = 0;
        for (int i = FIRST_BUTTON; i < values.length; i++) {
            int v = values[i];
            if (clutch ? v == CLUTCH : v == SLOW || v == SLOW_RIGHT) mask |= 1 << (i - FIRST_BUTTON);
        }
        return mask;
    }

    public String title(Context context, int field) {
        switch (field) {
            case HAND: return context.getString(R.string.motion_hand);
            case X: case Y: return context.getString(R.string.vr_panel_aim_sensitivity) + (field == X ? " X" : " Y");
            case ACCEL: return context.getString(R.string.motion_acceleration);
            case PRECISION: return context.getString(R.string.motion_precision);
            case DEAD: return context.getString(R.string.vr_panel_aim_dead_zone);
            default:
                int slot = field - FIRST_BUTTON;
                boolean right = (slot < 4) == (values[HAND] == 1);
                if (slot >= 8) return (right ? "R " : "L ") + VrBindings.CONTROLS[slot - 4];
                switch (slot % 4) {
                    case 0: return right ? "RT" : "LT";
                    case 1: return right ? "RG" : "LG";
                    case 2: return right ? "A" : "X";
                    default: return right ? "B" : "Y";
                }
        }
    }

    public String label(Context context, int field, int value) {
        switch (field) {
            case HAND: return value == 1 ? "R · A / B" : "L · X / Y";
            case X: case Y: return value + " px/°";
            case ACCEL: case PRECISION: return value + "%";
            case DEAD: return value + " °/s";
            default:
                if (value == CLUTCH) return context.getString(R.string.motion_clutch);
                if (value == SLOW || value == SLOW_RIGHT) return context.getString(R.string.motion_precision)
                        + (value == SLOW_RIGHT ? " + Mouse 2" : "");
                return VrBindings.label(context, value);
        }
    }
}
