package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import java.util.Map;

/** Separate VR settings by host and application. No host credentials or connection options. */
public final class XrProfile {
    public static final String EXTRA = "xrProfile";
    private static final String ACTIVE = "profile_active";

    private XrProfile() {}

    public static String name(String host, int app) {
        if (host == null || !host.matches("[a-zA-Z0-9_-]{1,128}") || app <= 0) return null;
        return "xr_" + host + "_" + app;
    }

    static boolean isVr(String key) {
        if (PreferenceConfiguration.VR_HAND_LOCK_HINT_SEEN_PREF_STRING.equals(key)) return false;
        return PreferenceConfiguration.ENABLE_PERF_OVERLAY_STRING.equals(key)
                || key.startsWith("vr_") || key.startsWith("list_vr_")
                || key.startsWith(PreferenceConfiguration.ROOM_BRIGHTNESS_PREFIX)
                || key.startsWith(PreferenceConfiguration.ROOM_LIGHT_PREFIX)
                || key.startsWith(PreferenceConfiguration.ROOM_GLOW_PREFIX)
                || key.startsWith(PreferenceConfiguration.ROOM_SCREEN_PREFIX)
                || key.startsWith("checkbox_vr_") || key.startsWith("seekbar_vr_");
    }

    public static SharedPreferences forGame(Context context, String host, int app) {
        String name = name(host, app);
        if (name == null) return null;
        SharedPreferences profile = context.getSharedPreferences(name, Context.MODE_PRIVATE);
        return profile.getBoolean(ACTIVE, false) ? profile : null;
    }

    static void create(Context context, String name) {
        SharedPreferences target = context.getSharedPreferences(name, Context.MODE_PRIVATE);
        if (target.getBoolean(ACTIVE, false)) return;
        SharedPreferences.Editor save = target.edit().clear();
        for (Map.Entry<String, ?> entry :
                PreferenceManager.getDefaultSharedPreferences(context).getAll().entrySet()) {
            String key = entry.getKey();
            if (!isVr(key)) continue;
            Object value = entry.getValue();
            if (value instanceof Integer) save.putInt(key, (Integer)value);
            if (value instanceof Boolean) save.putBoolean(key, (Boolean)value);
            if (value instanceof String) save.putString(key, (String)value);
        }
        save.putBoolean(ACTIVE, true).apply();
    }
}
