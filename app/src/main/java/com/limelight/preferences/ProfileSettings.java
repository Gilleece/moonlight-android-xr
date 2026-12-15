package com.limelight.preferences;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceScreen;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.Game;
import com.limelight.R;
import com.limelight.preferences.StreamProfile.Editor;
import com.limelight.preferences.StreamProfile.Field;
import com.limelight.preferences.StreamProfile.Source;
import com.limelight.preferences.StreamProfile.Template;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

import static com.limelight.binding.video.XrShared.PAD_FIELDS;
import static com.limelight.binding.video.XrShared.PAD_ZONE_L;

/** Android game settings. Opening this page leaves the legacy VR snapshot alone. */
final class ProfileSettings {
    private final StreamSettings.SettingsFragment fragment;
    private final Activity activity;
    private final Editor editor;
    private final boolean deferred;
    private final EnumMap<Field, Preference> rows = new EnumMap<>(Field.class);
    private final Preference reset;

    ProfileSettings(StreamSettings.SettingsFragment fragment, String host, int id) {
        this.fragment = fragment;
        activity = fragment.getActivity();
        Intent intent = activity.getIntent();
        deferred = intent.getBooleanExtra(StreamSettings.EXTRA_PROFILE_DRAFT, false);
        StreamSettings settings = (StreamSettings)activity;
        editor = settings.pendingProfile != null ? settings.pendingProfile : StreamProfile.edit(activity, host, id, intent.getStringExtra(Game.EXTRA_APP_NAME),
                intent.getIntExtra(Game.EXTRA_CODEC_MASK, 0), intent.getBooleanExtra(Game.EXTRA_FOUR_K, false), false);
        if (deferred) settings.pendingProfile = editor;
        PreferenceScreen screen = fragment.getPreferenceManager().createPreferenceScreen(activity);
        fragment.setPreferenceScreen(screen);
        PreferenceCategory group = new PreferenceCategory(activity);
        group.setTitle(activity.getString(R.string.xrl_settings) + " · " + editor.name);
        screen.addPreference(group);
        if (editor.origin == StreamProfile.Base.UNAVAILABLE) {
            row(group, editor.draft.empty() ? R.string.cal_fallback : R.string.profile_fallback, null);
        }
        for (Field field : Field.values()) {
            rows.put(field, row(group, field.title, () -> choose(field)));
        }
        row(group, R.string.motion_mode, this::motion).setSummary(R.string.motion_hint);
        row(group, R.string.pad_title, this::gamepad).setSummary(R.string.pad_hint);
        row(group, R.string.profile_templates, this::templates);
        Preference copy = row(group, R.string.profile_copy, this::copy);
        if (editor.sources.isEmpty()) {
            copy.setSummary(R.string.profile_empty);
            copy.setEnabled(false);
        }
        reset = row(group, R.string.profile_reset, () -> confirm(R.string.profile_reset, null));
        reset.setSummary(R.string.profile_reset_hint);
        if (!deferred) row(group, R.string.xr_game_profile, () -> activity.startActivity(new Intent(activity, StreamSettings.class)
                .putExtra(XrProfile.EXTRA, XrProfile.name(host, id)).putExtra(Game.EXTRA_APP_NAME, editor.name)));
        refresh();
    }

    private Preference row(PreferenceCategory group, int title, Runnable action) {
        Preference pref = new Preference(activity);
        pref.setPersistent(false);
        pref.setTitle(title);
        pref.setSelectable(action != null);
        if (action != null) pref.setOnPreferenceClickListener(item -> {
            action.run();
            return true;
        });
        group.addPreference(pref);
        return pref;
    }

    private void refresh() {
        for (Field field : Field.values()) {
            String origin = editor.draft.get(field) == null
                    ? editor.inherited(activity, field) : activity.getString(R.string.profile_game);
            String summary = field.label(activity, editor.effective(field)) + " · " + origin;
            if (field == Field.INPUT) summary += "\n" + activity.getString(R.string.title_vr_gamepad_toggle)
                    + " · " + editor.shortcut(activity);
            rows.get(field).setSummary(summary);
        }
        reset.setEnabled(!editor.draft.empty());
    }

