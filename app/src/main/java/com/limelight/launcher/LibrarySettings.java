package com.limelight.launcher;

import android.app.AlertDialog;
import android.content.Intent;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.limelight.AppView;
import com.limelight.R;
import com.limelight.calibration.Calibration.Preset;
import com.limelight.calibration.CalibrationActivity;
import com.limelight.calibration.Mode;
import com.limelight.calibration.PcCalibration;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.preferences.DesktopLayouts;
import com.limelight.preferences.LauncherSettings;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.preferences.StreamProfile;
import com.limelight.preferences.XrProfile;
import com.limelight.utils.ServerHelper;
import com.limelight.wired.WiredDialog;
import com.limelight.wired.WiredLink;

import static android.view.ViewGroup.LayoutParams.*;
import static com.limelight.ui.MoonColors.*;

/** Per-PC controls beside the game catalogue. Only Save commits a global draft. */
public final class LibrarySettings {
    private final AppView activity;
    private final ComputerDetails pc;
    private final String client;
    private final NvApp desktop;
    private LinearLayout body;
    private AlertDialog dialog;

    public LibrarySettings(AppView activity, ComputerDetails pc, String client, NvApp desktop) {
        this.activity = activity;
        this.pc = pc;
        this.client = client;
        this.desktop = desktop;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private String word(int id) { return activity.getString(id); }

    private AlertDialog.Builder page(String title) {
        ScrollView scroll = new ScrollView(activity);
        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(8), dp(16), dp(8));
        scroll.addView(body);
        return new AlertDialog.Builder(activity).setTitle(title).setView(scroll);
    }

    private void label(String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(MUTED);
        view.setTextSize(15);
        view.setPadding(0, dp(6), 0, dp(10));
        body.addView(view);
    }

