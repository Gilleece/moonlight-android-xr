package com.limelight.preferences;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;

import com.limelight.R;
import com.limelight.binding.input.VrBindings;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.CRC32;

import static com.limelight.binding.video.XrShared.*;

/** One game's paired controllers. No device IDs, arbitrary keys or host metadata
 * in the portable format. Startup remains a normal streaming override. */
public final class PadProfile implements ControllerSettings {
    private static final String PREFIX = "MXR-PAD-1/";
    private static final int LIMIT = 160;
    private static final int[] DEFAULTS = {PAD_X, PAD_Y, PAD_A, PAD_B, PAD_LB, PAD_RB,
            PAD_LS_CLICK, PAD_RS_CLICK, PAD_TARGET_LT, PAD_TARGET_RT,
            0, 0, 0, 0, 13, 13, 100, 100, 0, 0, 1200};
    private static final String[] INPUTS = {"X", "Y", "A", "B", "LG", "RG", "L3", "R3", "LT", "RT"};
    private static final int[] OUTPUTS = {PAD_X, PAD_Y, PAD_A, PAD_B, PAD_LB, PAD_RB,
            PAD_LS_CLICK, PAD_RS_CLICK, PAD_TARGET_LT, PAD_TARGET_RT, PAD_START, PAD_BACK,
            PAD_GUIDE, PAD_UP, PAD_DOWN, PAD_LEFT, PAD_RIGHT, -1, -2, -3, 0};
    private static final String[] BUTTONS = {"X", "Y", "A", "B", "LB", "RB", "L3", "R3",
            "LT", "RT", "Start", "Back", "Guide", "↑", "↓", "←", "→"};

    private final SharedPreferences store;
    private final String key;
    private int[] values;
    private boolean dirty;

    public static PadProfile load(Context context, String host, int id) {
        if (XrProfile.name(host, id) == null) return new PadProfile(null, 0, null);
        SharedPreferences store = StreamProfile.store(context, host);
        return new PadProfile(store, id, store.getAll().get(id + ".pad"));
    }

    PadProfile(SharedPreferences store, int id, Object saved) {
        this.store = store;
        key = id + ".pad";
        values = saved instanceof String ? decode((String)saved) : null;
        if (values == null) values = DEFAULTS.clone();
    }

    public int get(int field) { return values[field]; }
    public int[] snapshot() { return values.clone(); }

    private static int[] range(int low, int high, int step) {
        int[] result = new int[(high - low) / step + 1];
        for (int i = 0; i < result.length; i++) result[i] = low + i * step;
        return result;
    }

    private static int[] options(int field) {
        switch (field) {
            case PAD_ZONE_L: case PAD_ZONE_R: return range(0, 40, 1);
            case PAD_CURVE_L: case PAD_CURVE_R: return new int[]{0, PAD_CURVE_PRECISE, PAD_CURVE_FAST};
            case PAD_THRESHOLD_L: case PAD_THRESHOLD_R: return range(5, 95, 1);
            case PAD_VIBRATION_L: case PAD_VIBRATION_R: return range(0, 100, 10);
            case PAD_GYRO: return new int[]{0, PAD_GYRO_ALWAYS, PAD_GYRO_LT};
            case PAD_MOUSE: return new int[]{0, 1, 2};
            case PAD_SPEED: return range(200, 4000, 200);
            default: return OUTPUTS;
        }
    }

    public int[] choices(int field) { return options(field).clone(); }

    private static boolean valid(int field, int value) {
        for (int candidate : options(field)) if (candidate == value) return true;
        return false;
    }

    public void set(int field, int value) {
        if (valid(field, value) && values[field] != value) {
            values[field] = value;
            dirty = true;
        }
    }

    public void reset() {
        values = DEFAULTS.clone();
        dirty = true;
    }

    public void save() {
        if (!dirty || store == null) return;
        store.edit().putString(key, Arrays.equals(values, DEFAULTS) ? null : encode(values)).apply();
        dirty = false;
    }

