package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.CheckBoxPreference;
import android.preference.EditTextPreference;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.widget.Toast;

import com.limelight.R;

/** Session options used by both the global settings and the game profile. */
public final class XrOptions {
    private final Context context;
    private final PreferenceScreen options;

    private XrOptions(PreferenceFragment fragment) {
        context = fragment.getActivity();
        options = fragment.getPreferenceManager().createPreferenceScreen(context);
        options.setTitle(R.string.xr_options);
        options.setSummary(R.string.xr_options_hint);
        ((PreferenceCategory)fragment.findPreference("category_vr_settings")).addPreference(options);
    }

    static void add(PreferenceFragment fragment) {
        new XrOptions(fragment).populate(fragment);
    }

    private ListPreference choice(PreferenceScreen group, String key, int title,
                                  String[] names, String[] values, String initial) {
        ListPreference pref = new ListPreference(context);
        pref.setTitle(title);
        pref.setKey("vr_" + key);
        pref.setEntries(names);
        pref.setEntryValues(values);
        pref.setDefaultValue(initial);
        pref.setSummary("%s");
        group.addPreference(pref);
        return pref;
    }

    private CheckBoxPreference toggle(String key, int title, int hint, boolean initial) {
        CheckBoxPreference pref = new CheckBoxPreference(context);
        pref.setKey("vr_" + key);
        pref.setTitle(title);
        pref.setSummary(hint);
        pref.setDefaultValue(initial);
        options.addPreference(pref);
        return pref;
    }

    private void populate(PreferenceFragment fragment) {
        String[] widths = {"2 m", "3 m", "5 m"};
        ListPreference size = choice(options, "size_preset", R.string.xr_size, widths,
                new String[]{"20","30","50"}, "30");
        size.setSummary(R.string.xr_size_hint);
        size.setOnPreferenceChangeListener((p, value) -> {
            p.getSharedPreferences().edit().putInt("seekbar_vr_screen_size", Integer.parseInt((String)value))
                    .remove(PreferenceConfiguration.VR_SCREEN_POSE_PREF_STRING).apply();
            return true;
        });
        String[] ratios = {context.getString(R.string.xr_auto), "4:3", "16:9", "16:10", "21:9", "32:9"};
        choice(options, "aspect", R.string.xr_aspect, ratios,
                new String[]{"", "4:3", "16:9", "16:10", "21:9", "32:9"}, "");
        EditTextPreference custom = new EditTextPreference(context);
        custom.setKey("vr_custom_aspect");
        custom.setTitle(R.string.xr_custom_aspect);
        custom.setSummary(R.string.xr_aspect_hint);
        custom.setDialogMessage(R.string.xr_aspect_hint);
        custom.setOnPreferenceChangeListener((p,value) -> {
            if (value.toString().trim().isEmpty() || aspect(value.toString()) > 0) return true;
            Toast.makeText(context, R.string.xr_aspect_hint, Toast.LENGTH_LONG).show();
            return false;
        });
        options.addPreference(custom);
        PreferenceScreen crop = fragment.getPreferenceManager().createPreferenceScreen(context);
        crop.setTitle(R.string.xr_crop);
        options.addPreference(crop);
        String[] percents = new String[41], numbers = new String[41];
        for (int i = 0; i <= 40; i++) {
            numbers[i] = Integer.toString(i);
            percents[i] = i + "%";
        }
        choice(crop, "crop_left", R.string.xr_left, percents, numbers, "0");
        choice(crop, "crop_right", R.string.xr_right, percents, numbers, "0");
        choice(crop, "crop_top", R.string.xr_top, percents, numbers, "0");
        choice(crop, "crop_bottom", R.string.xr_bottom, percents, numbers, "0");
        choice(options, "corner", R.string.xr_radius, new String[]{"0%", "2%", "5%", "10%"},
                new String[]{"0","2","5","10"}, "0");
        toggle("edgeless", R.string.xr_edge, R.string.xr_edge_hint, false);
        toggle("green", R.string.xr_green, R.string.xr_green_hint, false);
        toggle("smooth_glow", R.string.xr_glow, R.string.xr_glow_hint, false);
        choice(options, "opacity", R.string.xr_opacity, new String[]{"100%", "85%", "70%", "55%"},
                new String[]{"100", "85", "70", "55"}, "100");
        ListPreference layout = choice(options, "layout", R.string.xr_layout,
                new String[]{"QWERTY", "AZERTY", "QWERTZ", "日本語 · かな", "한국어", "Русский", "Українська"},
                new String[]{"qwerty","azerty","qwertz","ja","ko","ru","uk"}, "qwerty");
        layout.setSummary("%s · " + context.getString(R.string.xr_layout_hint));
        CheckBoxPreference wrist = toggle("wrist", R.string.xr_wrist, R.string.xr_wrist_hint, false);
        CheckBoxPreference stable = toggle("stabilise", R.string.xr_stability, R.string.xr_stability_hint, false);
        CheckBoxPreference edge = toggle("edge_guard", R.string.xr_edges, R.string.xr_edges_hint, false);
        toggle("auto_quality", R.string.xr_auto_quality, R.string.xr_quality_hint, false);
        Preference guide = new Preference(context);
        guide.setTitle(R.string.xr_guide);
        guide.setSummary(R.string.xr_guide_hint);
        options.addPreference(guide);

        CheckBoxPreference hands = (CheckBoxPreference)fragment.findPreference("checkbox_vr_hand_tracking");
        ListPreference source = (ListPreference)fragment.findPreference(PreferenceConfiguration.VR_DEPTH_SOURCE_PREF_STRING);
        describe(wrist, hands.isChecked(), R.string.xr_wrist_hint, R.string.xr_needs_hands);
        hands.setOnPreferenceChangeListener((p,value) -> {
            describe(wrist, (Boolean)value, R.string.xr_wrist_hint, R.string.xr_needs_hands);
            return true;
        });
        Preference.OnPreferenceChangeListener update = (p,value) -> {
            boolean model = PreferenceConfiguration.isDepthModel((String)value);
            describe(stable, model, R.string.xr_stability_hint, R.string.xr_needs_depth);
            describe(edge, model, R.string.xr_edges_hint, R.string.xr_needs_depth);
            return true;
        };
        update.onPreferenceChange(source, source.getValue());
        source.setOnPreferenceChangeListener(update);
    }

    private void describe(Preference pref, boolean enabled, int hint, int reason) {
        pref.setEnabled(enabled);
        pref.setSummary(enabled ? hint : reason);
    }

    public static float aspect(String value) {
        String[] parts = value.trim().split(":", -1);
        if (parts.length != 2) return 0;
        try {
            float width = Float.parseFloat(parts[0]), height = Float.parseFloat(parts[1]);
            float ratio = width / height;
            return width > 0 && height > 0 && ratio >= 0.25f && ratio <= 5 ? ratio : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static float fraction(SharedPreferences settings, String name, int fallback, int max) {
        try {
            int percent = Integer.parseInt(settings.getString("vr_" + name, Integer.toString(fallback)));
            if (percent >= 0 && percent <= max) return percent / 100f;
        } catch (NumberFormatException ignored) {}
        return fallback / 100f;
    }
}
