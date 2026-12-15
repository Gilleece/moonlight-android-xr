package com.limelight.preferences;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import com.limelight.R;
import com.limelight.calibration.PcCalibration;
import com.limelight.preferences.PreferenceConfiguration.FormatOption;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Sparse streaming overrides. Absence always means inherit, even after duplication. */
public final class StreamProfile {
    public enum Field {
        RESOLUTION(R.string.title_resolution_list, "640x360", "854x480", "1280x720", "1920x1080",
                "2560x1440", "3840x2160", "2560x1080", "3440x1440", "3840x1080"),
        FPS(R.string.title_fps_list, "30", "60", "72", "80", "90", "100", "120"),
        BITRATE(R.string.title_seekbar_bitrate, "5000", "10000", "15000", "20000", "30000",
                "40000", "50000", "65000", "80000", "100000", "150000"),
        CODEC(R.string.title_video_format, "AUTO", "FORCE_H264", "FORCE_HEVC", "FORCE_AV1"),
        PACING(R.string.title_frame_pacing, "0", "1", "2", "3"),
        INPUT(R.string.profile_input, "pointer", "gamepad", "motion");

        public final int title;
        public final List<String> choices;

        Field(int title, String... choices) {
            this.title = title;
            this.choices = Collections.unmodifiableList(Arrays.asList(choices));
        }

        boolean valid(String value) {
            if (value == null || value.length() > 16) return false;
            if (this == RESOLUTION) {
                String[] pair = value.split("x", -1);
                return pair.length == 2 && value.equals(PreferenceConfiguration.customResolution(pair[0], pair[1]));
            }
            if (this == BITRATE || this == FPS) {
                try {
                    int n = Integer.parseInt(value);
                    return value.equals(Integer.toString(n)) && (this == BITRATE
                            ? n >= 500 && n <= 150000 : n >= 30 && n <= 240);
                } catch (NumberFormatException ignored) {
                    return false;
                }
            }
            return choices.contains(value);
        }

        public String label(Context context, String value) {
            switch (this) {
                case RESOLUTION: return value.replace("x", " × ");
                case FPS: return value + " FPS";
                case BITRATE:
                    int rate = Integer.parseInt(value);
                    return (rate % 1000 == 0 ? Integer.toString(rate / 1000) : Float.toString(rate / 1000f))
                            + " " + context.getString(R.string.suffix_seekbar_bitrate_mbps);
                case CODEC:
                    switch (FormatOption.valueOf(value)) {
                        case FORCE_HEVC: return "HEVC";
                        case FORCE_AV1: return "AV1";
                        case FORCE_H264: return "H.264";
                        default: return context.getString(R.string.videoformat_auto);
                    }
                case PACING: return context.getResources().getStringArray(R.array.video_frame_pacing_names)[Integer.parseInt(value)];
                case INPUT: return context.getString("motion".equals(value) ? R.string.motion_mode : "gamepad".equals(value)
                        ? R.string.vr_toast_gamepad_mode : R.string.vr_toast_pointer_mode);
                default: throw new AssertionError();
            }
        }
    }

    private final EnumMap<Field, String> values = new EnumMap<>(Field.class);

    public String get(Field field) {
        return values.get(field);
    }

    public void set(Field field, String value) {
        if (value == null) values.remove(field);
        else if (field.valid(value)) values.put(field, value);
        else throw new IllegalArgumentException(field.name());
    }

    public void replace(StreamProfile source) {
        if (source == this) return;
        values.clear();
        if (source != null) values.putAll(source.values);
    }

    public boolean empty() {
        return values.isEmpty();
    }

    // Only called on the launch copy, after checking the selected SDR snapshot.
    // A different resolution or rate must never recalculate an inherited bitrate.
    public void apply(PreferenceConfiguration config) {
        String size = get(Field.RESOLUTION);
        if (size != null) {
            int x = size.indexOf('x');
            config.width = Integer.parseInt(size.substring(0, x));
            config.height = Integer.parseInt(size.substring(x + 1));
        }
        if (get(Field.FPS) != null) config.fps = Integer.parseInt(get(Field.FPS));
        if (get(Field.BITRATE) != null) config.bitrate = Integer.parseInt(get(Field.BITRATE));
        if (get(Field.CODEC) != null) config.videoFormat = FormatOption.valueOf(get(Field.CODEC));
        if (get(Field.PACING) != null) config.framePacing = Integer.parseInt(get(Field.PACING));
        if (get(Field.INPUT) != null) config.startupInput(get(Field.INPUT));
    }

    static String value(PreferenceConfiguration config, Field field) {
        switch (field) {
            case RESOLUTION: return config.width + "x" + config.height;
            case FPS: return Integer.toString(config.fps);
            case BITRATE: return Integer.toString(config.bitrate);
            case CODEC: return config.videoFormat.name();
            case PACING: return Integer.toString(config.framePacing);
            case INPUT: return config.startMotion ? "motion" : config.startGamepad ? "gamepad" : "pointer";
            default: throw new AssertionError();
        }
    }

    public enum Template {
        COMPETITIVE(R.string.cal_competitive, "1920x1080", "90", "24000", "0"),
        BALANCED(R.string.vr_panel_balanced, "2560x1440", "60", "30000", "1"),
        QUALITY(R.string.cal_quality, "3840x2160", "60", "65000", "1");

        public final int title;
        private final String size, fps, bitrate, pacing;

        Template(int title, String size, String fps, String bitrate, String pacing) {
            this.title = title;
            this.size = size;
            this.fps = fps;
            this.bitrate = bitrate;
            this.pacing = pacing;
        }

