package com.limelight.calibration;

import com.limelight.wired.WiredLink;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.view.Display;

import com.limelight.binding.video.MediaCodecDecoderRenderer;
import com.limelight.binding.video.MediaCodecHelper;
import com.limelight.calibration.Calibration.Preset;
import com.limelight.calibration.Calibration.Trial;
import com.limelight.preferences.GlPreferences;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.preferences.XrDisplayRates;

import java.util.ArrayList;
import java.util.List;

/** An applied preset is a snapshot. A later report must never silently retune a PC. */
public final class PcCalibration {
    private static final String SELECTION = "selection";
    private static final String REPORT = "report1";
    private static final String DATE = "date";
    private final SharedPreferences data;

    static String name(String uuid) {
        return uuid != null && uuid.matches("[a-zA-Z0-9_-]{1,128}") ? "stream_pc_" + uuid : null;
    }

    public static PcCalibration open(Context context, String uuid) {
        return open(context, uuid, WiredLink.get(uuid) != null);
    }

    static String name(String uuid, boolean usb) {
        String key = name(uuid);
        return key == null || !usb ? key : "stream_usb_" + uuid;
    }

    public static PcCalibration open(Context context, String uuid, boolean usb) {
        String key = name(uuid, usb);
        return key == null ? null : new PcCalibration(context.getSharedPreferences(key, Context.MODE_PRIVATE));
    }

    PcCalibration(SharedPreferences data) {
        this.data = data;
    }

    public void reset() {
        data.edit().clear().apply();
    }

    public void useGlobal() {
        data.edit().remove(SELECTION).apply();
    }

    public Mode recommendation(Preset preset) {
        Trial trial = Calibration.best(load(), preset);
        return trial == null ? null : trial.request;
    }

    public void applyRecommendation(Preset preset) {
        Trial trial = Calibration.best(load(), preset);
        if (trial != null) select(preset, trial);
    }

    void select(Preset preset, Trial result) {
        if (result.limit != Calibration.Limit.GOOD) return;
        data.edit().putString(SELECTION, preset.name() + ":" + result.request.encode()).apply();
    }

    public Mode selected() {
        try {
            String[] selection = data.getString(SELECTION, "").split(":");
            if (selection.length != 2) return null;
            Preset.valueOf(selection[0]);
            return Mode.parse(selection[1]);
        } catch (IllegalArgumentException | ClassCastException badValue) {
            return null;
        }
    }

    public Preset preset() {
        return selected() == null ? null : Preset.valueOf(data.getString(SELECTION, "").split(":")[0]);
    }

    long date() {
        return data.getLong(DATE, 0);
    }

    void save(List<Trial> trials, boolean cancelled, int error) {
        if (cancelled || error != 0) return;
        if (Calibration.best(trials, Preset.BALANCED) == null) return;
        StringBuilder report = new StringBuilder();
        for (Trial t : trials) {
            if (t.limit == null) return;
            report.append(t.request.encode()).append(':').append(t.limit);
            if (t.codec != null) {
                report.append(':').append(t.codec).append(':').append(t.width).append(':').append(t.height)
                        .append(':').append(t.fps).append(':').append(t.received).append(':').append(t.decoded)
                        .append(':').append(t.kbps).append(':').append(t.rtt).append(':').append(t.variation)
                        .append(':').append(t.frameLoss).append(':').append(t.packetLoss).append(':').append(t.decodeMs)
                        .append(':').append(t.worstFps);
            }
            report.append('\n');
        }
        data.edit().putString(REPORT, report.toString()).putLong(DATE, System.currentTimeMillis()).apply();
    }

    List<Trial> load() {
        List<Trial> trials = new ArrayList<>();
        try {
            String report = data.getString(REPORT, "");
            if (report.isEmpty()) return trials;
            for (String row : report.split("\n")) {
                String[] v = row.split(":");
                Trial t = new Trial(Mode.parse(v[0]));
                t.limit = Calibration.Limit.valueOf(v[1]);
                if (v.length > 2 || t.limit == Calibration.Limit.GOOD) {
                    t.codec = Mode.Codec.valueOf(v[2]);
                    t.width = Integer.parseInt(v[3]);
                    t.height = Integer.parseInt(v[4]);
                    t.fps = Integer.parseInt(v[5]);
                    t.received = Double.parseDouble(v[6]);
                    t.decoded = Double.parseDouble(v[7]);
                    t.kbps = Double.parseDouble(v[8]);
                    t.rtt = Double.parseDouble(v[9]);
                    t.variation = Double.parseDouble(v[10]);
                    t.frameLoss = Double.parseDouble(v[11]);
                    t.packetLoss = Double.parseDouble(v[12]);
                    t.decodeMs = Double.parseDouble(v[13]);
                    t.worstFps = Double.parseDouble(v[14]);
                }
                trials.add(t);
            }
        } catch (RuntimeException badReport) {
            trials.clear();
        }
        return trials;
    }

    static int maxRate(Activity activity, boolean vr) {
        int rate = vr ? XrDisplayRates.highestRemembered(activity) : 0;
        if (rate == 0) {
            Display display = activity.getWindowManager().getDefaultDisplay();
            rate = Math.round(display.getRefreshRate());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                for (Display.Mode m : display.getSupportedModes()) rate = Math.max(rate, Math.round(m.getRefreshRate()));
            }
        }
        return Math.max(30, Math.min(120, rate));
    }

    public boolean resolve(Activity activity, PreferenceConfiguration prefs, int mask, boolean fourK) {
        Mode mode = selected();
        if (mode == null) return true;
        MediaCodecHelper.initialize(activity, GlPreferences.readPreferences(activity).glRenderer);
        return resolve(mode, prefs, mask, fourK, maxRate(activity, prefs.enableVrMode),
                MediaCodecDecoderRenderer::canDecode);
    }

    static boolean resolve(Mode mode, PreferenceConfiguration prefs, int mask, boolean fourK, int maxRate,
                           Calibration.Support support) {
        if (mode == null) return true;
        if (!mode.supported(mask, fourK, maxRate) || !support.canDecode(mode)) return false;
        mode.apply(prefs);
        return true;
    }
}
