package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;

import static com.limelight.binding.video.XrShared.*;

/** Geometry belongs to the PC. Only the choice of layout follows the host app ID. */
public final class DesktopLayouts {
    private final SharedPreferences store;
    private final String choice;

    static String name(String uuid) {
        return uuid != null && uuid.matches("[a-zA-Z0-9_-]{1,128}") ? "xr_desktops_" + uuid : null;
    }

    private static SharedPreferences data(Context context, String uuid) {
        String name = name(uuid);
        return name == null ? null : context.getSharedPreferences(name, Context.MODE_PRIVATE);
    }

    public static void remove(Context context, String uuid) {
        SharedPreferences prefs = data(context, uuid);
        if (prefs != null) prefs.edit().clear().apply();
    }

    public DesktopLayouts(Context context, String uuid, int appId) {
        this(appId == 0 ? null : data(context, uuid), appId);
    }

    DesktopLayouts(SharedPreferences prefs, int appId) {
        store = prefs;
        choice = "app_" + appId;
    }

    private int read(String key, int fallback) {
        if (store == null) return fallback;
        try {
            return store.getInt(key, fallback);
        } catch (ClassCastException invalid) {
            return fallback;
        }
    }

    public int selected() {
        int slot = read(choice, 0);
        return slot >= 1 && slot <= DESKTOP_SLOTS ? slot : 0;
    }

    public int work() { return read("work", 1) == 2 ? 2 : 1; }
    public int gaming() { return read("gaming", 4) == 3 ? 3 : 4; }

    public void select(int slot) {
        save(slot, null);
    }

    public void save(int slot, float[] input) {
        if (store == null || slot < 0 || slot > DESKTOP_SLOTS) return;
        SharedPreferences.Editor edit = store.edit().putInt(choice, slot);
        if (slot > 0) {
            edit.putInt(slot <= 2 ? "work" : "gaming", slot);
            if (input != null) {
                StringBuilder value = new StringBuilder();
                for (int i = 0; i < DESKTOP_VALUES; i++) {
                    if (i > 0) value.append(',');
                    value.append(input[IN_DESKTOP_POSES + i]);
                }
                edit.putString("v1_" + slot, value.toString());
            }
        }
        edit.apply();
    }

    // Zero width requests the built-in placement. The native loader also
    // checks the pose, quaternion, size and curve of each screen separately.
    public float[] restore() {
        float[] values = new float[DESKTOP_SLOTS * DESKTOP_VALUES];
        if (store == null) return values;
        for (int i = 0; i < DESKTOP_SLOTS; i++) {
            try {
                String raw = store.getString("v1_" + (i + 1), "");
                if (raw == null || raw.length() > 2048) continue;
                String[] parts = raw.split(",", -1);
                if (parts.length != DESKTOP_VALUES) continue;
                float[] parsed = new float[DESKTOP_VALUES];
                for (int j = 0; j < parsed.length; j++) {
                    parsed[j] = Float.parseFloat(parts[j]);
                    if (Float.isInfinite(parsed[j]) || Float.isNaN(parsed[j])) throw new NumberFormatException();
                }
                System.arraycopy(parsed, 0, values, i * DESKTOP_VALUES, DESKTOP_VALUES);
            } catch (NumberFormatException | ClassCastException ignored) {
                // A damaged slot cannot prevent the others loading.
            }
        }
        return values;
    }
}
