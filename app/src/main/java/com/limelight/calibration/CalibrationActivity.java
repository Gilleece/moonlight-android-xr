package com.limelight.calibration;

import static com.limelight.ui.MoonColors.*;

import com.limelight.wired.WiredLink;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.limelight.Game;
import com.limelight.R;
import com.limelight.calibration.Calibration.Limit;
import com.limelight.calibration.Calibration.Preset;
import com.limelight.calibration.Calibration.Trial;
import com.limelight.ui.StreamView;
import com.limelight.utils.UiHelper;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Paired PC panel. Only explicit Apply or Reset actions change stream defaults. */
public final class CalibrationActivity extends Activity implements CalibrationRun.Listener {
    private static final int TEXT = WHITE, ACCENT = LAVENDER, WARN = GOLD;
    private PcCalibration store;
    private LinearLayout body;
    private List<Trial> visibleResults;
    private int visibleError;
    private CalibrationRun run;
    private boolean cancelling, started;
    private TextView status;
    private ProgressBar bar;
    private Button cancel;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        UiHelper.setLocale(this);
        store = PcCalibration.open(this, getIntent().getStringExtra(Game.EXTRA_PC_UUID), WiredLink.dedicated(getIntent()));
        if (store == null) {
            finish();
            return;
        }
        show(store.load(), 0);
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (run == null && visibleResults != null) show(visibleResults, visibleError);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void page(boolean scroll) {
        LinearLayout window = column();
        window.setFitsSystemWindows(true);
        window.setBackgroundColor(NAVY);
        LinearLayout root = column();
        window.addView(root, new LinearLayout.LayoutParams(-1, -1));
        root.setPadding(dp(20), dp(10), dp(20), dp(8));
        TextView heading = text(root, (WiredLink.dedicated(getIntent()) ? "USB  ·  " : "") + getString(R.string.cal_title) + "  ·  "
                + getIntent().getStringExtra(Game.EXTRA_PC_NAME), 21, TEXT);
        heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        body = column();
        if (scroll) {
            ScrollView view = new ScrollView(this);
            view.setFocusableInTouchMode(false);
            view.addView(body);
            root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
            button(root, R.string.title_settings_back, v -> finish());
        } else {
            root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        setContentView(window);
    }

    private GradientDrawable rounded(int colour, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(colour);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout panel = column();
        panel.setBackground(rounded(TILE, 12));
        panel.setPadding(dp(16), dp(8), dp(16), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) {
            lp.width = 0;
            lp.height = -1;
            lp.weight = 1;
            if (parent.getChildCount() > 0) lp.setMarginStart(dp(10));
        }
        lp.topMargin = dp(10);
        parent.addView(panel, lp);
        return panel;
    }

    private TextView text(LinearLayout parent, String message, int size, int colour) {
        TextView view = new TextView(this);
        view.setText(message);
        view.setTextColor(colour);
        view.setTextSize(size);
        view.setPadding(0, dp(5), 0, dp(5));
        if (size >= 18) view.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(view);
        return view;
    }

    private Button button(LinearLayout parent, int label, View.OnClickListener action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        boolean primary = label == R.string.cal_apply || label == R.string.cal_start;
        button.setTextColor(primary ? NAVY : TEXT);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_focused}, rounded(primary ? 0xffffffff : ACTIVE, 8));
        background.addState(new int[]{}, rounded(primary ? ACCENT : HOVER, 8));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40ffffff), background, null));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setMinHeight(dp(48));
        button.setOnClickListener(action);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(8);
        parent.addView(button, layout);
        return button;
    }

    private static int name(Preset preset) {
        switch (preset) {
            case COMPETITIVE: return R.string.cal_competitive;
            case BALANCED: return R.string.vr_panel_balanced;
            default: return R.string.cal_quality;
        }
    }

    private static int reason(Limit limit) {
        switch (limit) {
            case HOST: return R.string.cal_host;
            case DEVICE: return R.string.cal_device;
            case FAILED: return R.string.cal_failed;
            case CHANGED: return R.string.cal_changed;
            case SAMPLES: return R.string.cal_samples;
            case LATENCY: return R.string.cal_latency;
            case PACKETS: return R.string.cal_packets;
            case NETWORK: return R.string.cal_network;
            case DECODE: return R.string.cal_decode;
            case DELIVERY: return R.string.cal_delivery;
            default: return R.string.cal_good;
        }
    }

    private String mode(Mode m) {
        return mode(m, false);
    }

    private String mode(Mode m, boolean split) {
        return m.width + "×" + m.height + "  ·  " + m.fps + " FPS" + (split ? "\n" : "  ·  ")
                + m.kbps / 1000 + " Mbps  ·  " + m.codec.label;
    }

    private static String number(double value) {
        return value < 0 ? "–" : String.format(Locale.getDefault(), "%.2f", value);
    }

    private String measured(Trial t) {
        return getString(R.string.cal_received) + "  " + t.width + "×" + t.height + "  ·  "
                + t.codec.label + "  ·  " + number(t.received) + " FPS  ·  " + number(t.kbps / 1000)
                + " Mbps\n" + getString(R.string.cal_decoded) + "  " + number(t.decoded) + " FPS";
    }

    private String metrics(Trial t) {
        return "RTT " + number(t.rtt) + " ms  ·  " + getString(R.string.cal_variation) + " " + number(t.variation)
                + " ms  ·  " + getString(R.string.cal_decoded) + " " + number(t.decodeMs) + " ms\n"
                + getString(R.string.cal_loss) + "  " + number(t.packetLoss) + "% / " + number(t.frameLoss) + "%";
    }

    private void show(List<Trial> trials, int error) {
        visibleResults = trials;
        visibleError = error;
        page(true);
        if (error != 0) text(body, getString(error), 17, WARN);
        Mode active = store.selected();
        if (active != null) {
            LinearLayout current = card(body);
            text(current, getString(R.string.cal_active) + "  ·  " + getString(name(store.preset())), 18, ACCENT);
            text(current, mode(active) + "  ·  SDR", 16, TEXT);
            button(current, R.string.cal_global, v -> {
                store.useGlobal();
                show(store.load(), 0);
            });
        }
        boolean success = Calibration.best(trials, Preset.BALANCED) != null;
        if (!trials.isEmpty() && !success) text(body, getString(R.string.cal_empty), 17, WARN);
        if (!trials.isEmpty()) {
            if (success) text(body, DateFormat.getDateTimeInstance().format(new Date(store.date())), 14, MUTED);
            text(body, getString(R.string.cal_note), 16, MUTED);
        }
        TextView details = new TextView(this);
        if (success) {
            Configuration config = getResources().getConfiguration();
            boolean wide = config.screenWidthDp >= 840 && config.fontScale <= 1.1f;
            LinearLayout choices = column();
            if (wide) choices.setOrientation(LinearLayout.HORIZONTAL);
            body.addView(choices);
            for (Preset preset : Preset.values()) {
                Trial best = Calibration.best(trials, preset);
                LinearLayout option = card(choices);
                text(option, getString(name(preset)), 19, ACCENT);
                TextView explanation = text(option, getString(preset == Preset.COMPETITIVE ? R.string.pacing_latency :
                        preset == Preset.BALANCED ? R.string.cal_balance : R.string.cal_detail), 15, MUTED);
                if (wide) explanation.setMinLines(2);
                text(option, mode(best.request, wide), 18, TEXT);
                text(option, getString(R.string.cal_received) + "  " + number(best.kbps / 1000)
                        + " Mbps\nRTT " + number(best.rtt) + " ms  ·  " + getString(R.string.cal_decoded)
                        + " " + number(best.decodeMs) + " ms", 14, MUTED);
                if (wide) option.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1));
                button(option, R.string.cal_apply, v -> {
                    store.select(preset, best);
                    show(store.load(), 0);
                });
            }
            button(body, R.string.applist_menu_details, v -> {
                ScrollView scroll = (ScrollView) body.getParent();
                scroll.smoothScrollTo(0, details.getTop());
            });
        }
        LinearLayout instructions = card(body);
        text(instructions, getString(R.string.cal_guide), 16, TEXT);
        button(instructions, R.string.cal_start, v -> start());
        if (active != null || store.date() != 0) {
            button(body, R.string.vr_panel_reset, v -> new AlertDialog.Builder(this)
                    .setMessage(R.string.cal_reset).setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.vr_panel_reset, (d, which) -> {
                        store.reset();
                        show(store.load(), 0);
                    }).show());
        }
        if (trials.isEmpty()) return;
        details.setText(R.string.title_details);
        details.setTextColor(TEXT);
        details.setTextSize(20);
        details.setPadding(0, dp(12), 0, 0);
        body.addView(details);
        for (Trial trial : trials) {
            LinearLayout row = card(body);
            text(row, mode(trial.request), 17, TEXT);
            text(row, getString(reason(trial.limit)), 16, trial.limit == Limit.GOOD ? ACCENT : WARN);
            if (trial.codec != null) {
                text(row, measured(trial), 15, TEXT);
                text(row, metrics(trial), 14, MUTED);
            }
        }
    }

    private void start() {
        if (ActivityManager.isUserAMonkey()) return;
        page(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        cancelling = started = false;
        status = text(body, getString(R.string.applist_connect_msg), 18, ACCENT);
        status.setGravity(Gravity.CENTER);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        body.addView(bar);
        StreamView preview = new StreamView(this);
        preview.setDesiredAspectRatio(16.0 / 9);
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(-1, 0, 1);
        space.gravity = Gravity.CENTER;
        body.addView(preview, space);
        cancel = button(body, android.R.string.cancel, v -> stopTest());
        cancel.requestFocus();
        run = new CalibrationRun(this, preview.getHolder(), this);
        CalibrationRun owner = run;
        // Also recover if the window never gets a usable surface.
        preview.postDelayed(() -> {
            if (run == owner && !started) finished(store.load(), R.string.cal_failed);
        }, 8000);
        preview.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder holder) {
                if (run == owner && !started && !cancelling) {
                    started = true;
                    new Thread(owner, "Streaming calibration").start();
                }
            }
            @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}
            @Override public void surfaceDestroyed(SurfaceHolder holder) {
                if (run == owner) stopTest();
            }
        });
    }

    private void stopTest() {
        if (run == null || cancelling) return;
        cancelling = true;
        cancel.setEnabled(false);
        bar.setIndeterminate(true);
        status.setText(R.string.applist_quit_app);
        run.cancel();
        if (!started) body.post(() -> finished(store.load(), 0));
    }

    @Override protected void onStop() {
        stopTest();
        super.onStop();
    }

    @Override public void progress(Mode request, int index, int total, int second) {
        if (cancelling || run == null) return;
        bar.setIndeterminate(false);
        bar.setMax(total * CalibrationRun.SECONDS);
        bar.setProgress((index - 1) * CalibrationRun.SECONDS + second);
        String phase = second == 0 ? getString(R.string.applist_connect_msg)
                : String.format(Locale.getDefault(), "%d / %d s", second, CalibrationRun.SECONDS);
        status.setText(String.format(Locale.getDefault(), "%d / %d     %s     %s", index, total, mode(request), phase));
    }

    @Override public void finished(List<Trial> results, int error) {
        run = null;
        if (isFinishing() || isDestroyed()) return;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        store.save(results, cancelling, error);
        if (cancelling || error != 0) {
            show(store.load(), cancelling ? 0 : error);
        } else {
            show(results, 0);
        }
    }
}
