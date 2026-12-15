package com.limelight.preferences;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.MediaCodecInfo;
import android.os.Build;
import android.os.Bundle;
import android.app.Activity;
import android.os.Handler;
import android.os.Vibrator;
import android.preference.CheckBoxPreference;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceFragment;
import android.preference.PreferenceManager;
import android.preference.PreferenceScreen;
import android.util.DisplayMetrics;
import android.util.Range;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;

import com.limelight.BugReportActivity;
import com.limelight.BuildConfig;
import com.limelight.FileLog;
import com.limelight.Game;
import com.limelight.LimeLog;
import com.limelight.PcView;
import com.limelight.launcher.WhatsNew;
import com.limelight.launcher.WhatsNewActivity;
import com.limelight.R;
import com.limelight.binding.input.VrBindings;
import com.limelight.binding.video.EnvironmentIds;
import com.limelight.binding.video.MediaCodecHelper;
import com.limelight.utils.Dialog;
import com.limelight.utils.UiHelper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class StreamSettings extends Activity {
    public static final String EXTRA_PROFILE_DRAFT = "profile_draft";
    StreamProfile.Editor pendingProfile;
    private PreferenceConfiguration previousPrefs;
    private int previousDisplayPixelCount;

    // HACK for Android 9
    static DisplayCutout displayCutoutP;

    void reloadSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Display.Mode mode = getWindowManager().getDefaultDisplay().getMode();
            previousDisplayPixelCount = mode.getPhysicalWidth() * mode.getPhysicalHeight();
        }
        getFragmentManager().beginTransaction().replace(
                R.id.stream_settings, new SettingsFragment()
        ).commitAllowingStateLoss();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        previousPrefs = PreferenceConfiguration.readPreferences(this);

        UiHelper.setLocale(this);

        setContentView(R.layout.activity_stream_settings);

        findViewById(R.id.settings_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onBackPressed();
            }
        });

        if (getIntent().getBooleanExtra(EXTRA_PROFILE_DRAFT, false)) {
            ((android.widget.TextView)findViewById(R.id.settingsBackLabel)).setText(android.R.string.cancel);
            findViewById(R.id.settings_back).setContentDescription(getString(android.R.string.cancel));
            findViewById(R.id.settingsBackLabel).setOnClickListener(v -> finish());
            View save = findViewById(R.id.profileSave);
            save.setVisibility(View.VISIBLE);
            save.setOnClickListener(v -> {
                if (pendingProfile != null) {
                    pendingProfile.save();
                    finish();
                }
            });
        }
        UiHelper.notifyNewRootView(this);
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();

        // We have to use this hack on Android 9 because we don't have Display.getCutout()
        // which was added in Android 10.
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.P) {
            // Insets can be null when the activity is recreated on screen rotation
            // https://stackoverflow.com/questions/61241255/windowinsets-getdisplaycutout-is-null-everywhere-except-within-onattachedtowindo
            WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
            if (insets != null) {
                displayCutoutP = insets.getDisplayCutout();
            }
        }

        reloadSettings();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Display.Mode mode = getWindowManager().getDefaultDisplay().getMode();

            // If the display's physical pixel count has changed, we consider that it's a new display
            // and we should reload our settings (which include display-dependent values).
            //
            // NB: We aren't using displayId here because that stays the same (DEFAULT_DISPLAY) when
            // switching between screens on a foldable device.
            if (mode.getPhysicalWidth() * mode.getPhysicalHeight() != previousDisplayPixelCount) {
                reloadSettings();
            }
        }
    }

    @Override
    // NOTE: This will NOT be called on Android 13+ with android:enableOnBackInvokedCallback="true"
    public void onBackPressed() {
        finish();

        // Language changes are handled via configuration changes in Android 13+,
        // so manual activity relaunching is no longer required.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            PreferenceConfiguration newPrefs = PreferenceConfiguration.readPreferences(this);
            if (!newPrefs.language.equals(previousPrefs.language)) {
                // Restart the PC view to apply UI changes
                Intent intent = new Intent(this, PcView.class);
                intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent, null);
            }
        }
    }

    public static class SettingsFragment extends PreferenceFragment {
        private int nativeResolutionStartIndex = Integer.MAX_VALUE;
        private boolean nativeFramerateShown = false;
        private boolean refreshProfile;

        @Override public void onResume() {
            super.onResume();
            // A visit to the VR editor may have changed the gamepad shortcut.
            Intent intent = getActivity().getIntent();
            String host = intent.getStringExtra(Game.EXTRA_PC_UUID);
            int id = intent.getIntExtra(Game.EXTRA_APP_ID, -1);
            if (XrProfile.name(host, id) != null) {
                if (refreshProfile) new ProfileSettings(this, host, id);
                refreshProfile = true;
            }
        }

        private void setValue(String preferenceKey, String value) {
            ListPreference pref = (ListPreference) findPreference(preferenceKey);

            pref.setValue(value);
        }

        // Drops every entry whose value is not in the list. Matched by value
        // rather than by label or position, so the array can be reordered or
        // retitled without this having to follow.
        private void keepPreferenceEntries(ListPreference pref, String[] keep) {
            CharSequence[] entries = pref.getEntries();
            CharSequence[] values = pref.getEntryValues();
            List<CharSequence> newEntries = new ArrayList<>();
            List<CharSequence> newValues = new ArrayList<>();

            for (int i = 0; i < values.length; i++) {
                if (Arrays.asList(keep).contains(values[i].toString())) {
                    newEntries.add(entries[i]);
                    newValues.add(values[i]);
                }
            }

            pref.setEntries(newEntries.toArray(new CharSequence[0]));
            pref.setEntryValues(newValues.toArray(new CharSequence[0]));
        }

        private void appendPreferenceEntry(ListPreference pref, String newEntryName, String newEntryValue) {
            CharSequence[] newEntries = Arrays.copyOf(pref.getEntries(), pref.getEntries().length + 1);
            CharSequence[] newValues = Arrays.copyOf(pref.getEntryValues(), pref.getEntryValues().length + 1);

            // Add the new option
            newEntries[newEntries.length - 1] = newEntryName;
            newValues[newValues.length - 1] = newEntryValue;

            pref.setEntries(newEntries);
            pref.setEntryValues(newValues);
        }

        private EditText dimension(LinearLayout row, String initial, String hint) {
            EditText field = new EditText(getActivity());
            field.setInputType(InputType.TYPE_CLASS_NUMBER);
            field.setText(initial);
            field.setSelectAllOnFocus(true);
            field.setHint(hint);
            field.setContentDescription(hint);
            row.addView(field, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            return field;
        }

        private void editResolution(ListPreference pref) {
            customResolution(pref.getValue(), value -> {
                if (!value.equals(pref.getValue())) {
                    if (pref.findIndexOfValue(value) < 0) {
                        appendPreferenceEntry(pref, value, value);
                    }
                    pref.setValue(value);
                    resetBitrateToDefault(pref.getSharedPreferences(), value, null);
                    pref.setSummary(value + " · " + getString(R.string.summary_resolution_list));
                }
            });
        }

        interface ResolutionChoice { void selected(String value); }

        void customResolution(String initial, ResolutionChoice accept) {
            LinearLayout row = new LinearLayout(getActivity());
            int pad = (int)(24 * getResources().getDisplayMetrics().density);
            row.setPadding(pad, 0, pad, 0);
            String[] size = initial.split("x");
            EditText width = dimension(row, size[0], getString(R.string.title_seekbar_vr_screen_size));
            TextView times = new TextView(getActivity());
            times.setText(" × ");
            row.addView(times);
            EditText height = dimension(row, size[1], getString(R.string.vr_panel_height));
            AlertDialog dialog = new AlertDialog.Builder(getActivity())
                    .setTitle(R.string.custom_resolution)
                    .setView(row)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
                String value = PreferenceConfiguration.customResolution(
                        width.getText().toString(), height.getText().toString());
                if (value == null) {
                    height.setError(getString(R.string.custom_resolution_error));
                    return;
                }
                accept.selected(value);
                dialog.dismiss();
            });
        }

        @Override
        public boolean onPreferenceTreeClick(PreferenceScreen root, Preference preference) {
            // Android 15 draws a nested PreferenceScreen's full-screen dialog
            // under both system bars. Keep the first and last rows reachable.
            if (Build.VERSION.SDK_INT >= 35 && preference instanceof PreferenceScreen) {
                android.app.Dialog dialog = ((PreferenceScreen)preference).getDialog();
                if (dialog != null && dialog.getWindow() != null) {
                    View decor = dialog.getWindow().getDecorView();
                    decor.setOnApplyWindowInsetsListener((view, insets) -> {
                        android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                                | WindowInsets.Type.displayCutout());
                        view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                        return insets;
                    });
                    decor.requestApplyInsets();
                }
            }
            return super.onPreferenceTreeClick(root, preference);
        }

        private void addSecondaryBindings() {
            PreferenceScreen screen = (PreferenceScreen) findPreference("vr_secondary_bindings");
            ListPreference hand = new ListPreference(getActivity());
            hand.setTitle(R.string.vr_secondary_bindings);
            hand.setKey(VrBindings.SIDE);
            hand.setEntries(new String[] {getString(R.string.vr_panel_off), "L · X / Y", "R · A / B"});
            hand.setEntryValues(new String[] {"off", "left", "right"});
            hand.setDefaultValue("off");
            hand.setSummary("%s");
            screen.addPreference(hand);

            List<String> labels = new ArrayList<>();
            List<String> values = new ArrayList<>();
            for (int key : VrBindings.choices()) {
                labels.add(VrBindings.label(getActivity(), key));
                values.add(Integer.toString(key));
            }
            for (int i = 0; i < VrBindings.CONTROLS.length; i++) {
                ListPreference mapping = new ListPreference(getActivity());
                mapping.setKey(VrBindings.PREFIX + i);
                mapping.setTitle(VrBindings.CONTROLS[i]);
                mapping.setEntries(labels.toArray(new String[0]));
                mapping.setEntryValues(values.toArray(new String[0]));
                mapping.setDefaultValue(Integer.toString(VrBindings.DEFAULTS[i]));
                mapping.setSummary("%s");
                screen.addPreference(mapping);
            }
        }

        private void addNativeResolutionEntry(int nativeWidth, int nativeHeight, boolean insetsRemoved, boolean portrait) {
            ListPreference pref = (ListPreference) findPreference(PreferenceConfiguration.RESOLUTION_PREF_STRING);

            String newName;

            if (insetsRemoved) {
                newName = getResources().getString(R.string.resolution_prefix_native_fullscreen);
            }
            else {
                newName = getResources().getString(R.string.resolution_prefix_native);
            }

            if (PreferenceConfiguration.isSquarishScreen(nativeWidth, nativeHeight)) {
                if (portrait) {
                    newName += " " + getResources().getString(R.string.resolution_prefix_native_portrait);
                }
                else {
                    newName += " " + getResources().getString(R.string.resolution_prefix_native_landscape);
                }
            }

            newName += " ("+nativeWidth+"x"+nativeHeight+")";

            String newValue = nativeWidth+"x"+nativeHeight;

            // Check if the native resolution is already present
            for (CharSequence value : pref.getEntryValues()) {
                if (newValue.equals(value.toString())) {
                    // It is present in the default list, so don't add it again
                    return;
                }
            }

            if (pref.getEntryValues().length < nativeResolutionStartIndex) {
                nativeResolutionStartIndex = pref.getEntryValues().length;
            }
            appendPreferenceEntry(pref, newName, newValue);
        }

        private void addNativeResolutionEntries(int nativeWidth, int nativeHeight, boolean insetsRemoved) {
            if (PreferenceConfiguration.isSquarishScreen(nativeWidth, nativeHeight)) {
                addNativeResolutionEntry(nativeHeight, nativeWidth, insetsRemoved, true);
            }
            addNativeResolutionEntry(nativeWidth, nativeHeight, insetsRemoved, false);
        }

        private void addNativeFrameRateEntry(float framerate) {
            int frameRateRounded = Math.round(framerate);
            if (frameRateRounded == 0) {
                return;
            }

            ListPreference pref = (ListPreference) findPreference(PreferenceConfiguration.FPS_PREF_STRING);
            String fpsValue = Integer.toString(frameRateRounded);
            String fpsName = getResources().getString(R.string.resolution_prefix_native) +
                    " (" + fpsValue + " " + getResources().getString(R.string.fps_suffix_fps) + ")";

            // Check if the native frame rate is already present
            for (CharSequence value : pref.getEntryValues()) {
                if (fpsValue.equals(value.toString())) {
                    // It is present in the default list, so don't add it again
                    nativeFramerateShown = false;
                    return;
                }
            }

            appendPreferenceEntry(pref, fpsName, fpsValue);
            nativeFramerateShown = true;
        }

        private void removeValue(String preferenceKey, String value, Runnable onMatched) {
            int matchingCount = 0;

            ListPreference pref = (ListPreference) findPreference(preferenceKey);

            // Count the number of matching entries we'll be removing
            for (CharSequence seq : pref.getEntryValues()) {
                if (seq.toString().equalsIgnoreCase(value)) {
                    matchingCount++;
                }
            }

            // Create the new arrays
            CharSequence[] entries = new CharSequence[pref.getEntries().length-matchingCount];
            CharSequence[] entryValues = new CharSequence[pref.getEntryValues().length-matchingCount];
            int outIndex = 0;
            for (int i = 0; i < pref.getEntryValues().length; i++) {
                if (pref.getEntryValues()[i].toString().equalsIgnoreCase(value)) {
                    // Skip matching values
                    continue;
                }

                entries[outIndex] = pref.getEntries()[i];
                entryValues[outIndex] = pref.getEntryValues()[i];
                outIndex++;
            }

            if (pref.getValue().equalsIgnoreCase(value)) {
                onMatched.run();
            }

            // Update the preference with the new list
            pref.setEntries(entries);
            pref.setEntryValues(entryValues);
        }

        private void resetBitrateToDefault(SharedPreferences prefs, String res, String fps) {
            if (res == null) {
                res = prefs.getString(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.DEFAULT_RESOLUTION);
            }
            if (fps == null) {
                fps = prefs.getString(PreferenceConfiguration.FPS_PREF_STRING, PreferenceConfiguration.DEFAULT_FPS);
            }

            prefs.edit()
                    .putInt(PreferenceConfiguration.BITRATE_PREF_STRING,
                            PreferenceConfiguration.getDefaultBitrate(res, fps))
                    .apply();
        }

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
            View view = super.onCreateView(inflater, container, savedInstanceState);
            UiHelper.applyStatusBarPadding(view);
            return view;
        }

        // The environment list stands for the id the headset's picker saves,
        // so a choice made either way is what the other shows and what the
        // next session opens with. With the controller pointer off nothing in
        // a session reaches the picker, so this is the way there. Like the
        // picker it writes the passthrough checkbox, and the checkbox goes on
        // deciding between passthrough and the void until something is picked.
        private void bindEnvironmentList() {
            final ListPreference envPref = (ListPreference) findPreference(
                    PreferenceConfiguration.VR_ENVIRONMENT_LIST_PREF_STRING);
            final CheckBoxPreference passthroughPref = (CheckBoxPreference) findPreference(
                    PreferenceConfiguration.VR_PASSTHROUGH_PREF_STRING);
            if (envPref == null || passthroughPref == null) {
                return;
            }
            final SharedPreferences prefs = envPref.getSharedPreferences();
            envPref.setValue(EnvironmentIds.listValue(prefs));
            envPref.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                @Override
                public boolean onPreferenceChange(Preference preference, Object newValue) {
                    int id = EnvironmentIds.idForListValue((String) newValue);
                    if (!EnvironmentIds.store(prefs, id)) {
                        return false;
                    }
                    passthroughPref.setChecked(id == PreferenceConfiguration.VR_ENV_PASSTHROUGH);
                    FileLog.event("environment " + id + " chosen in the settings");
                    return true;
                }
            });
            passthroughPref.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                @Override
                public boolean onPreferenceChange(Preference preference, Object newValue) {
                    // Only moves the list where nothing has been picked yet
                    envPref.setValue(EnvironmentIds.listValue(prefs, (Boolean) newValue));
                    return true;
                }
            });
        }

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);

            Intent intent = getActivity().getIntent();
            String host = intent.getStringExtra(Game.EXTRA_PC_UUID);
            int appId = intent.getIntExtra(Game.EXTRA_APP_ID, -1);
            if (XrProfile.name(host, appId) != null) {
                new ProfileSettings(this, host, appId);
                return;
            }
            String profile = intent.getStringExtra(XrProfile.EXTRA);
            if (profile != null && !profile.matches("xr_[a-zA-Z0-9_-]+_[0-9]+")) profile = null;
            if (profile != null) {
                XrProfile.create(getActivity(), profile);
                getPreferenceManager().setSharedPreferencesName(profile);
            }
            addPreferencesFromResource(R.xml.preferences);
            XrOptions.add(this);
            addSecondaryBindings();
            PreferenceScreen screen = getPreferenceScreen();

            if (profile == null) {
                // hide on-screen controls category on non touch screen devices
                if (!getActivity().getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
                    PreferenceCategory category =
                            (PreferenceCategory) findPreference("category_onscreen_controls");
                    screen.removePreference(category);
                }

                // Hide remote desktop mouse mode on pre-Oreo (which doesn't have pointer capture)
                // and NVIDIA SHIELD devices (which support raw mouse input in pointer capture mode)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                        getActivity().getPackageManager().hasSystemFeature("com.nvidia.feature.shield")) {
                    PreferenceCategory category =
                            (PreferenceCategory) findPreference("category_input_settings");
                    category.removePreference(findPreference("checkbox_absolute_mouse_mode"));
                }

            }

            // The synthetic depth patterns are development tools. They only
            // confuse in a release build, so the list keeps the real choices
            // there.
            final ListPreference depthPref = (ListPreference) findPreference(
                    PreferenceConfiguration.VR_DEPTH_SOURCE_PREF_STRING);
            if (!BuildConfig.DEBUG) {
                String[] keep = { PreferenceConfiguration.VR_DEPTH_SOURCE_EDGEPAD,
                        PreferenceConfiguration.VR_DEPTH_SOURCE_ZIPDEPTH,
                        PreferenceConfiguration.VR_DEPTH_SOURCE_MIDAS, "half_sbs", "full_sbs",
                        "top_bottom", "off" };
                keepPreferenceEntries(depthPref, keep);
                // Only reachable by setting it from outside the app, since the
                // two builds do not share preferences, but a value that is no
                // longer in the list shows as a blank selection
                if (!Arrays.asList(keep).contains(depthPref.getValue())) {
                    depthPref.setValue(PreferenceConfiguration.DEFAULT_VR_DEPTH_SOURCE);
                }
            }
            if (PreferenceConfiguration.isXr2Gen1Headset()) {
                for (String value : new String[] { PreferenceConfiguration.VR_DEPTH_SOURCE_MIDAS,
                        PreferenceConfiguration.VR_DEPTH_SOURCE_EDGEPAD }) {
                    removeValue(PreferenceConfiguration.VR_DEPTH_SOURCE_PREF_STRING, value,
                            () -> depthPref.setValue(PreferenceConfiguration.VR_DEPTH_SOURCE_ZIPDEPTH));
                }
            }

            bindEnvironmentList();
            if (profile != null) {
                PreferenceCategory category = (PreferenceCategory)findPreference("category_vr_settings");
                category.setTitle(getString(R.string.xr_game_profile) + " · " +
                        getActivity().getIntent().getStringExtra(com.limelight.Game.EXTRA_APP_NAME));
                category.removePreference(findPreference("checkbox_enable_vr_mode"));
                category.removePreference(findPreference("stream_start_input"));
                for (int i = screen.getPreferenceCount() - 1; i >= 0; i--) {
                    Preference item = screen.getPreference(i);
                    if (item != category && !"category_vr_debug".equals(item.getKey())) {
                        screen.removePreference(item);
                    }
                }
                ((PreferenceCategory)findPreference("category_vr_debug"))
                        .removePreference(findPreference("list_vr_file_log"));
                Preference reset = new Preference(getActivity());
                reset.setTitle(R.string.xr_reset_profile);
                reset.setSummary(R.string.xr_reset_hint);
                reset.setOnPreferenceClickListener(item -> {
                    new AlertDialog.Builder(getActivity()).setTitle(R.string.xr_reset_profile)
                            .setMessage(R.string.xr_reset_hint)
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton(android.R.string.ok, (d, which) -> {
                                screen.getSharedPreferences().edit().clear().apply();
                                getActivity().finish();
                            }).show();
                    return true;
                });
                category.addPreference(reset);
                return;
            }

            // Where the log actually is, which is the first thing anyone
            // sending one in has to be told
            String logPath = FileLog.getLogPath();
            if (logPath != null) {
                Preference logPref = findPreference(PreferenceConfiguration.FILE_LOG_PREF_STRING);
                logPref.setSummary(logPref.getSummary() + "\n\n" + logPath);
            }

            // The version and the commit it was built from, the first two things
            // anyone asking for help is asked
            findPreference("pref_about_version").setTitle(BuildConfig.GIT_HASH.isEmpty()
                    ? getString(R.string.about_version_no_commit, BuildConfig.VERSION_NAME)
                    : getString(R.string.about_version, BuildConfig.VERSION_NAME,
                            BuildConfig.GIT_HASH));

            Preference guide = findPreference("pref_whats_new");
            guide.setTitle(WhatsNew.title(getActivity()));
            guide.setOnPreferenceClickListener(item -> {
                startActivity(new Intent(getActivity(), WhatsNewActivity.class));
                return true;
            });

            findPreference("pref_bug_report").setOnPreferenceClickListener(
                    new Preference.OnPreferenceClickListener() {
                        @Override
                        public boolean onPreferenceClick(Preference preference) {
                            startActivity(new Intent(getActivity(), BugReportActivity.class));
                            return true;
                        }
                    });

            // Hide gamepad motion sensor option when running on OSes before Android 12.
            // Support for motion, LED, battery, and other extensions were introduced in S.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                PreferenceCategory category =
                        (PreferenceCategory) findPreference("category_gamepad_settings");
                category.removePreference(findPreference("checkbox_gamepad_motion_sensors"));
            }

            // Hide gamepad motion sensor fallback option if the device has no gyro or accelerometer
            if (!getActivity().getPackageManager().hasSystemFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER) &&
                    !getActivity().getPackageManager().hasSystemFeature(PackageManager.FEATURE_SENSOR_GYROSCOPE)) {
                PreferenceCategory category =
                        (PreferenceCategory) findPreference("category_gamepad_settings");
                category.removePreference(findPreference("checkbox_gamepad_motion_fallback"));
            }

            // Hide USB driver options on devices without USB host support
            if (!getActivity().getPackageManager().hasSystemFeature(PackageManager.FEATURE_USB_HOST)) {
                PreferenceCategory category =
                        (PreferenceCategory) findPreference("category_gamepad_settings");
                category.removePreference(findPreference("checkbox_usb_bind_all"));
                category.removePreference(findPreference("checkbox_usb_driver"));
            }

            // Remove PiP mode on devices pre-Oreo, where the feature is not available (some low RAM devices),
            // and on Fire OS where it violates the Amazon App Store guidelines for some reason.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                    !getActivity().getPackageManager().hasSystemFeature("android.software.picture_in_picture") ||
                    getActivity().getPackageManager().hasSystemFeature("com.amazon.software.fireos")) {
                PreferenceCategory category =
                        (PreferenceCategory) findPreference("category_ui_settings");
                category.removePreference(findPreference("checkbox_enable_pip"));
            }

            // Fire TV apps are not allowed to use WebViews or browsers, so hide the Help category
            /*if (getActivity().getPackageManager().hasSystemFeature("amazon.hardware.fire_tv")) {
                PreferenceCategory category =
                        (PreferenceCategory) findPreference("category_help");
                screen.removePreference(category);
            }*/
            PreferenceCategory category_gamepad_settings =
                    (PreferenceCategory) findPreference("category_gamepad_settings");
            // Remove the vibration options if the device can't vibrate
            if (!((Vibrator)getActivity().getSystemService(Context.VIBRATOR_SERVICE)).hasVibrator()) {
                category_gamepad_settings.removePreference(findPreference("checkbox_vibrate_fallback"));
                category_gamepad_settings.removePreference(findPreference("seekbar_vibrate_fallback_strength"));
                // The entire OSC category may have already been removed by the touchscreen check above
                PreferenceCategory category = (PreferenceCategory) findPreference("category_onscreen_controls");
                if (category != null) {
                    category.removePreference(findPreference("checkbox_vibrate_osc"));
                }
            }
            else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                    !((Vibrator)getActivity().getSystemService(Context.VIBRATOR_SERVICE)).hasAmplitudeControl() ) {
                // Remove the vibration strength selector of the device doesn't have amplitude control
                category_gamepad_settings.removePreference(findPreference("seekbar_vibrate_fallback_strength"));
            }

            Display display = getActivity().getWindowManager().getDefaultDisplay();
            float maxSupportedFps = display.getRefreshRate();

            // Hide non-supported resolution/FPS combinations
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                int maxSupportedResW = 0;

                // Add a native resolution with any insets included for users that don't want content
                // behind the notch of their display
                boolean hasInsets = false;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    DisplayCutout cutout;

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        // Use the much nicer Display.getCutout() API on Android 10+
                        cutout = display.getCutout();
                    }
                    else {
                        // Android 9 only
                        cutout = displayCutoutP;
                    }

                    if (cutout != null) {
                        int widthInsets = cutout.getSafeInsetLeft() + cutout.getSafeInsetRight();
                        int heightInsets = cutout.getSafeInsetBottom() + cutout.getSafeInsetTop();

                        if (widthInsets != 0 || heightInsets != 0) {
                            DisplayMetrics metrics = new DisplayMetrics();
                            display.getRealMetrics(metrics);

                            int width = Math.max(metrics.widthPixels - widthInsets, metrics.heightPixels - heightInsets);
                            int height = Math.min(metrics.widthPixels - widthInsets, metrics.heightPixels - heightInsets);

                            addNativeResolutionEntries(width, height, false);
                            hasInsets = true;
                        }
                    }
                }

                // Always allow resolutions that are smaller or equal to the active
                // display resolution because decoders can report total non-sense to us.
                // For example, a p201 device reports:
                // AVC Decoder: OMX.amlogic.avc.decoder.awesome
                // HEVC Decoder: OMX.amlogic.hevc.decoder.awesome
                // AVC supported width range: 64 - 384
                // HEVC supported width range: 64 - 544
                for (Display.Mode candidate : display.getSupportedModes()) {
                    // Some devices report their dimensions in the portrait orientation
                    // where height > width. Normalize these to the conventional width > height
                    // arrangement before we process them.

                    int width = Math.max(candidate.getPhysicalWidth(), candidate.getPhysicalHeight());
                    int height = Math.min(candidate.getPhysicalWidth(), candidate.getPhysicalHeight());

                    // Some TVs report strange values here, so let's avoid native resolutions on a TV
                    // unless they report greater than 4K resolutions.
                    if (!getActivity().getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEVISION) ||
                            (width > 3840 || height > 2160)) {
                        addNativeResolutionEntries(width, height, hasInsets);
                    }

                    if ((width >= 3840 || height >= 2160) && maxSupportedResW < 3840) {
                        maxSupportedResW = 3840;
                    }
                    else if ((width >= 2560 || height >= 1440) && maxSupportedResW < 2560) {
                        maxSupportedResW = 2560;
                    }
                    else if ((width >= 1920 || height >= 1080) && maxSupportedResW < 1920) {
                        maxSupportedResW = 1920;
                    }

                    if (candidate.getRefreshRate() > maxSupportedFps) {
                        maxSupportedFps = candidate.getRefreshRate();
                    }
                }

                // This must be called to do runtime initialization before calling functions that evaluate
                // decoder lists.
                MediaCodecHelper.initialize(getContext(), GlPreferences.readPreferences(getContext()).glRenderer);

                MediaCodecInfo avcDecoder = MediaCodecHelper.findProbableSafeDecoder("video/avc", -1);
                MediaCodecInfo hevcDecoder = MediaCodecHelper.findProbableSafeDecoder("video/hevc", -1);

                if (avcDecoder != null) {
                    Range<Integer> avcWidthRange = avcDecoder.getCapabilitiesForType("video/avc").getVideoCapabilities().getSupportedWidths();

                    LimeLog.info("AVC supported width range: "+avcWidthRange.getLower()+" - "+avcWidthRange.getUpper());

                    // If 720p is not reported as supported, ignore all results from this API
                    if (avcWidthRange.contains(1280)) {
                        if (avcWidthRange.contains(3840) && maxSupportedResW < 3840) {
                            maxSupportedResW = 3840;
                        }
                        else if (avcWidthRange.contains(1920) && maxSupportedResW < 1920) {
                            maxSupportedResW = 1920;
                        }
                        else if (maxSupportedResW < 1280) {
                            maxSupportedResW = 1280;
                        }
                    }
                }

                if (hevcDecoder != null) {
                    Range<Integer> hevcWidthRange = hevcDecoder.getCapabilitiesForType("video/hevc").getVideoCapabilities().getSupportedWidths();

                    LimeLog.info("HEVC supported width range: "+hevcWidthRange.getLower()+" - "+hevcWidthRange.getUpper());

                    // If 720p is not reported as supported, ignore all results from this API
                    if (hevcWidthRange.contains(1280)) {
                        if (hevcWidthRange.contains(3840) && maxSupportedResW < 3840) {
                            maxSupportedResW = 3840;
                        }
                        else if (hevcWidthRange.contains(1920) && maxSupportedResW < 1920) {
                            maxSupportedResW = 1920;
                        }
                        else if (maxSupportedResW < 1280) {
                            maxSupportedResW = 1280;
                        }
                    }
                }

                LimeLog.info("Maximum resolution slot: "+maxSupportedResW);

                if (maxSupportedResW != 0) {
                    if (maxSupportedResW < 3840) {
                        // 4K is unsupported
                        removeValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_4K, new Runnable() {
                            @Override
                            public void run() {
                                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                                setValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_1440P);
                                resetBitrateToDefault(prefs, null, null);
                            }
                        });
                    }
                    if (maxSupportedResW < 2560) {
                        // 1440p is unsupported
                        removeValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_1440P, new Runnable() {
                            @Override
                            public void run() {
                                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                                setValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_1080P);
                                resetBitrateToDefault(prefs, null, null);
                            }
                        });
                    }
                    if (maxSupportedResW < 1920) {
                        // 1080p is unsupported
                        removeValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_1080P, new Runnable() {
                            @Override
                            public void run() {
                                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                                setValue(PreferenceConfiguration.RESOLUTION_PREF_STRING, PreferenceConfiguration.RES_720P);
                                resetBitrateToDefault(prefs, null, null);
                            }
                        });
                    }
                    // Never remove 720p
                }
            }
            else {
                // We can get the true metrics via the getRealMetrics() function (unlike the lies
                // that getWidth() and getHeight() tell to us).
                DisplayMetrics metrics = new DisplayMetrics();
                display.getRealMetrics(metrics);
                int width = Math.max(metrics.widthPixels, metrics.heightPixels);
                int height = Math.min(metrics.widthPixels, metrics.heightPixels);
                addNativeResolutionEntries(width, height, false);
            }

            // A headset's runtime can offer rates its Android display does not
            // list, and in VR those are the ones the stream is shown at
            PreferenceConfiguration current = PreferenceConfiguration.readPreferences(this.getActivity());
            int xrMaxFps = XrDisplayRates.highestRemembered(getActivity());
            if (current.enableVrMode && xrMaxFps > maxSupportedFps) {
                LimeLog.info("Headset runtime offers "+xrMaxFps+" Hz over the display's "+maxSupportedFps);
                maxSupportedFps = xrMaxFps;
            }

            if (!current.unlockFps) {
                // We give some extra room in case the FPS is rounded down
                if (maxSupportedFps < 118) {
                    removeValue(PreferenceConfiguration.FPS_PREF_STRING, "120", new Runnable() {
                        @Override
                        public void run() {
                            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                            setValue(PreferenceConfiguration.FPS_PREF_STRING, "90");
                            resetBitrateToDefault(prefs, null, null);
                        }
                    });
                }
                if (maxSupportedFps < 88) {
                    // 1080p is unsupported
                    removeValue(PreferenceConfiguration.FPS_PREF_STRING, "90", new Runnable() {
                        @Override
                        public void run() {
                            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                            setValue(PreferenceConfiguration.FPS_PREF_STRING, "60");
                            resetBitrateToDefault(prefs, null, null);
                        }
                    });
                }
                if (maxSupportedFps < 70) {
                    removeValue(PreferenceConfiguration.FPS_PREF_STRING, "72", new Runnable() {
                        @Override
                        public void run() {
                            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                            setValue(PreferenceConfiguration.FPS_PREF_STRING, "60");
                            resetBitrateToDefault(prefs, null, null);
                        }
                    });
                }
                // Never remove 30 FPS or 60 FPS
            }
            addNativeFrameRateEntry(maxSupportedFps);

            // Android L introduces the drop duplicate behavior of releaseOutputBuffer()
            // that the unlock FPS option relies on to not massively increase latency.
            findPreference(PreferenceConfiguration.UNLOCK_FPS_STRING).setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                @Override
                public boolean onPreferenceChange(Preference preference, Object newValue) {
                    // HACK: We need to let the preference change succeed before reinitializing to ensure
                    // it's reflected in the new layout.
                    final Handler h = new Handler();
                    h.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            // Ensure the activity is still open when this timeout expires
                            StreamSettings settingsActivity = (StreamSettings) SettingsFragment.this.getActivity();
                            if (settingsActivity != null) {
                                settingsActivity.reloadSettings();
                            }
                        }
                    }, 500);

                    // Allow the original preference change to take place
                    return true;
                }
            });

            // Remove HDR preference for devices below Nougat
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                LimeLog.info("Excluding HDR toggle based on OS");
                PreferenceCategory category =
                        (PreferenceCategory) findPreference("category_advanced_settings");
                category.removePreference(findPreference("checkbox_enable_hdr"));
            }
            else {
                Display.HdrCapabilities hdrCaps = display.getHdrCapabilities();

                // We must now ensure our display is compatible with HDR10
                boolean foundHdr10 = false;
                if (hdrCaps != null) {
                    // getHdrCapabilities() returns null on Lenovo Lenovo Mirage Solo (vega), Android 8.0
                    for (int hdrType : hdrCaps.getSupportedHdrTypes()) {
                        if (hdrType == Display.HdrCapabilities.HDR_TYPE_HDR10) {
                            foundHdr10 = true;
                            break;
                        }
                    }
                }

                if (!foundHdr10) {
                    LimeLog.info("Excluding HDR toggle based on display capabilities");
                    PreferenceCategory category =
                            (PreferenceCategory) findPreference("category_advanced_settings");
                    category.removePreference(findPreference("checkbox_enable_hdr"));
                }
                else if (PreferenceConfiguration.isShieldAtvFirmwareWithBrokenHdr()) {
                    LimeLog.info("Disabling HDR toggle on old broken SHIELD TV firmware");
                    PreferenceCategory category =
                            (PreferenceCategory) findPreference("category_advanced_settings");
                    CheckBoxPreference hdrPref = (CheckBoxPreference) category.findPreference("checkbox_enable_hdr");
                    hdrPref.setEnabled(false);
                    hdrPref.setChecked(false);
                    hdrPref.setSummary("Update the firmware on your NVIDIA SHIELD Android TV to enable HDR");
                }
            }

            // Add a listener to the FPS and resolution preference
            // so the bitrate can be auto-adjusted
            ListPreference resolution = (ListPreference) findPreference(
                    PreferenceConfiguration.RESOLUTION_PREF_STRING);
            final int nativeEnd = resolution.getEntryValues().length;
            if (resolution.findIndexOfValue(resolution.getValue()) < 0) {
                appendPreferenceEntry(resolution, resolution.getValue(), resolution.getValue());
            }
            resolution.setSummary(resolution.getValue() + " · " + getString(R.string.summary_resolution_list));
            findPreference("edit_resolution").setOnPreferenceClickListener(pref -> {
                editResolution(resolution);
                return true;
            });
            resolution.setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                @Override
                public boolean onPreferenceChange(Preference preference, Object newValue) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                    String valueStr = (String) newValue;

                    int index = resolution.findIndexOfValue(valueStr);
                    boolean isNativeRes = index >= nativeResolutionStartIndex && index < nativeEnd;
                    resolution.setSummary(valueStr + " · " + getString(R.string.summary_resolution_list));

                    // If this is native resolution, show the warning dialog
                    if (isNativeRes) {
                        Dialog.displayDialog(getActivity(),
                                getResources().getString(R.string.title_native_res_dialog),
                                getResources().getString(R.string.text_native_res_dialog),
                                false);
                    }

                    // Write the new bitrate value
                    resetBitrateToDefault(prefs, valueStr, null);

                    // Allow the original preference change to take place
                    return true;
                }
            });
            findPreference(PreferenceConfiguration.FPS_PREF_STRING).setOnPreferenceChangeListener(new Preference.OnPreferenceChangeListener() {
                @Override
                public boolean onPreferenceChange(Preference preference, Object newValue) {
                    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(SettingsFragment.this.getActivity());
                    String valueStr = (String) newValue;

                    // If this is native frame rate, show the warning dialog
                    CharSequence[] values = ((ListPreference)preference).getEntryValues();
                    if (nativeFramerateShown && values[values.length - 1].toString().equals(newValue.toString())) {
                        Dialog.displayDialog(getActivity(),
                                getResources().getString(R.string.title_native_fps_dialog),
                                getResources().getString(R.string.text_native_res_dialog),
                                false);
                    }

                    // Write the new bitrate value
                    resetBitrateToDefault(prefs, null, valueStr);

                    // Allow the original preference change to take place
                    return true;
                }
            });
        }
    }
}
