package com.limelight.binding.video;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.util.AtomicFile;

import com.limelight.R;
import com.limelight.calibration.StreamHealth;
import com.limelight.calibration.StreamHealth.Summary;
import com.limelight.calibration.StreamSample;
import com.limelight.nvstream.NvConnection;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.preferences.StreamProfile;
import com.limelight.preferences.XrProfile;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static com.limelight.binding.video.XrShared.*;

/** One Game, including retained XR resumes. No activity or connection in history. */
public final class DiagnosticSession {
    // Serialize reads, final saves and PC removal even across a rapid relaunch.
    private static final ScheduledThreadPoolExecutor WORK = new ScheduledThreadPoolExecutor(1,
            r -> new Thread(r, "Stream diagnostics"));
    static {
        WORK.setRemoveOnCancelPolicy(true);
        WORK.setKeepAliveTime(10, TimeUnit.SECONDS);
        WORK.allowCoreThreadTimeOut(true);
    }

    private final StreamHealth health;
    private final Context context;
    private final AtomicFile file;
    private static final int LIMIT = 8;
    private static final int VERSION = 1;
    private final ArrayList<Summary> history = new ArrayList<>();

    // Activity thread lifecycle. Epoch also invalidates a pending UI command.
    private ScheduledFuture<?> poll;
    private volatile int epoch;
    private volatile boolean closed;

    // XR thread owns the command serial. Published pixels stay untouched until
    // the synchronous GL upload acknowledges them on the worker.
    private volatile int serial;
    private boolean visible;
    private volatile DiagnosticPanel ready;
    private DiagnosticPanel panel;
    private boolean painting, dirty;
    private int page, index, paintedSerial;
    private boolean confirm;
    private int message;
    private String route;
    private long messageUntil;

    public DiagnosticSession(Context context, String host, int app, PreferenceConfiguration prefs,
                             StreamProfile.Base base) {
        this.context = context.getApplicationContext();
        file = XrProfile.name(host, app) == null ? null :
                new AtomicFile(new File(directory(this.context, host), Integer.toString(app)));
        health = new StreamHealth(prefs.width, prefs.height, prefs.fps, prefs.bitrate, prefs.videoFormat,
                prefs.framePacing, base, StreamProfile.saved(context, host, app));
    }

    private static File directory(Context context, String host) {
        return new File(context.getNoBackupFilesDir(), "stream_history_" + host);
    }

    public static void remove(Context context, String host) {
        if (XrProfile.name(host, 1) == null) return;
        Context app = context.getApplicationContext();
        WORK.execute(() -> {
            File dir = directory(app, host);
            File[] entries = dir.listFiles();
            if (entries != null) for (File f : entries) f.delete();
            dir.delete();
        });
    }

    public void start(NvConnection connection, XrRenderer renderer, int kbps, boolean retry, boolean held) {
        pause(false);
        if (closed) return;
        renderer.setDiagnostics(this);
        int token = epoch;
        WORK.execute(() -> {
            route = connection.route() == null ? null : connection.route().description();
            health.restart(kbps, retry, false);
        });
        if (held) return;
        poll = WORK.scheduleWithFixedDelay(() -> {
            if (epoch != token) return;
            StreamSample.Window w = connection.sample(SystemClock.elapsedRealtime());
            if (w == null || epoch != token) return;
            health.accept(w, renderer.videoDraws());
            if (page != 0 && (page != DIAG_HISTORY || message != 0)) draw();
        }, 0, 1, TimeUnit.SECONDS);
    }

    public void pause(boolean sleep) {
        epoch++;
        if (poll != null) poll.cancel(false);
        poll = null;
        WORK.execute(() -> {
            page = 0;
            if (sleep) health.restart(health.summary().kbps, false, true);
        });
    }

    public void finish() {
        if (closed) return;
        closed = true;
        pause(false);
        WORK.execute(() -> {
            Summary s = health.summary();
            if (file != null && s.ms > 0) {
                load();
                history.add(0, s);
                if (history.size() > LIMIT) history.remove(LIMIT);
                save();
            }
            ready = panel = null;
        });
    }