    private Button button(String text, Runnable action) {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setText(text);
        button.setTextColor(WHITE);
        button.setMinHeight(dp(48));
        button.setBackgroundResource(R.drawable.moon_button);
        button.setPadding(dp(10), dp(6), dp(10), dp(6));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private Button choice(String text, Runnable action) {
        Button view = button(text, () -> {
            dialog.dismiss();
            action.run();
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        params.bottomMargin = dp(6);
        body.addView(view, params);
        return view;
    }

    private String describe(LauncherSettings config) {
        return config.width + " × " + config.height + " · " + config.fps + " FPS · "
                + config.kbps / 1000f + " Mbps · " + config.codecName();
    }

    private String describe(Preset preset, Mode mode) {
        return word(preset == Preset.COMPETITIVE ? R.string.cal_competitive
                : preset == Preset.BALANCED ? R.string.vr_panel_balanced : R.string.cal_quality)
                + "\n" + mode.width + " × " + mode.height + " · " + mode.fps + " FPS · "
                + mode.kbps / 1000f + " Mbps · " + (mode.codec == Mode.Codec.AVC ? "H.264" : mode.codec) + " SDR";
    }

    private void calibrate() {
        Intent intent = new Intent(activity, CalibrationActivity.class);
        ServerHelper.putComputer(intent, pc, client);
        activity.startActivity(intent);
    }

    public void show() {
        AlertDialog.Builder page = page(word(R.string.xrl_settings) + " · " + pc.name);
        WiredLink link = WiredLink.get(pc.uuid);
        PcCalibration store = PcCalibration.open(activity, pc.uuid);
        Mode mode = store == null ? null : store.selected();
        label(word(R.string.cal_active) + (link == null ? "" : " · " + link.description()) + "\n"
                + (mode == null ? word(R.string.xrl_global) + "\n"
                + describe(new LauncherSettings(PreferenceConfiguration.readPreferences(activity)))
                : describe(store.preset(), mode)));
        choice(word(R.string.xr_desktop), this::layouts);
        if (WiredLink.supported() && pc.serverCert != null) {
            WiredLink request = WiredLink.requestFor(pc.uuid);
            choice(word(R.string.usb_title) + (request == null ? "" : " · " + request.status()),
                    () -> WiredDialog.show(activity, pc, this::calibrate, activity::showAllGames));
        }
        if (store != null) {
            choice(word(R.string.cal_title), this::calibrate);
            for (Preset preset : Preset.values()) {
                Mode value = store.recommendation(preset);
                if (value != null) choice(describe(preset, value), () -> {
                    store.applyRecommendation(preset);
                    show();
                });
            }
            if (mode != null) choice(word(R.string.cal_global), () -> {
                store.useGlobal();
                show();
            });
        }
        choice(word(R.string.xrl_edit), this::globals);
        label(word(R.string.xrl_preset));
        dialog = page.setNegativeButton(R.string.title_settings_back, null).show();
    }

    private void layouts() {
        AlertDialog.Builder page = page(word(R.string.xr_desktop));
        if (desktop == null) {
            label(word(R.string.cal_desktop));
        } else {
            int id = desktop.getAppId();
            PreferenceConfiguration prefs = PreferenceConfiguration.readPreferences(activity);
            StreamProfile.resolve(activity, prefs, pc.uuid, id, pc.codecMask, pc.fourK);
            label(describe(new LauncherSettings(prefs)) + "\n" + word(R.string.xr_regions));
            DesktopLayouts saved = new DesktopLayouts(activity, pc.uuid, id);
            String[] shapes = {"", "  ▭ ▭", "  ▭ ▭ ▭", "  ▭ ▭", "  ▯ ▭ ▯"};
            for (int i = 0; i < shapes.length; i++) {
                int slot = i;
                String title = word(i == 0 ? R.string.xr_single : i <= 2 ? R.string.xr_work : R.string.xr_gaming);
                if (i != 0) title += "  ·  " + (i % 2 == 1 ? 2 : 3) + shapes[i];
                Button button = choice(title, () -> {
                    saved.select(slot);
                    layouts();
                });
                if (i == saved.selected()) {
                    button.setSelected(true);
                    button.setBackgroundResource(R.drawable.moon_primary);
                }
            }
            if (XrProfile.name(pc.uuid, id) != null) choice(word(R.string.profile_title), () -> activity.editProfile(desktop));
            if (Library.online(pc) && (!pc.busy || pc.runningGameId == id)) {
                boolean resume = pc.runningGameId == id;
                choice("▶  " + (resume ? word(R.string.applist_menu_resume) : desktop.getAppName()),
                        () -> activity.play(desktop, resume));
            }
            label(word(R.string.xr_autosave) + " " + word(R.string.xr_adjust) + " " + word(R.string.xr_wide));
        }
        dialog = page.setNegativeButton(R.string.title_settings_back, (d, i) -> show()).show();
    }

    private interface Step { String adjust(int direction); }

    private void step(int title, Step step) {
        label(word(title));
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView value = new TextView(activity);
        value.setTextColor(WHITE);
        value.setTextSize(17);
        value.setGravity(Gravity.CENTER);
        value.setText(step.adjust(0));
        Button less = button("−", () -> value.setText(step.adjust(-1)));
        Button more = button("+", () -> value.setText(step.adjust(1)));
        less.setContentDescription("− " + word(title));
        more.setContentDescription("+ " + word(title));
        row.addView(less, dp(52), dp(48));
        row.addView(value, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
        row.addView(more, dp(52), dp(48));
        body.addView(row);
    }

    private void globals() {
        LauncherSettings draft = new LauncherSettings(PreferenceConfiguration.readPreferences(activity));
        AlertDialog.Builder page = page(word(R.string.xrl_global));
        step(R.string.title_resolution_list, dir -> {
            if (dir != 0) draft.resolution(dir);
            return draft.width + " × " + draft.height;
        });
        step(R.string.title_fps_list, dir -> {
            if (dir != 0) draft.rate(dir);
            return draft.fps + " FPS";
        });
        step(R.string.title_seekbar_bitrate, dir -> {
            if (dir != 0) draft.bitrate(dir);
            return draft.kbps / 1000f + " Mbps";
        });
        step(R.string.title_video_format, dir -> {
            if (dir != 0) draft.format(dir);
            return draft.codecName();
        });
        CheckBox reconnect = new CheckBox(activity);
        reconnect.setText(R.string.recovery_auto);
        reconnect.setChecked(draft.reconnect);
        CheckBox wake = new CheckBox(activity);
        wake.setText(R.string.recovery_wake);
        wake.setChecked(draft.wake);
        wake.setEnabled(draft.reconnect);
        reconnect.setOnCheckedChangeListener((button, checked) -> wake.setEnabled(checked));
        body.addView(reconnect);
        body.addView(wake);
        dialog = page.setPositiveButton(R.string.xrl_save, (d, i) -> {
            draft.reconnect = reconnect.isChecked();
            draft.wake = wake.isChecked();
            draft.apply(activity);
            show();
        }).setNegativeButton(android.R.string.cancel, (d, i) -> show()).show();
    }
}