    private void change(Field field, String value) {
        editor.draft.set(field, value);
        if (!deferred) editor.save();
        refresh();
    }

    private void choose(Field field) {
        if (field == Field.BITRATE) {
            bitrate();
            return;
        }
        String current = editor.draft.get(field);
        List<String> options = new ArrayList<>(field.choices);
        if (current != null && !options.contains(current)) options.add(current);
        List<String> labels = new ArrayList<>();
        labels.add(activity.getString(R.string.profile_inherit) + " · " + editor.inherited(activity, field)
                + " · " + field.label(activity, editor.inheritedValue(field)));
        for (String value : options) labels.add(field.label(activity, value));
        if (field == Field.RESOLUTION) labels.add(activity.getString(R.string.custom_resolution));
        new AlertDialog.Builder(activity).setTitle(field.title)
                .setSingleChoiceItems(labels.toArray(new String[0]), options.indexOf(current) + 1, (d, i) -> {
                    d.dismiss();
                    if (i > options.size()) {
                        fragment.customResolution(editor.effective(field), value -> change(field, value));
                    } else change(field, i == 0 ? null : options.get(i - 1));
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void bitrate() {
        Field field = Field.BITRATE;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(24 * activity.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        TextView label = new TextView(activity);
        SeekBar slider = new SeekBar(activity);
        box.addView(label);
        box.addView(slider);
        slider.setMax(299);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
            public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                label.setText(field.label(activity, Integer.toString((progress + 1) * 500)));
            }
        });
        slider.setProgress(Integer.parseInt(editor.effective(field)) / 500 - 1);
        label.setText(field.label(activity, Integer.toString((slider.getProgress() + 1) * 500)));
        new AlertDialog.Builder(activity).setTitle(field.title).setView(box)
                .setMessage(editor.inherited(activity, field) + " · " + field.label(activity, editor.inheritedValue(field)))
                .setPositiveButton(android.R.string.ok, (d, i) ->
                        change(field, Integer.toString((slider.getProgress() + 1) * 500)))
                .setNeutralButton(R.string.profile_inherit, (d, i) -> change(field, null))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void motion() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        MotionProfile m = editor.motion;
        String[] labels = new String[m.count() + 2];
        for (int i = 0; i < m.count(); i++) {
            labels[i] = m.title(activity, i) + "  ·  " + m.label(activity, i, m.get(i));
        }
        labels[m.count()] = "↓ " + activity.getString(R.string.vr_secondary_bindings);
        labels[m.count() + 1] = activity.getString(R.string.vr_panel_reset);
        new AlertDialog.Builder(activity).setTitle(R.string.motion_mode).setItems(labels, (d, field) -> {
            if (field >= m.count()) {
                new AlertDialog.Builder(activity).setTitle(labels[field])
                        .setMessage(activity.getString(R.string.motion_mode) + " · " + editor.name)
                        .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                            if (field == m.count()) editor.importSecondary();
                            else m.reset();
                            if (!deferred) m.save();
                        }).setNegativeButton(android.R.string.cancel, null)
                        .setOnDismissListener(dialog -> motion()).show();
                return;
            }
            pick(m, field, this::motion);
        }).setNegativeButton(android.R.string.ok, null).show();
    }

    private void pick(ControllerSettings m, int field, Runnable reopen) {
        int[] options = m.choices(field);
        String[] names = new String[options.length];
        int current = 0;
        for (int i = 0; i < names.length; i++) {
            names[i] = m.label(activity, field, options[i]);
            if (m.get(field) == options[i]) current = i;
        }
        new AlertDialog.Builder(activity).setTitle(m.title(activity, field))
                .setSingleChoiceItems(names, current, (dialog, which) -> {
                    m.set(field, options[which]);
                    if (!deferred) m.save();
                    dialog.dismiss();
                }).setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener(dialog -> reopen.run()).show();
    }

    private void gamepad() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        PadProfile p = editor.pad;
        String[] labels = {activity.getString(R.string.pad_tune), activity.getString(R.string.pad_buttons),
                activity.getString(R.string.pad_export), activity.getString(R.string.pad_import),
                activity.getString(R.string.vr_panel_reset)};
        new AlertDialog.Builder(activity).setTitle(R.string.pad_title).setItems(labels, (d, i) -> {
            if (i < 2) {
                padFields(i == 1);
            } else if (i == 2) {
                Toast.makeText(activity, p.copy(activity) ? R.string.diag_copied : R.string.diag_error,
                        Toast.LENGTH_SHORT).show();
                gamepad();
            } else {
                PadProfile imported = i == 3 ? PadProfile.paste(activity) : null;
                if (i == 3 && imported == null) {
                    Toast.makeText(activity, R.string.pad_invalid, Toast.LENGTH_LONG).show();
                    gamepad();
                    return;
                }
                StringBuilder summary = new StringBuilder(editor.name);
                if (imported != null) {
                    summary.append("\n").append(activity.getString(R.string.pad_replace));
                    for (int j = 0; j < PAD_FIELDS; j++) summary.append("\n").append(padLabel(imported, j));
                }
                new AlertDialog.Builder(activity).setTitle(labels[i]).setMessage(summary)
                        .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                            if (imported == null) p.reset();
                            else p.replace(imported);
                            if (!deferred) p.save();
                        }).setNegativeButton(android.R.string.cancel, null)
                        .setOnDismissListener(dialog -> gamepad()).show();
            }
        }).setNegativeButton(android.R.string.ok, null).show();
    }

    private String padLabel(PadProfile p, int index) {
        return p.title(activity, index) + "  ·  " + p.label(activity, index, p.get(index));
    }

    private void padFields(boolean buttons) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        int first = buttons ? 0 : PAD_ZONE_L;
        String[] labels = new String[(buttons ? PAD_ZONE_L : PAD_FIELDS) - first];
        for (int i = 0; i < labels.length; i++) labels[i] = padLabel(editor.pad, first + i);
        new AlertDialog.Builder(activity).setTitle(buttons ? R.string.pad_buttons : R.string.pad_tune)
                .setItems(labels, (d, i) -> pick(editor.pad, first + i, () -> padFields(buttons)))
                .setNegativeButton(R.string.title_settings_back, (d, i) -> gamepad()).show();
    }

    private void templates() {
        Template[] templates = Template.values();
        String[] names = new String[templates.length];
        for (int i = 0; i < names.length; i++) names[i] = activity.getString(templates[i].title);
        new AlertDialog.Builder(activity).setTitle(R.string.profile_templates)
                .setItems(names, (d, i) -> confirm(templates[i].title, templates[i].profile()))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void copy() {
        String[] names = new String[editor.sources.size()];
        for (int i = 0; i < names.length; i++) {
            Source source = editor.sources.get(i);
            names[i] = source.title + " · #" + source.id;
        }
        new AlertDialog.Builder(activity).setTitle(R.string.profile_copy)
                .setItems(names, (d, i) -> confirm(R.string.profile_copy, editor.sources.get(i).profile))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void confirm(int title, StreamProfile profile) {
        String message = activity.getString(R.string.profile_reset_hint);
        if (profile != null) {
            StringBuilder summary = new StringBuilder(editor.name).append('\n');
            for (Field field : Field.values()) {
                String value = profile.get(field);
                summary.append('\n').append(activity.getString(field.title)).append(" · ")
                        .append(value == null ? activity.getString(R.string.profile_inherit) : field.label(activity, value));
            }
            message = summary.toString();
        }
        new AlertDialog.Builder(activity).setTitle(title).setMessage(message)
                .setPositiveButton(deferred ? android.R.string.ok : R.string.xrl_save, (d, i) -> {
                    editor.draft.replace(profile);
                    if (!deferred) editor.save();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }
}