    // Returns a single staging sheet for this frame, or null. Only transitions
    // and actual presses enqueue work. No per-frame messages or bitmap churn.
    DiagnosticPanel frame(int state) {
        boolean open = state > 0 && !closed;
        if (visible != open || state > 1) {
            visible = open;
            int id = ++serial;
            int token = epoch;
            WORK.execute(() -> {
                if (id != serial || token != epoch || closed) return;
                if (!open) {
                    page = 0;
                    return;
                }
                if (state == 1) {
                    page = DIAG_VIDEO;
                    confirm = false;
                    index = message = 0;
                    if (panel == null) panel = new DiagnosticPanel(context);
                    panel.live();
                } else if (page != 0) {
                    action(state - 1);
                }
                paintedSerial = id;
                draw();
            });
        }
        DiagnosticPanel sheet = ready;
        if (sheet != null && (!open || sheet.serial != serial)) {
            uploaded();
            return null;
        }
        return sheet;
    }

    void uploaded() {
        ready = null;
        WORK.execute(() -> {
            painting = false;
            if (dirty) draw();
        });
    }

    private void draw() {
        dirty = page != 0 && !closed;
        if (painting || !dirty) return;
        dirty = false;
        if (SystemClock.elapsedRealtime() >= messageUntil) message = 0;
        panel.draw(page, health, history, index, confirm, message, file != null, route);
        panel.serial = paintedSerial;
        painting = true;
        ready = panel;
    }

    private void action(int action) {
        message = 0;
        if (action != DIAG_CLEAR) confirm = false;
        if (action >= DIAG_VIDEO && action <= DIAG_HISTORY) {
            page = action;
            index = 0;
            if (page == DIAG_HISTORY) load();
            if (page >= DIAG_ADVICE) panel.live();
        } else if (action == DIAG_COPY) {
            Summary s = page == DIAG_HISTORY ? history.get(index) : health.summary();
            message = copy(s.report()) ? R.string.diag_copied : R.string.diag_error;
        } else if (page != DIAG_HISTORY) {
            panel.inspect(action, health);
        } else if (action == DIAG_CLEAR && !history.isEmpty()) {
            if (confirm) {
                history.clear();
                index = 0;
                if (!save()) {
                    load();
                    message = R.string.diag_error;
                }
            }
            confirm = !confirm;
        } else if (action == DIAG_PREV && index > 0) index--;
        else if (action == DIAG_NEXT && index + 1 < history.size()) index++;
        messageUntil = SystemClock.elapsedRealtime() + 3000;
    }

    private boolean copy(String text) {
        try {
            ClipboardManager clipboard = (ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) return false;
            ClipData clip = ClipData.newPlainText("Moonlight XR", text);
            if (Build.VERSION.SDK_INT >= 24) {
                PersistableBundle extras = new PersistableBundle();
                extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                clip.getDescription().setExtras(extras);
            }
            clipboard.setPrimaryClip(clip);
            return true;
        } catch (RuntimeException denied) {
            return false;
        }
    }

    private void load() {
        history.clear();
        if (file == null) return;
        try (DataInputStream in = new DataInputStream(file.openRead())) {
            if (in.readInt() != VERSION) throw new IOException();
            int count = in.readUnsignedByte();
            if (count > LIMIT) throw new IOException();
            for (int i = 0; i < count; i++) history.add(Summary.read(in));
        } catch (IOException | SecurityException e) {
            history.clear();
            if (file.getBaseFile().exists()) message = R.string.diag_error;
        }
    }

    private boolean save() {
        FileOutputStream stream = null;
        try {
            stream = file.startWrite();
            DataOutputStream out = new DataOutputStream(stream);
            out.writeInt(VERSION);
            out.writeByte(history.size());
            for (Summary s : history) s.write(out);
            out.flush();
            file.finishWrite(stream);
            return true;
        } catch (IOException | SecurityException e) {
            if (stream != null) file.failWrite(stream);
            return false;
        }
    }
}
