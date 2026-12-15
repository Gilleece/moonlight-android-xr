package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import static com.limelight.preferences.PreferenceConfiguration.*;

/** Edit a draft. Only changed fields replace global values on Apply. */
public final class LauncherSettings {
    private final PreferenceConfiguration original;
    public int width, height, fps, kbps;
    public FormatOption codec;
    public boolean reconnect, wake;

    public LauncherSettings(PreferenceConfiguration prefs) {
        original = prefs;
        width = prefs.width;
        height = prefs.height;
        fps = prefs.fps;
        kbps = prefs.bitrate;
        codec = prefs.videoFormat;
        reconnect = prefs.autoReconnect;
        wake = prefs.wakeOnReconnect;
    }

    public void resolution(int step) {
        int next = step(height, step, 480, 720, 1080, 1440, 2160);
        if (next != height) {
            height = next;
            width = height == 480 ? 854 : height * 16 / 9;
        }
    }

    public void rate(int direction) {
        fps = step(fps, direction, 30, 60, 72, 80, 90, 100, 120);
    }

    public void bitrate(int direction) {
        int amount = kbps < 10000 || (kbps == 10000 && direction < 0) ? 1000 : 5000;
        kbps = Math.min(150000, Math.max(1000, kbps + direction * amount));
    }

    public void format(int direction) {
        FormatOption[] options = {FormatOption.AUTO, FormatOption.FORCE_H264,
                FormatOption.FORCE_HEVC, FormatOption.FORCE_AV1};
        for (int i = 0; i < options.length; i++) {
            if (options[i] == codec) {
                codec = options[(i + direction + options.length) % options.length];
                break;
            }
        }
    }

    static int step(int value, int direction, int... options) {
        for (int i = 0; i < options.length; i++) {
            int option = options[direction > 0 ? i : options.length - i - 1];
            if (direction > 0 ? option > value : option < value) return option;
        }
        return value;
    }

    public String codecName() {
        switch (codec) {
            case FORCE_AV1: return "AV1";
            case FORCE_HEVC: return "HEVC";
            case FORCE_H264: return "H.264";
            default: return "Auto";
        }
    }

    public void apply(Context context) {
        SharedPreferences.Editor edit = PreferenceManager.getDefaultSharedPreferences(context).edit();
        if (width != original.width || height != original.height) {
            edit.putString(RESOLUTION_PREF_STRING, width + "x" + height);
        }
        if (fps != original.fps) edit.putString(FPS_PREF_STRING, Integer.toString(fps));
        // A missing bitrate normally derives from resolution and FPS. Save
        // the displayed rate when either changes so the launch matches it.
        if (kbps != original.bitrate || width != original.width || height != original.height || fps != original.fps) {
            edit.putInt(BITRATE_PREF_STRING, kbps);
        }
        if (codec != original.videoFormat) {
            edit.putString(VIDEO_FORMAT_PREF_STRING, codec == FormatOption.FORCE_H264 ? "neverh265"
                    : codec == FormatOption.FORCE_HEVC ? "forceh265"
                    : codec == FormatOption.FORCE_AV1 ? "forceav1" : "auto");
        }
        if (reconnect != original.autoReconnect) {
            edit.putBoolean("checkbox_auto_reconnect", reconnect);
        }
        if (wake != original.wakeOnReconnect) {
            edit.putBoolean("checkbox_reconnect_wake", wake);
        }
        edit.apply();
    }
}
