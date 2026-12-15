package com.limelight.preferences;

import android.content.Context;

/** Shared choice pickers for a game's controller modes. */
public interface ControllerSettings {
    int get(int field);
    void set(int field, int value);
    int[] choices(int field);
    String title(Context context, int field);
    String label(Context context, int field, int value);
    void save();
}