        // Templates are starting points. Leave the codec and controls inherited.
        public StreamProfile profile() {
            StreamProfile p = new StreamProfile();
            p.set(Field.RESOLUTION, size);
            p.set(Field.FPS, fps);
            p.set(Field.BITRATE, bitrate);
            p.set(Field.PACING, pacing);
            return p;
        }
    }

    public static final class Source {
        public final int id;
        public final String title;
        public final StreamProfile profile;

        Source(int id, String title, StreamProfile profile) {
            this.id = id;
            this.title = title;
            this.profile = profile;
        }
    }

    // Keep the VR file untouched. Android's legacy VR preference screen may write
    // XML defaults for unrelated keys and its Remove action clears that whole file.
    static SharedPreferences store(Context context, String uuid) {
        return context.getSharedPreferences("stream_games_" + uuid, Context.MODE_PRIVATE);
    }

    public static void remove(Context context, String uuid) {
        if (XrProfile.name(uuid, 1) != null) store(context, uuid).edit().clear().apply();
    }

    // The library needs a badge per visible cover, not a copy of the whole store.
    public static boolean saved(Context context, String uuid, int id) {
        return XrProfile.name(uuid, id) != null && store(context, uuid).contains(id + ".name");
    }

    public static StreamProfile load(Context context, String uuid, int id) {
        if (XrProfile.name(uuid, id) == null) return new StreamProfile();
        return read(store(context, uuid).getAll(), id);
    }

    static StreamProfile read(Map<String, ?> data, int id) {
        StreamProfile result = new StreamProfile();
        for (Field field : Field.values()) {
            Object value = data.get(id + "." + field.name());
            if (value instanceof String && field.valid((String)value)) result.values.put(field, (String)value);
        }
        return result;
    }

    static List<Source> sources(Map<String, ?> data, int target) {
        List<Source> list = new ArrayList<>();
        for (Map.Entry<String, ?> entry : data.entrySet()) {
            if (!entry.getKey().endsWith(".name") || !(entry.getValue() instanceof String)) continue;
            String key = entry.getKey();
            try {
                int id = Integer.parseInt(key.substring(0, key.length() - 5));
                if (id <= 0 || id == target || !key.equals(id + ".name")) continue;
                StreamProfile profile = read(data, id);
                if (!profile.empty()) list.add(new Source(id, (String)entry.getValue(), profile));
            } catch (NumberFormatException ignored) {}
        }
        Collections.sort(list, (a, b) -> a.title.compareToIgnoreCase(b.title));
        return list;
    }

    void save(SharedPreferences prefs, int id, String title) {
        SharedPreferences.Editor edit = prefs.edit();
        // putString(key, null) removes the key in the same atomic edit.
        for (Field field : Field.values()) edit.putString(id + "." + field.name(), get(field));
        edit.putString(id + ".name", empty() ? null : title).apply();
    }

    public enum Base { GLOBAL, PC, UNAVAILABLE }

    private static Base defaults(Activity activity, PreferenceConfiguration config, String host,
                                 int codecMask, boolean fourK) {
        PcCalibration calibration = PcCalibration.open(activity, host);
        if (calibration == null || calibration.selected() == null) return Base.GLOBAL;
        return calibration.resolve(activity, config, codecMask, fourK) ? Base.PC : Base.UNAVAILABLE;
    }

    public static Base resolve(Activity activity, PreferenceConfiguration config, String host,
                               int id, int codecMask, boolean fourK) {
        Base base = defaults(activity, config, host, codecMask, fourK);
        load(activity, host, id).apply(config);
        return base;
    }

    public static Editor edit(Activity activity, String host, int id, String name,
                              int codecMask, boolean fourK, boolean immersive) {
        PreferenceConfiguration config = PreferenceConfiguration.readPreferences(activity,
                XrProfile.forGame(activity, host, id));
        if (immersive) config.enableVrMode = true;
        Base base = defaults(activity, config, host, codecMask, fourK);
        return new Editor(activity, host, id, name, config, base);
    }

    /** A disconnected draft shared by both editors. Never initialise from a live session. */
    public static final class Editor {
        private final SharedPreferences store;
        private final PreferenceConfiguration base;
        private final int id;
        public final String name;
        public final StreamProfile draft;
        public final MotionProfile motion;
        public final PadProfile pad;
        public final Base origin;
        public final List<Source> sources;

        private Editor(Context context, String host, int id, String name, PreferenceConfiguration base, Base origin) {
            if (XrProfile.name(host, id) == null) throw new IllegalArgumentException();
            this.id = id;
            this.name = name == null || name.trim().isEmpty() ? "#" + id : name;
            this.base = base;
            this.origin = origin;
            store = store(context, host);
            Map<String, ?> data = store.getAll();
            draft = read(data, id);
            pad = new PadProfile(store, id, data.get(id + ".pad"));
            motion = new MotionProfile(store, id, data.get(id + ".motion"));
            sources = sources(data, id);
        }

        public String inheritedValue(Field field) {
            return value(base, field);
        }

        public String effective(Field field) {
            return draft.get(field) == null ? inheritedValue(field) : draft.get(field);
        }

        public String inherited(Context context, Field field) {
            return context.getString(origin == Base.PC && field != Field.PACING && field != Field.INPUT
                    ? R.string.profile_pc : R.string.xrl_global);
        }

        public String shortcut(Context context) {
            return context.getResources().getStringArray(R.array.vr_gamepad_toggle_names)[base.vrGamepadToggle];
        }

        public void importSecondary() {
            motion.importSecondary(base.vrSettings);
        }

        public void save() {
            draft.save(store, id, name);
            motion.save();
            pad.save();
        }
    }
}
