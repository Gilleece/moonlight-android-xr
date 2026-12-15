package com.limelight.calibration;

import com.limelight.wired.StreamRoute;
import com.limelight.wired.WiredLink;
import android.app.Activity;
import android.content.Intent;
import android.os.SystemClock;
import android.view.SurfaceHolder;

import com.limelight.Game;
import com.limelight.R;
import com.limelight.binding.PlatformBinding;
import com.limelight.binding.video.MediaCodecDecoderRenderer;
import com.limelight.binding.video.MediaCodecHelper;
import com.limelight.calibration.Calibration.Limit;
import com.limelight.calibration.Calibration.Trial;
import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.NvConnectionListener;
import com.limelight.nvstream.StreamConfiguration;
import com.limelight.nvstream.av.audio.AudioRenderer;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.LimelightCryptoProvider;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.GlPreferences;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.utils.DesktopLaunch;

import java.io.ByteArrayInputStream;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

final class CalibrationRun implements Runnable {
    interface Listener {
        void progress(Mode request, int index, int total, int second);
        void finished(List<Trial> results, int error);
    }

    static final int WARMUP = 2;
    static final int SECONDS = WARMUP + 6;

    private final Activity activity;
    private final SurfaceHolder surface;
    private final Listener listener;
    private final String uuid;
    private volatile boolean cancelled;
    private volatile NvConnection connection;
    private int desktopId;
    private boolean launched;

    CalibrationRun(Activity activity, SurfaceHolder surface, Listener listener) {
        this.activity = activity;
        this.surface = surface;
        this.listener = listener;
        uuid = activity.getIntent().getStringExtra(Game.EXTRA_PC_UUID);
    }

    void cancel() {
        cancelled = true;
        NvConnection active = connection;
        if (active != null) active.cancelProbe();
    }

    static boolean allowed(String uuid, ComputerDetails host, int desktopId, boolean launched) {
        return uuid.equals(host.uuid) && host.pairState == PairingManager.PairState.PAIRED
                && ((!host.busy && host.runningGameId == 0) || (launched && desktopId != 0 && host.runningGameId == desktopId));
    }

    @Override
    public void run() {
        List<Trial> results = new ArrayList<>();
        int error;
        try {
            error = test(results);
        } catch (Exception e) {
            error = R.string.cal_failed;
        }
        int message = error;
        activity.runOnUiThread(() -> listener.finished(results, message));
    }

    private int test(List<Trial> results) throws Exception {
        Intent i = activity.getIntent();
        String host = i.getStringExtra(Game.EXTRA_HOST);
        String uniqueId = i.getStringExtra(Game.EXTRA_UNIQUEID);
        byte[] der = i.getByteArrayExtra(Game.EXTRA_SERVER_CERT);
        if (host == null || der == null || uniqueId == null) return R.string.cal_failed;
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
        ComputerDetails.AddressTuple address = new ComputerDetails.AddressTuple(host, i.getIntExtra(Game.EXTRA_PORT, 0));
        int https = i.getIntExtra(Game.EXTRA_HTTPS_PORT, 0);
        WiredLink link = WiredLink.get(uuid);
        if (WiredLink.dedicated(i)) {
            StreamRoute route = link == null ? null : link.usb();
            if (route == null) return R.string.usb_missing;
            address = route;
            https = route.httpsPort;
        }
        LimelightCryptoProvider crypto = PlatformBinding.getCryptoProvider(activity);
        NvHTTP http = new NvHTTP(address, https, uniqueId, cert, crypto);
        String info = http.getServerInfo(true);
        ComputerDetails pc = http.getComputerDetails(info);
        if (!allowed(uuid, pc, 0, false)) return pc.busy || pc.runningGameId != 0 ? R.string.cal_busy : R.string.cal_failed;
        if (cancelled) return 0;
        NvApp desktop = DesktopLaunch.findDesktop(http.getAppList());
        if (desktop == null || desktop.getAppId() == 0) return R.string.cal_desktop;
        desktopId = desktop.getAppId();
        String gl = GlPreferences.readPreferences(activity).glRenderer;
        MediaCodecHelper.initialize(activity, gl);
        PreferenceConfiguration prefs = PreferenceConfiguration.readPreferences(activity);
        int rate = PcCalibration.maxRate(activity, prefs.enableVrMode);
        results.addAll(Calibration.plan(pc.codecMask, pc.fourK, rate, MediaCodecDecoderRenderer::canDecode, WiredLink.dedicated(i)));
        int count = 0;
        for (Trial t : results) if (t.limit == null) count++;
        int index = 0;
        prefs.enableVrMode = prefs.enableGlRenderPath = prefs.enablePerfOverlay = false;
        prefs.framePacing = PreferenceConfiguration.FRAME_PACING_MIN_LATENCY;
        for (Trial t : results) {
            if (cancelled) return 0;
            if (WiredLink.dedicated(i) && address != link.usb()) return R.string.usb_lost;
            if (t.limit != null) continue;
            if (!surface.getSurface().isValid()) return R.string.cal_failed;
            Mode mode = t.request;
            mode.apply(prefs);
            Pass pass = new Pass(t, ++index, count);
            pass.update(0);
            MediaCodecDecoderRenderer decoder = new MediaCodecDecoderRenderer(activity, prefs,
                    e -> pass.disconnected = true, activity.getSharedPreferences("DecoderTombstone", 0)
                    .getInt("CrashCount", 0), false, false, gl, text -> {});
            pass.decoder = decoder;
            decoder.measureInto(pass.sample, true);
            decoder.setRenderTarget(surface);
            StreamConfiguration config = Mode.videoSettings(prefs, mode.fps,
                    mode.codec.format | MoonBridge.VIDEO_FORMAT_H264)
                    .setApp(desktop).setEnableSops(false).enableLocalAudioPlayback(true)
                    .setMaxPacketSize(1392).setRemoteConfiguration(StreamConfiguration.STREAM_CFG_AUTO)
                    .setClientRefreshRateX100(mode.fps * 100)
                    .setColorSpace(decoder.getPreferredColorSpace()).setColorRange(decoder.getPreferredColorRange())
                    .build();
            connection = new NvConnection(activity.getApplicationContext(), address, https, uniqueId, config, crypto, cert);
            if (cancelled) return 0;
            NvConnection.ProbeResult result = connection.probe(pass, decoder, pass, pass);
            connection = null;
            if (WiredLink.dedicated(i) && address != link.usb()) return R.string.usb_lost;
            if (cancelled) return 0;
            if (result == NvConnection.ProbeResult.BUSY || pass.busy) return R.string.cal_busy;
            if (result == NvConnection.ProbeResult.REFUSED || pass.disconnected) return R.string.cal_failed;
            launched = true;
            if (result == NvConnection.ProbeResult.FAILED) t.limit = Limit.FAILED;
        }
        return 0;
    }