    // Canonical decimal fields and a checksum to catch partial copies and typos.
    static String encode(int[] values) {
        StringBuilder text = new StringBuilder(PREFIX);
        for (int value : values) text.append(value).append('/');
        CRC32 crc = new CRC32();
        crc.update(text.toString().getBytes(StandardCharsets.US_ASCII));
        return text.append(Long.toHexString(crc.getValue())).toString();
    }

    static int[] decode(String text) {
        if (text == null || text.length() > LIMIT || !text.startsWith(PREFIX)) return null;
        String[] fields = text.substring(PREFIX.length()).split("/", -1);
        if (fields.length != PAD_FIELDS + 1) return null;
        int[] values = new int[PAD_FIELDS];
        try {
            for (int i = 0; i < PAD_FIELDS; i++) {
                values[i] = Integer.parseInt(fields[i]);
                if (!valid(i, values[i])) return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return text.equals(encode(values)) ? values : null;
    }

    public boolean copy(Context context) {
        try {
            ClipboardManager clipboard = (ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) return false;
            clipboard.setPrimaryClip(ClipData.newPlainText("Moonlight XR", encode(values)));
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    // Only on explicit Import. Never resolve a URI or coerce a clipboard intent.
    public static PadProfile paste(Context context) {
        try {
            ClipboardManager clipboard = (ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() != 1) return null;
            CharSequence text = clip.getItemAt(0).getText();
            if (text == null || text.length() > LIMIT) return null;
            int[] decoded = decode(text.toString().trim());
            if (decoded == null) return null;
            PadProfile draft = new PadProfile(null, 0, null);
            draft.values = decoded;
            return draft;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    public void replace(PadProfile imported) {
        values = imported.snapshot();
        dirty = true;
    }

    public String title(Context context, int field) {
        String side = field % 2 == 0 ? "L" : "R";
        switch (field) {
            case PAD_ZONE_L: case PAD_ZONE_R: return side + " · " + context.getString(R.string.pad_zone);
            case PAD_CURVE_L: case PAD_CURVE_R: return side + " · " + context.getString(R.string.pad_curve);
            case PAD_THRESHOLD_L: case PAD_THRESHOLD_R: return side + "T · " + context.getString(R.string.pad_threshold);
            case PAD_VIBRATION_L: case PAD_VIBRATION_R: return side + " · " + context.getString(R.string.pad_rumble);
            case PAD_GYRO: return context.getString(R.string.pad_gyro);
            case PAD_MOUSE: return context.getString(R.string.pad_mouse);
            case PAD_SPEED: return context.getString(R.string.pad_speed);
            default: return INPUTS[field];
        }
    }

    public String label(Context context, int field, int value) {
        switch (field) {
            case PAD_ZONE_L: case PAD_ZONE_R:
                return value == 0 ? context.getString(R.string.profile_inherit) : value + "%";
            case PAD_CURVE_L: case PAD_CURVE_R:
                return context.getString(value == PAD_CURVE_PRECISE ? R.string.pad_precise :
                        value == PAD_CURVE_FAST ? R.string.pad_fast : R.string.pad_linear);
            case PAD_THRESHOLD_L: case PAD_THRESHOLD_R:
            case PAD_VIBRATION_L: case PAD_VIBRATION_R: return value + "%";
            case PAD_GYRO:
                return value == PAD_GYRO_LT ? "LT" : context.getString(value == 0 ?
                        R.string.vr_panel_off : R.string.vr_panel_on);
            case PAD_MOUSE:
                return value == 0 ? context.getString(R.string.vr_panel_off) : value == 1 ? "L" : "R";
            case PAD_SPEED: return value + " px/s";
            default:
                for (int i = 0; i < BUTTONS.length; i++) if (value == OUTPUTS[i]) return BUTTONS[i];
                return VrBindings.label(context, value);
        }
    }
}