    /** No controller input or local audio playback during the preview. */
    private final class Pass implements NvConnection.Probe, NvConnectionListener, AudioRenderer {
        final StreamSample sample = new StreamSample();
        final Trial trial;
        final int index, count;
        MediaCodecDecoderRenderer decoder;
        volatile boolean disconnected;
        boolean busy;

        Pass(Trial trial, int index, int count) {
            this.trial = trial;
            this.index = index;
            this.count = count;
        }

        void update(int second) {
            activity.runOnUiThread(() -> listener.progress(trial.request, index, count, second));
        }

        @Override public boolean allow(ComputerDetails host) {
            if (!allowed(uuid, host, desktopId, launched)) {
                busy = host.busy || host.runningGameId != 0;
                return false;
            }
            return !cancelled && trial.request.supported(host.codecMask, host.fourK, Integer.MAX_VALUE);
        }

        @Override public void measure() {
            try {
                collect();
            } finally {
                decoder.prepareForStop();
            }
        }

        private void collect() {
            long start = SystemClock.elapsedRealtime();
            List<StreamSample.Window> windows = new ArrayList<>();
            for (int second = 1; second <= SECONDS; second++) {
                long until = start + second * 1000L;
                while (SystemClock.elapsedRealtime() < until) {
                    if (cancelled || disconnected) return;
                    SystemClock.sleep(50);
                }
                if (cancelled || disconnected) return;
                if (second >= WARMUP) {
                    windows.add(sample.take(SystemClock.elapsedRealtime() - start,
                            MoonBridge.getEstimatedRttInfo(), MoonBridge.getVideoPackets()));
                }
                update(second);
            }
            trial.measure(windows);
        }

        @Override public void connectionTerminated(int errorCode) { disconnected = true; }
        @Override public void stageStarting(String stage) {}
        @Override public void stageComplete(String stage) {}
        @Override public void stageFailed(String stage, int ports, int error) {}
        @Override public void connectionStarted() {}
        @Override public void connectionStatusUpdate(int status) {}
        @Override public void displayMessage(String message) {}
        @Override public void displayTransientMessage(String message) {}
        @Override public void rumble(short number, short low, short high) {}
        @Override public void rumbleTriggers(short number, short left, short right) {}
        @Override public void setHdrMode(boolean enabled, byte[] metadata) {}
        @Override public void setMotionEventState(short number, byte type, short rate) {}
        @Override public void setControllerLED(short number, byte r, byte g, byte b) {}
        @Override public int setup(MoonBridge.AudioConfiguration config, int rate, int samples) { return 0; }
        @Override public void start() {}
        @Override public void stop() {}
        @Override public void playDecodedAudio(short[] audioData) {}
        @Override public void cleanup() {}
    }
}
