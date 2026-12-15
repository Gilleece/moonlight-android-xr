package com.limelight;


import com.limelight.wired.StreamRoute;
import com.limelight.wired.WiredLink;
import com.limelight.binding.PlatformBinding;
import com.limelight.binding.audio.AndroidAudioRenderer;
import com.limelight.binding.input.ControllerHandler;
import com.limelight.binding.input.EyeTrackingPermission;
import com.limelight.binding.input.KeyboardTranslator;
import com.limelight.binding.input.VrKeyboard;
import com.limelight.binding.input.XrClickAnchor;
import com.limelight.binding.input.capture.InputCaptureManager;
import com.limelight.binding.input.capture.InputCaptureProvider;
import com.limelight.binding.input.touch.AbsoluteTouchContext;
import com.limelight.binding.input.touch.RelativeTouchContext;
import com.limelight.binding.input.driver.UsbDriverService;
import com.limelight.binding.input.evdev.EvdevListener;
import com.limelight.binding.input.touch.TouchContext;
import com.limelight.binding.input.virtual_controller.VirtualController;
import com.limelight.binding.video.CrashListener;
import com.limelight.binding.video.MediaCodecDecoderRenderer;
import com.limelight.binding.video.MediaCodecHelper;
import com.limelight.binding.video.PerfOverlayListener;
import com.limelight.binding.video.XrDoffHold;
import com.limelight.binding.video.XrRenderer;
import com.limelight.binding.video.DiagnosticSession;
import com.limelight.calibration.StreamSample;
import com.limelight.binding.video.XrStartFailure;
import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.NvConnectionListener;
import com.limelight.nvstream.StreamConfiguration;
import com.limelight.nvstream.StreamRecovery;
import com.limelight.nvstream.wol.WakeOnLanSender;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.input.ControllerPacket;
import com.limelight.nvstream.input.KeyboardPacket;
import com.limelight.nvstream.input.MouseButtonPacket;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.GlPreferences;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.preferences.XrProfile;
import com.limelight.calibration.Mode;
import com.limelight.preferences.StreamProfile;
import com.limelight.ui.GameGestures;
import com.limelight.ui.StreamView;
import com.limelight.utils.Dialog;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.ShortcutHelper;
import com.limelight.utils.SpinnerDialog;
import com.limelight.utils.UiHelper;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.input.InputManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Rational;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.View.OnGenericMotionListener;
import android.view.View.OnSystemUiVisibilityChangeListener;
import android.view.View.OnTouchListener;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Locale;


public class Game extends Activity implements SurfaceHolder.Callback,
        OnGenericMotionListener, OnTouchListener, EvdevListener,
        OnSystemUiVisibilityChangeListener, GameGestures, StreamView.InputCallbacks,
        PerfOverlayListener, UsbDriverService.UsbDriverStateListener, View.OnKeyListener,
        XrRenderer.InputListener, XrRenderer.SessionListener {
    private int lastButtonState = 0;

    // Only 2 touches are supported
    private final TouchContext[] touchContextMap = new TouchContext[2];
    private long threeFingerDownTime = 0;

    private static final int REFERENCE_HORIZ_RES = 1280;
    private static final int REFERENCE_VERT_RES = 720;

    private static final int STYLUS_DOWN_DEAD_ZONE_DELAY = 100;
    private static final int STYLUS_DOWN_DEAD_ZONE_RADIUS = 20;

    private static final int STYLUS_UP_DEAD_ZONE_DELAY = 150;
    private static final int STYLUS_UP_DEAD_ZONE_RADIUS = 50;

    private static final int THREE_FINGER_TAP_THRESHOLD = 300;

    private ControllerHandler controllerHandler;
    private KeyboardTranslator keyboardTranslator;
    // The in world keyboard's keys and the modifiers it holds, into the host
    private VrKeyboard vrKeyboard;
    private VirtualController virtualController;

    private PreferenceConfiguration prefConfig;
    private SharedPreferences tombstonePrefs;

    private volatile NvConnection conn;
    private volatile Attempt attempt;
    private StreamRecovery recovery;
    private WiredLink wired;
    private StreamRoute route;
    private final Runnable cableChanged = this::onCableChanged;
    private boolean recoverable, activityStarted, tearingDown, localStream;
    private boolean decoderHdr, decoderMetered;
    private boolean restoreGrab = true;
    private int wakeNotice;
    private long wakeNoticeUntil, teardownDeadline;
    private String decoderGl;
    private XrRenderer retainedXr;
    private DiagnosticSession diagnostics;
    private AlertDialog progressDialog;
    private final Handler recoveryHandler = new Handler(Looper.getMainLooper());
    private final Runnable countdown = this::updateRecovery;
    private SpinnerDialog spinner;
    private boolean displayedFailureDialog = false;
    private boolean connecting = false;
    private volatile boolean connected = false;
    private boolean autoEnterPip = false;
    private boolean surfaceCreated = false;
    private boolean attemptedConnection = false;
    private int suppressPipRefCount = 0;
    private String pcName;
    private String appName;
    private NvApp app;
    private float desiredRefreshRate;

    private InputCaptureProvider inputCaptureProvider;
    private int modifierFlags = 0;
    private boolean grabbedInput = true;
    private boolean cursorVisible = false;
    private boolean waitingForAllModifiersUp = false;
    private int specialKeyCode = KeyEvent.KEYCODE_UNKNOWN;
    private StreamView streamView;
    private long lastAbsTouchUpTime = 0;
    private long lastAbsTouchDownTime = 0;
    private float lastAbsTouchUpX, lastAbsTouchUpY;
    private float lastAbsTouchDownX, lastAbsTouchDownY;

    private boolean isHidingOverlays;
    private TextView notificationOverlayView;
    private int requestedNotificationOverlayVisibility = View.GONE;
    private TextView performanceOverlayView;

    private volatile MediaCodecDecoderRenderer decoderRenderer;
    // Kept for its underrun count on the stats
    private volatile AndroidAudioRenderer audioRenderer;
    private boolean reportedCrash;

    // Set when the launcher tore its own task down to get the 2d panels out of
    // the way, so there is nothing left to go back to when the stream ends
    private boolean returnToPcView;
    private boolean pcViewStarted;
    // Set once the immersive activity has handed the stream to the flat one,
    // so a second failure report cannot start a second copy
    private boolean relaunchedFlat;
    // Set while this activity is stopped before its VR session was ever
    // focused, a boundary prompt in the way, with the stream kept for it
    private boolean stoppedForHeadset;
    private final Handler headsetHoldHandler = new Handler(Looper.getMainLooper());
    // Ends a hold the user never came back from
    private final Runnable headsetHoldOver = new Runnable() {
        @Override
        public void run() {
            if (!stoppedForHeadset || isFinishing()) {
                return;
            }
            stoppedForHeadset = false;
            FileLog.event("launch held for the headset " + (HEADSET_HOLD_MS / 1000)
                    + " s and never came back, ending the stream");
            stopConnection();
            // The user is elsewhere by now, so the PC list is not brought up
            // over whatever they went to
            pcViewStarted = true;
            finish();
        }
    };

    // A headset taken off after the first focus holds the stream for a minute
    // rather than ending it, with the sound muted and nothing sent, see
    // XrDoffGrace; and whether pointer input is held back meanwhile
    private XrDoffHold doffHold;
    private volatile boolean vrInputHeld;
    private final Object xrInputLock = new Object();
    private volatile long xrGeneration = 1;
    private int xrMouseButtons;
    private volatile long padEpoch;
    private volatile boolean xrPaused, xrWindowAway;

    @Override public Object vrInputLock() { return xrInputLock; }

    @Override public long vrInputGeneration() {
        return connected && !vrInputHeld && !xrPaused && !xrWindowAway ? xrGeneration : 0;
    }

    // Close the previous frame's gate before releasing anything. The renderer
    // may already be asleep, or mid-frame when the transport changes.
    private void suspendXrInput() {
        synchronized (xrInputLock) {
            xrGeneration++;
            xrMouseButtons = 0;
            if (vrClickAnchor != null) vrClickAnchor.onLeftUp();
            if (vrKeyboard != null) vrKeyboard.releaseAll();
            if (connected) {
                controllerHandler.reportXrPad(0, (byte)0, (byte)0, (short)0, (short)0, (short)0, (short)0);
                conn.releaseMouseButtons();
            }
        }
    }

    // Last absolute position sent from the VR pointer, so a still controller
    // does not repeat the same position every frame
    private int lastVrPointerX = -1;
    private int lastVrPointerY = -1;

    // Holds the host cursor still around a click so a double click lands, see
    // the class for why. Made once the frame width is known.
    private XrClickAnchor vrClickAnchor;
    // For the click log lines only
    private long vrLastLeftDownTime;
    private long vrLastLeftUpTime;

    // Click timings go out under the renderer's tag, so one logcat filter
    // catches these and the native side together
    private static final String VR_CLICK_TAG = "moonlight-xr";

    private WifiManager.WifiLock highPerfWifiLock;
    private WifiManager.WifiLock lowLatencyWifiLock;

    private boolean connectedToUsbDriverService = false;
    private ServiceConnection usbDriverServiceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName componentName, IBinder iBinder) {
            UsbDriverService.UsbDriverBinder binder = (UsbDriverService.UsbDriverBinder) iBinder;
            binder.setListener(controllerHandler);
            binder.setStateListener(Game.this);
            binder.start();
            connectedToUsbDriverService = true;
        }

        @Override
        public void onServiceDisconnected(ComponentName componentName) {
            connectedToUsbDriverService = false;
        }
    };

    public static final String EXTRA_HOST = "Host";
    public static final String EXTRA_PORT = "Port";
    public static final String EXTRA_HTTPS_PORT = "HttpsPort";
    public static final String EXTRA_APP_NAME = "AppName";
    public static final String EXTRA_APP_ID = "AppId";
    public static final String EXTRA_UNIQUEID = "UniqueId";
    public static final String EXTRA_CODEC_MASK = "CodecMask";
    public static final String EXTRA_FOUR_K = "Supports4K";
    public static final String EXTRA_RESUME_ONLY = "ResumeOnly";
    public static final String EXTRA_PC_MAC = "PcMac";
    public static final String EXTRA_PC_UUID = "UUID";
    public static final String EXTRA_PC_NAME = "PcName";
    public static final String EXTRA_APP_HDR = "HDR";
    public static final String EXTRA_SERVER_CERT = "ServerCert";
    public static final String EXTRA_IDLE_ONLY = "IdleOnly";
    public static final String EXTRA_RETURN_TO_PC_VIEW = "ReturnToPcView";
    // Carried by the flat activity when the immersive one gave up on VR, so
    // the user is told why the stream is a panel rather than left guessing
    public static final String EXTRA_VR_UNAVAILABLE = "VrUnavailable";
    // And the one line reason, in the user's language, where the start said
    public static final String EXTRA_VR_REASON = "VrReason";
    // How long a VR session stays up to show an error on its toast before the
    // stream is stopped, which is how long the toast says anything
    private static final long VR_NOTICE_MS = 4000;
    // How long the flat panel a failed VR start falls back to says why
    private static final long VR_UNAVAILABLE_NOTICE_MS = 12000;
    // How long a launch stopped before its first focus is held for the
    // headset before it counts as abandoned and the stream is let go
    private static final long HEADSET_HOLD_MS = 120000;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        UiHelper.setLocale(this);

        // We don't want a title bar
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        // Full-screen
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);

        // If we're going to use immersive mode, we want to have
        // the entire screen
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);

        // Listen for UI visibility events
        getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(this);

        // Change volume button behavior
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        // Inflate the content
        setContentView(R.layout.activity_game);

        // Start the spinner
        spinner = SpinnerDialog.displayDialog(this, getResources().getString(R.string.conn_establishing_title),
                getResources().getString(R.string.conn_establishing_msg), true);

        // Read the stream preferences
        prefConfig = PreferenceConfiguration.readPreferences(this, XrProfile.forGame(this,
                getIntent().getStringExtra(EXTRA_PC_UUID), getIntent().getIntExtra(EXTRA_APP_ID, -1)));
        if (getIntent().getBooleanExtra(EXTRA_VR_UNAVAILABLE, false)) prefConfig.enableVrMode = false;
        if (prefConfig.enableVrMode) {
            // The XR Stats switch saves into the game's VR snapshot, when present.
            prefConfig.enablePerfOverlay = prefConfig.vrSettings.getBoolean(
                    PreferenceConfiguration.ENABLE_PERF_OVERLAY_STRING, prefConfig.enablePerfOverlay);
        }
        if (WiredLink.dedicated(getIntent())) {
            wired = WiredLink.get(getIntent().getStringExtra(EXTRA_PC_UUID));
            route = wired == null ? null : wired.usb();
        }
        StreamProfile.Base base = StreamProfile.resolve(this, prefConfig,
                getIntent().getStringExtra(EXTRA_PC_UUID), getIntent().getIntExtra(EXTRA_APP_ID, -1),
                getIntent().getIntExtra(EXTRA_CODEC_MASK, 0), getIntent().getBooleanExtra(EXTRA_FOUR_K, false));
        if (base == StreamProfile.Base.UNAVAILABLE) {
            boolean customised = StreamProfile.saved(this, getIntent().getStringExtra(EXTRA_PC_UUID),
                    getIntent().getIntExtra(EXTRA_APP_ID, -1));
            Toast.makeText(this, customised ? R.string.profile_fallback : R.string.cal_fallback,
                    Toast.LENGTH_LONG).show();
        }
        tombstonePrefs = Game.this.getSharedPreferences("DecoderTombstone", 0);

        // Enter landscape unless we're on a square screen
        setPreferredOrientationForCurrentDisplay();

        if (prefConfig.stretchVideo || shouldIgnoreInsetsForResolution(prefConfig.width, prefConfig.height)) {
            // Allow the activity to layout under notches if the fill-screen option
            // was turned on by the user or it's a full-screen native resolution
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                getWindow().getAttributes().layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                getWindow().getAttributes().layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
        }

        // Listen for non-touch events on the game surface
        streamView = findViewById(R.id.surfaceView);
        streamView.setOnGenericMotionListener(this);
        streamView.setOnKeyListener(this);
        streamView.setInputCallbacks(this);

        // Listen for touch events on the background touch view to enable trackpad mode
        // to work on areas outside of the StreamView itself. We use a separate View
        // for this rather than just handling it at the Activity level, because that
        // allows proper touch splitting, which the OSC relies upon.
        View backgroundTouchView = findViewById(R.id.backgroundTouchView);
        backgroundTouchView.setOnTouchListener(this);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Request unbuffered input event dispatching for all input classes we handle here.
            // Without this, input events are buffered to be delivered in lock-step with VBlank,
            // artificially increasing input latency while streaming.
            streamView.requestUnbufferedDispatch(
                    InputDevice.SOURCE_CLASS_BUTTON | // Keyboards
                    InputDevice.SOURCE_CLASS_JOYSTICK | // Gamepads
                    InputDevice.SOURCE_CLASS_POINTER | // Touchscreens and mice (w/o pointer capture)
                    InputDevice.SOURCE_CLASS_POSITION | // Touchpads
                    InputDevice.SOURCE_CLASS_TRACKBALL // Mice (pointer capture)
            );
            backgroundTouchView.requestUnbufferedDispatch(
                    InputDevice.SOURCE_CLASS_BUTTON | // Keyboards
                    InputDevice.SOURCE_CLASS_JOYSTICK | // Gamepads
                    InputDevice.SOURCE_CLASS_POINTER | // Touchscreens and mice (w/o pointer capture)
                    InputDevice.SOURCE_CLASS_POSITION | // Touchpads
                    InputDevice.SOURCE_CLASS_TRACKBALL // Mice (pointer capture)
            );
        }

        notificationOverlayView = findViewById(R.id.notificationOverlay);

        performanceOverlayView = findViewById(R.id.performanceOverlay);

        inputCaptureProvider = InputCaptureManager.getInputCaptureProvider(this, this);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            streamView.setOnCapturedPointerListener(new View.OnCapturedPointerListener() {
                @Override
                public boolean onCapturedPointer(View view, MotionEvent motionEvent) {
                    return handleMotionEvent(view, motionEvent);
                }
            });
        }

        // Warn the user if they're on a metered connection
        ConnectivityManager connMgr = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (route == null && connMgr.isActiveNetworkMetered()) {
            displayTransientMessage(getResources().getString(R.string.conn_metered));
        }

        // Make sure Wi-Fi is fully powered up
        WifiManager wifiMgr = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        try {
            highPerfWifiLock = wifiMgr.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Moonlight High Perf Lock");
            highPerfWifiLock.setReferenceCounted(false);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                lowLatencyWifiLock = wifiMgr.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "Moonlight Low Latency Lock");
                lowLatencyWifiLock.setReferenceCounted(false);
            }
            setStreamingWifi(route == null || !route.usb);
        } catch (SecurityException e) {
            // Some Samsung Galaxy S10+/S10e devices throw a SecurityException from
            // WifiLock.acquire() even though we have android.permission.WAKE_LOCK in our manifest.
            e.printStackTrace();
        }

        appName = Game.this.getIntent().getStringExtra(EXTRA_APP_NAME);
        pcName = Game.this.getIntent().getStringExtra(EXTRA_PC_NAME);
        returnToPcView = Game.this.getIntent().getBooleanExtra(EXTRA_RETURN_TO_PC_VIEW, false);
        if (Game.this.getIntent().getBooleanExtra(EXTRA_VR_UNAVAILABLE, false)) {
            String reason = Game.this.getIntent().getStringExtra(EXTRA_VR_REASON);
            String notice = reason != null
                    ? getResources().getString(R.string.vr_unavailable_flat_reason, reason)
                    : getResources().getString(R.string.vr_unavailable_flat);
            Toast.makeText(this, notice, Toast.LENGTH_LONG).show();
            // A headset's shell was seen not to show that toast at all, but it
            // does show this panel, so the panel says it too for a while
            showFlatNotice(notice, VR_UNAVAILABLE_NOTICE_MS);
        }

        String host = Game.this.getIntent().getStringExtra(EXTRA_HOST);
        int port = Game.this.getIntent().getIntExtra(EXTRA_PORT, NvHTTP.DEFAULT_HTTP_PORT);
        int httpsPort = Game.this.getIntent().getIntExtra(EXTRA_HTTPS_PORT, 0); // 0 is treated as unknown
        int appId = Game.this.getIntent().getIntExtra(EXTRA_APP_ID, StreamConfiguration.INVALID_APP_ID);
        String uniqueId = Game.this.getIntent().getStringExtra(EXTRA_UNIQUEID);
        boolean appSupportsHdr = Game.this.getIntent().getBooleanExtra(EXTRA_APP_HDR, false);
        byte[] derCertData = Game.this.getIntent().getByteArrayExtra(EXTRA_SERVER_CERT);

        app = new NvApp(appName != null ? appName : "app", appId, appSupportsHdr);

        X509Certificate serverCert = null;
        try {
            if (derCertData != null) {
                serverCert = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new ByteArrayInputStream(derCertData));
            }
        } catch (CertificateException e) {
            e.printStackTrace();
        }

        if (appId == StreamConfiguration.INVALID_APP_ID) {
            finish();
            return;
        }

        String uuid = getIntent().getStringExtra(EXTRA_PC_UUID);
        boolean pairedTarget = serverCert != null && uuid != null && !uuid.isEmpty();
        if (WiredLink.dedicated(getIntent()) && (route == null || !pairedTarget)) {
            spinner.dismiss();
            spinner = null;
            displayedFailureDialog = true;
            showStreamError(getString(R.string.conn_error_title), getString(R.string.usb_missing));
            return;
        }
        if ((getIntent().getBooleanExtra(EXTRA_IDLE_ONLY, false) || getIntent().getBooleanExtra(EXTRA_RESUME_ONLY, false)) && !pairedTarget) {
            spinner.dismiss();
            spinner = null;
            displayedFailureDialog = true;
            showStreamError(getString(R.string.conn_error_title), getString(R.string.recovery_refused));
            return;
        }
        recoverable = prefConfig.autoReconnect && pairedTarget;
        recovery = new StreamRecovery(prefConfig.bitrate);
        doffHold = new XrDoffHold(prefConfig.vrDoffGrace, recoverable, new XrDoffHold.Owner() {
            @Override
            public void onDoffHold() {
                recovery.suspend();
                if (diagnostics != null) diagnostics.pause(true);
                recoveryHandler.removeCallbacks(countdown);
                vrInputHeld = true;
                suspendXrInput();
                if (connected) conn.enableInput(false);
                if (recovery.state() == StreamRecovery.State.TRYING) interruptStream(false);
                AndroidAudioRenderer audio = audioRenderer;
                if (audio != null) {
                    audio.setMuted(true);
                }
            }

            @Override
            public void onDoffResume() {
                recovery.resume();
                // Teardown may have been frozen along with the application.
                if (tearingDown) teardownDeadline = SystemClock.elapsedRealtime() + StreamRecovery.ATTEMPT_MS;
                setStreamingWifi(route == null || !route.usb);
                if (connected) {
                    conn.enableInput(true);
                    if (restoreGrab) setInputGrabState(true);
                }
                vrInputHeld = false;
                if (connected) sampleStream(false);
                updateRecovery();
                AndroidAudioRenderer audio = audioRenderer;
                if (audio != null) {
                    audio.setMuted(false);
                }
            }

            @Override
            public void onDoffExpired() {
                if (!recoverable || (!connected && !recovery.active())) {
                    finish();
                    return;
                }
                if (connected) interruptStream(false);
                if (doffHold.holding()) {
                    setStreamingWifi(false);
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
                // A sleeping headset may deliver the return before the timer.
                if (!doffHold.holding()) onDoffResume();
            }
        });

        // Initialize the MediaCodec helper before creating the decoder
        GlPreferences glPrefs = GlPreferences.readPreferences(this);
        MediaCodecHelper.initialize(this, glPrefs.glRenderer);

        // Check if the user has enabled HDR
        boolean willStreamHdr = false;
        if (prefConfig.enableHdr) {
            // Start our HDR checklist
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                Display display = getWindowManager().getDefaultDisplay();
                Display.HdrCapabilities hdrCaps = display.getHdrCapabilities();

                // We must now ensure our display is compatible with HDR10
                if (hdrCaps != null) {
                    // getHdrCapabilities() returns null on Lenovo Lenovo Mirage Solo (vega), Android 8.0
                    for (int hdrType : hdrCaps.getSupportedHdrTypes()) {
                        if (hdrType == Display.HdrCapabilities.HDR_TYPE_HDR10) {
                            willStreamHdr = true;
                            break;
                        }
                    }
                }

                if (!willStreamHdr) {
                    // Nope, no HDR for us :(
                    Toast.makeText(this, "Display does not support HDR10", Toast.LENGTH_LONG).show();
                }
            }
            else {
                Toast.makeText(this, "HDR requires Android 7.0 or later", Toast.LENGTH_LONG).show();
            }
        }

        // Check if the user has enabled performance stats overlay
        if (prefConfig.enablePerfOverlay) {
            performanceOverlayView.setVisibility(View.VISIBLE);
        }

        decoderMetered = route == null && connMgr.isActiveNetworkMetered();
        decoderHdr = willStreamHdr;
        decoderGl = glPrefs.glRenderer;
        decoderRenderer = createDecoder();

        // Don't stream HDR if the decoder can't support it
        if (willStreamHdr && !decoderRenderer.isHevcMain10Hdr10Supported() && !decoderRenderer.isAv1Main10Supported()) {
            willStreamHdr = false;
            Toast.makeText(this, "Decoder does not support HDR10 profile", Toast.LENGTH_LONG).show();
        }

        // Display a message to the user if HEVC was forced on but we still didn't find a decoder
        if (prefConfig.videoFormat == PreferenceConfiguration.FormatOption.FORCE_HEVC && !decoderRenderer.isHevcSupported()) {
            Toast.makeText(this, "No HEVC decoder found", Toast.LENGTH_LONG).show();
        }

        // Display a message to the user if AV1 was forced on but we still didn't find a decoder
        if (prefConfig.videoFormat == PreferenceConfiguration.FormatOption.FORCE_AV1 && !decoderRenderer.isAv1Supported()) {
            Toast.makeText(this, "No AV1 decoder found", Toast.LENGTH_LONG).show();
        }

        // H.264 is always supported
        int supportedVideoFormats = MoonBridge.VIDEO_FORMAT_H264;
        if (decoderRenderer.isHevcSupported()) {
            supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_H265;
            if (willStreamHdr && decoderRenderer.isHevcMain10Hdr10Supported()) {
                supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_H265_MAIN10;
            }
        }
        if (decoderRenderer.isAv1Supported()) {
            supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_AV1_MAIN8;
            if (willStreamHdr && decoderRenderer.isAv1Main10Supported()) {
                supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_AV1_MAIN10;
            }
        }

        int gamepadMask = ControllerHandler.getAttachedControllerMask(this);
        if (!prefConfig.multiController) {
            // Always set gamepad 1 present for when multi-controller is
            // disabled for games that don't properly support detection
            // of gamepads removed and replugged at runtime.
            gamepadMask = 1;
        }
        if (prefConfig.onscreenController) {
            // If we're using OSC, always set at least gamepad 1.
            gamepadMask |= 1;
        }

        // Set to the optimal mode for streaming
        float displayRefreshRate = prepareDisplayForRendering();
        LimeLog.info("Display refresh rate: "+displayRefreshRate);

        // If the user requested frame pacing using a capped FPS, we will need to change our
        // desired FPS setting here in accordance with the active display refresh rate.
        int roundedRefreshRate = Math.round(displayRefreshRate);
        int chosenFrameRate = prefConfig.fps;
        if (prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_CAP_FPS) {
            if (prefConfig.fps >= roundedRefreshRate) {
                if (prefConfig.fps > roundedRefreshRate + 3) {
                    // Use frame drops when rendering above the screen frame rate
                    prefConfig.framePacing = PreferenceConfiguration.FRAME_PACING_BALANCED;
                    LimeLog.info("Using drop mode for FPS > Hz");
                } else if (roundedRefreshRate <= 49) {
                    // Let's avoid clearly bogus refresh rates and fall back to legacy rendering
                    prefConfig.framePacing = PreferenceConfiguration.FRAME_PACING_BALANCED;
                    LimeLog.info("Bogus refresh rate: " + roundedRefreshRate);
                }
                else {
                    chosenFrameRate = roundedRefreshRate - 1;
                    LimeLog.info("Adjusting FPS target for screen to " + chosenFrameRate);
                }
            }
        }

        if (prefConfig.enableVrMode) {
            diagnostics = new DiagnosticSession(this, uuid, appId, prefConfig, base);
        }
        StreamConfiguration config = Mode.videoSettings(prefConfig, chosenFrameRate, supportedVideoFormats)
                .setApp(app)
                .setEnableSops(prefConfig.enableSops)
                .enableLocalAudioPlayback(prefConfig.playHostAudio)
                .setMaxPacketSize(1392)
                .setRemoteConfiguration(StreamConfiguration.STREAM_CFG_AUTO) // NvConnection will perform LAN and VPN detection
                .setAttachedGamepadMask(gamepadMask)
                .setClientRefreshRateX100((int)(displayRefreshRate * 100))
                .setAudioConfiguration(prefConfig.audioConfiguration)
                .setColorSpace(decoderRenderer.getPreferredColorSpace())
                .setColorRange(decoderRenderer.getPreferredColorRange())
                .setPersistGamepadsAfterDisconnect(!prefConfig.multiController)
                .build();

        // One line with everything a report needs to reproduce the session
        FileLog.event("settings: res=" + prefConfig.width + "x" + prefConfig.height
                + " fps=" + chosenFrameRate + " bitrate=" + prefConfig.bitrate
                + " format=" + prefConfig.videoFormat + " hdr=" + willStreamHdr
                + " base=" + base + " startGamepad=" + prefConfig.startGamepad + " startMotion=" + prefConfig.startMotion
                + " pacing=" + prefConfig.framePacing + " vr=" + prefConfig.enableVrMode
                + " depthMode=" + prefConfig.vrDepthMode
                + " stereo3d=" + PreferenceConfiguration.stereoAtStartLabel(prefConfig.vrDepthMode)
                + " depthModel=" + prefConfig.vrDepthModel
                + " separation=" + prefConfig.vrStereoSeparation
                + " convergence=" + prefConfig.vrConvergence
                + " defaultPair=" + PreferenceConfiguration.defaultPairLabel(prefConfig.vrDepthModel)
                + " preset=" + PreferenceConfiguration.presetLabel(prefConfig.vrStereoSeparation,
                        prefConfig.vrDepthModel)
                + " depthScale=" + prefConfig.vrDepthScale
                + " depthRate=" + prefConfig.vrDepthRate
                + " sharpening=" + prefConfig.vrSharpening
                + " supersampling=" + prefConfig.vrSupersampling
                + " passthrough=" + prefConfig.vrPassthrough
                + " environment=" + prefConfig.vrEnvironmentId
                + " " + (prefConfig.vrRoomLevels == null ? "room=none"
                        : prefConfig.vrRoomLevels.describe("="))
                + " hands=" + prefConfig.vrHandTracking
                + " gaze=" + prefConfig.vrGaze
                + " " + PreferenceConfiguration.inputLabel(prefConfig.vrPointerSleep,
                        prefConfig.vrShowRay, prefConfig.vrControllerModel, "=")
                + " " + PreferenceConfiguration.headAimLabel(prefConfig.vrHeadAim,
                        prefConfig.vrHeadAimSensitivity, prefConfig.vrHeadAimDeadZone, "=")
                + " " + PreferenceConfiguration.gamepadToggleLabel(prefConfig.vrGamepadToggle, "=")
                + " clickSound=" + prefConfig.vrClickSound
                + " doffGrace=" + prefConfig.vrDoffGrace
                + " " + PreferenceConfiguration.pictureLabel(prefConfig.vrPicture, "=")
                + " gamepadMask=0x" + Integer.toHexString(gamepadMask)
                + " audio=" + prefConfig.audioConfiguration.channelCount
                + " virtualSurround=" + prefConfig.vrVirtualSurround
                + " checkUpdates=" + prefConfig.checkUpdates);

        // Look to point is dead without the eye tracking permission where the
        // platform makes it a runtime one, so a VR session asks for it here,
        // and for the hand joints where those are one too. The session goes
        // ahead either way, and the renderer lets the eyes point once the
        // answer comes back granted.
        EyeTrackingPermission.askOnce(this, prefConfig.enableVrMode
                && !getIntent().getBooleanExtra(EXTRA_VR_UNAVAILABLE, false), prefConfig.vrGaze,
                prefConfig.vrHandTracking);

        // Initialize the connection
        conn = new NvConnection(getApplicationContext(),
                route == null ? new ComputerDetails.AddressTuple(host, port) : route,
                route == null ? httpsPort : route.httpsPort, uniqueId, config,
                PlatformBinding.getCryptoProvider(this), serverCert);
        boolean restoring = savedInstanceState != null;
        if (restoring && (!recoverable || !savedInstanceState.getBoolean("resumeStream"))) {
            finish();
            return;
        }
        if (pairedTarget && (restoring || getIntent().getBooleanExtra(EXTRA_RESUME_ONLY, false)
                || getIntent().getBooleanExtra(EXTRA_VR_UNAVAILABLE, false))) {
            conn.requireResume(uuid);
        } else if (getIntent().getBooleanExtra(EXTRA_IDLE_ONLY, false) || wired != null) {
            conn.requireIdle(uuid);
        }
        if (wired != null) wired.watch(cableChanged);
        controllerHandler = new ControllerHandler(this, conn, this, prefConfig);
        // Gamepad mode's pad rumbles the session's own controllers
        controllerHandler.setXrRumble((low, high) -> {
            MediaCodecDecoderRenderer renderer = decoderRenderer;
            XrRenderer xrRenderer = renderer != null ? renderer.getXrRenderer() : null;
            if (xrRenderer != null) {
                xrRenderer.setRumble(low, high);
            }
        });
        keyboardTranslator = new KeyboardTranslator();
        vrKeyboard = new VrKeyboard(new VrKeyboard.Sink() {
            @Override
            public void key(short keyCode, byte action, byte modifiers) {
                conn.sendKeyboardInput(keyCode, action, modifiers, (byte)0);
            }

            @Override
            public void text(String text) {
                conn.sendUtf8Text(text);
            }
        }, prefConfig.vrTextInput);

        InputManager inputManager = (InputManager) getSystemService(Context.INPUT_SERVICE);
        inputManager.registerInputDeviceListener(keyboardTranslator, null);

        initTouchContexts();

        if (prefConfig.onscreenController) {
            // create virtual onscreen controller
            virtualController = new VirtualController(controllerHandler,
                    (FrameLayout)streamView.getParent(),
                    this);
            virtualController.refreshLayout();
            virtualController.show();
        }

        if (prefConfig.usbDriver) {
            // Start the USB driver
            bindService(new Intent(this, UsbDriverService.class),
                    usbDriverServiceConnection, Service.BIND_AUTO_CREATE);
        }

        if (!decoderRenderer.isAvcSupported()) {
            if (spinner != null) {
                spinner.dismiss();
                spinner = null;
            }

            // If we can't find an AVC decoder, we can't proceed
            Dialog.displayDialog(this, getResources().getString(R.string.conn_error_title),
                    "This device or ROM doesn't support hardware accelerated H.264 playback.", true);
            return;
        }

        // The connection will be started when the surface gets created
        streamView.getHolder().addCallback(this);
    }

    private void setStreamingWifi(boolean active) {
        for (WifiManager.WifiLock lock : new WifiManager.WifiLock[]{highPerfWifiLock, lowLatencyWifiLock}) {
            if (lock == null || lock.isHeld() == active) continue;
            try {
                if (active) lock.acquire();
                else lock.release();
            } catch (SecurityException e) {
                LimeLog.warning("Wi-Fi performance lock unavailable");
            }
        }
    }

    private MediaCodecDecoderRenderer createDecoder() {
        return new MediaCodecDecoderRenderer(
                this,
                prefConfig,
                new CrashListener() {
                    @Override
                    public void notifyCrash(Exception e) {
                        // The MediaCodec instance is going down due to a crash
                        // let's tell the user something when they open the app again

                        // We must use commit because the app will crash when we return from this function
                        tombstonePrefs.edit().putInt("CrashCount", tombstonePrefs.getInt("CrashCount", 0) + 1).commit();
                        reportedCrash = true;
                    }
                },
                tombstonePrefs.getInt("CrashCount", 0),
                decoderMetered,
                decoderHdr,
                decoderGl,
                this);
    }

    private void initTouchContexts() {
        // Initialize touch contexts
        for (int i = 0; i < touchContextMap.length; i++) {
            if (!prefConfig.touchscreenTrackpad) {
                touchContextMap[i] = new AbsoluteTouchContext(conn, i, streamView);
            }
            else {
                touchContextMap[i] = new RelativeTouchContext(conn, i,
                        REFERENCE_HORIZ_RES, REFERENCE_VERT_RES,
                        streamView, prefConfig);
            }
        }
    }

    private void setPreferredOrientationForCurrentDisplay() {
        Display display = getWindowManager().getDefaultDisplay();

        // For semi-square displays, we use more complex logic to determine which orientation to use (if any)
        if (PreferenceConfiguration.isSquarishScreen(display)) {
            int desiredOrientation = Configuration.ORIENTATION_UNDEFINED;

            // OSC doesn't properly support portrait displays, so don't use it in portrait mode by default
            if (prefConfig.onscreenController) {
                desiredOrientation = Configuration.ORIENTATION_LANDSCAPE;
            }

            // For native resolution, we will lock the orientation to the one that matches the specified resolution
            if (PreferenceConfiguration.isNativeResolution(prefConfig.width, prefConfig.height)) {
                if (prefConfig.width > prefConfig.height) {
                    desiredOrientation = Configuration.ORIENTATION_LANDSCAPE;
                }
                else {
                    desiredOrientation = Configuration.ORIENTATION_PORTRAIT;
                }
            }

            if (desiredOrientation == Configuration.ORIENTATION_LANDSCAPE) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE);
            }
            else if (desiredOrientation == Configuration.ORIENTATION_PORTRAIT) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT);
            }
            else {
                // If we don't have a reason to lock to portrait or landscape, allow any orientation
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
            }
        }
        else {
            // For regular displays, we always request landscape
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        // Set requested orientation for possible new screen size
        setPreferredOrientationForCurrentDisplay();

        if (virtualController != null) {
            // Refresh layout of OSC for possible new screen size
            virtualController.refreshLayout();
        }

        // Hide on-screen overlays in PiP mode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (isInPictureInPictureMode()) {
                isHidingOverlays = true;

                if (virtualController != null) {
                    virtualController.hide();
                }

                performanceOverlayView.setVisibility(View.GONE);
                notificationOverlayView.setVisibility(View.GONE);

                // Disable sensors while in PiP mode
                controllerHandler.disableSensors();

                // Update GameManager state to indicate we're in PiP (still gaming, but interruptible)
                UiHelper.notifyStreamEnteringPiP(this);
            }
            else {
                isHidingOverlays = false;

                // Restore overlays to previous state when leaving PiP

                if (virtualController != null) {
                    virtualController.show();
                }

                if (prefConfig.enablePerfOverlay) {
                    performanceOverlayView.setVisibility(View.VISIBLE);
                }

                notificationOverlayView.setVisibility(requestedNotificationOverlayVisibility);

                // Enable sensors again after exiting PiP
                controllerHandler.enableSensors();

                // Update GameManager state to indicate we're out of PiP (gaming, non-interruptible)
                UiHelper.notifyStreamExitingPiP(this);
            }
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private PictureInPictureParams getPictureInPictureParams(boolean autoEnter) {
        PictureInPictureParams.Builder builder =
                new PictureInPictureParams.Builder()
                        .setAspectRatio(new Rational(prefConfig.width, prefConfig.height))
                        .setSourceRectHint(new Rect(
                                streamView.getLeft(), streamView.getTop(),
                                streamView.getRight(), streamView.getBottom()));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter);
            builder.setSeamlessResizeEnabled(true);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (appName != null) {
                builder.setTitle(appName);
                if (pcName != null) {
                    builder.setSubtitle(pcName);
                }
            }
            else if (pcName != null) {
                builder.setTitle(pcName);
            }
        }

        return builder.build();
    }

    private void updatePipAutoEnter() {
        if (!prefConfig.enablePip) {
            return;
        }

        boolean autoEnter = connected && suppressPipRefCount == 0;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setPictureInPictureParams(getPictureInPictureParams(autoEnter));
        }
        else {
            autoEnterPip = autoEnter;
        }
    }

    public void setMetaKeyCaptureState(boolean enabled) {
        // Android has native keyboard capture support starting in API 36.1
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) {
            WindowManager.LayoutParams windowLayoutParams = getWindow().getAttributes();
            windowLayoutParams.setKeyboardCaptureEnabled(enabled);
            getWindow().setAttributes(windowLayoutParams);
        }
        else {
            // This uses custom APIs present on some Samsung devices to allow capture of
            // meta key events while streaming.
            try {
                Class<?> semWindowManager = Class.forName("com.samsung.android.view.SemWindowManager");
                Method getInstanceMethod = semWindowManager.getMethod("getInstance");
                Object manager = getInstanceMethod.invoke(null);

                if (manager != null) {
                    Class<?>[] parameterTypes = new Class<?>[2];
                    parameterTypes[0] = ComponentName.class;
                    parameterTypes[1] = boolean.class;
                    Method requestMetaKeyEventMethod = semWindowManager.getDeclaredMethod("requestMetaKeyEvent", parameterTypes);
                    requestMetaKeyEventMethod.invoke(manager, this.getComponentName(), enabled);
                }
                else {
                    LimeLog.warning("SemWindowManager.getInstance() returned null");
                }
            } catch (ClassNotFoundException ignored) {
            } catch (NoSuchMethodException e) {
                e.printStackTrace();
            } catch (InvocationTargetException e) {
                e.printStackTrace();
            } catch (IllegalAccessException e) {
                e.printStackTrace();
            }
        }
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();

        // PiP is only supported on Oreo and later, and we don't need to manually enter PiP on
        // Android S and later. On Android R, we will use onPictureInPictureRequested() instead.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (autoEnterPip) {
                try {
                    // This has thrown all sorts of weird exceptions on Samsung devices
                    // running Oreo. Just eat them and close gracefully on leave, rather
                    // than crashing.
                    enterPictureInPictureMode(getPictureInPictureParams(false));
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.R)
    public boolean onPictureInPictureRequested() {
        // Enter PiP when requested unless we're on Android 12 which supports auto-enter.
        if (autoEnterPip && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            enterPictureInPictureMode(getPictureInPictureParams(false));
        }
        return true;
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (this instanceof GameXR) {
            xrWindowAway = !hasFocus;
            if (!hasFocus) suspendXrInput();
        }

        // We can't guarantee the state of modifiers keys which may have
        // lifted while focus was not on us. Clear the modifier state.
        this.modifierFlags = 0;

        // With Android native pointer capture, capture is lost when focus is lost,
        // so it must be requested again when focus is regained.
        inputCaptureProvider.onWindowFocusChanged(hasFocus);
    }

    private boolean isRefreshRateEqualMatch(float refreshRate) {
        return refreshRate >= prefConfig.fps &&
                refreshRate <= prefConfig.fps + 3;
    }

    private boolean isRefreshRateGoodMatch(float refreshRate) {
        return refreshRate >= prefConfig.fps &&
                Math.round(refreshRate) % prefConfig.fps <= 3;
    }

    private boolean shouldIgnoreInsetsForResolution(int width, int height) {
        // Never ignore insets for non-native resolutions
        if (!PreferenceConfiguration.isNativeResolution(width, height)) {
            return false;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Display display = getWindowManager().getDefaultDisplay();
            for (Display.Mode candidate : display.getSupportedModes()) {
                // Ignore insets if this is an exact match for the display resolution
                if ((width == candidate.getPhysicalWidth() && height == candidate.getPhysicalHeight()) ||
                        (height == candidate.getPhysicalWidth() && width == candidate.getPhysicalHeight())) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean mayReduceRefreshRate() {
        return prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_CAP_FPS ||
                prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_MAX_SMOOTHNESS ||
                (prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_BALANCED && prefConfig.reduceRefreshRate);
    }

    private float prepareDisplayForRendering() {
        Display display = getWindowManager().getDefaultDisplay();
        WindowManager.LayoutParams windowLayoutParams = getWindow().getAttributes();
        float displayRefreshRate;

        // On M, we can explicitly set the optimal display mode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Display.Mode bestMode = display.getMode();
            boolean isNativeResolutionStream = PreferenceConfiguration.isNativeResolution(prefConfig.width, prefConfig.height);
            boolean refreshRateIsGood = isRefreshRateGoodMatch(bestMode.getRefreshRate());
            boolean refreshRateIsEqual = isRefreshRateEqualMatch(bestMode.getRefreshRate());

            LimeLog.info("Current display mode: "+bestMode.getPhysicalWidth()+"x"+
                    bestMode.getPhysicalHeight()+"x"+bestMode.getRefreshRate());

            for (Display.Mode candidate : display.getSupportedModes()) {
                boolean refreshRateReduced = candidate.getRefreshRate() < bestMode.getRefreshRate();
                boolean resolutionReduced = candidate.getPhysicalWidth() < bestMode.getPhysicalWidth() ||
                        candidate.getPhysicalHeight() < bestMode.getPhysicalHeight();
                boolean resolutionFitsStream = candidate.getPhysicalWidth() >= prefConfig.width &&
                        candidate.getPhysicalHeight() >= prefConfig.height;

                LimeLog.info("Examining display mode: "+candidate.getPhysicalWidth()+"x"+
                        candidate.getPhysicalHeight()+"x"+candidate.getRefreshRate());

                if (candidate.getPhysicalWidth() > 4096 && prefConfig.width <= 4096) {
                    // Avoid resolutions options above 4K to be safe
                    continue;
                }

                // On non-4K streams, we force the resolution to never change unless it's above
                // 60 FPS, which may require a resolution reduction due to HDMI bandwidth limitations,
                // or it's a native resolution stream.
                if (prefConfig.width < 3840 && prefConfig.fps <= 60 && !isNativeResolutionStream) {
                    if (display.getMode().getPhysicalWidth() != candidate.getPhysicalWidth() ||
                            display.getMode().getPhysicalHeight() != candidate.getPhysicalHeight()) {
                        continue;
                    }
                }

                // Make sure the resolution doesn't regress unless if it's over 60 FPS
                // where we may need to reduce resolution to achieve the desired refresh rate.
                if (resolutionReduced && !(prefConfig.fps > 60 && resolutionFitsStream)) {
                    continue;
                }

                if (mayReduceRefreshRate() && refreshRateIsEqual && !isRefreshRateEqualMatch(candidate.getRefreshRate())) {
                    // If we had an equal refresh rate and this one is not, skip it. In min latency
                    // mode, we want to always prefer the highest frame rate even though it may cause
                    // microstuttering.
                    continue;
                }
                else if (refreshRateIsGood) {
                    // We've already got a good match, so if this one isn't also good, it's not
                    // worth considering at all.
                    if (!isRefreshRateGoodMatch(candidate.getRefreshRate())) {
                        continue;
                    }

                    if (mayReduceRefreshRate()) {
                        // User asked for the lowest possible refresh rate, so don't raise it if we
                        // have a good match already
                        if (candidate.getRefreshRate() > bestMode.getRefreshRate()) {
                            continue;
                        }
                    }
                    else {
                        // User asked for the highest possible refresh rate, so don't reduce it if we
                        // have a good match already
                        if (refreshRateReduced) {
                            continue;
                        }
                    }
                }
                else if (!isRefreshRateGoodMatch(candidate.getRefreshRate())) {
                    // We didn't have a good match and this match isn't good either, so just don't
                    // reduce the refresh rate.
                    if (refreshRateReduced) {
                        continue;
                    }
                } else {
                    // We didn't have a good match and this match is good. Prefer this refresh rate
                    // even if it reduces the refresh rate. Lowering the refresh rate can be beneficial
                    // when streaming a 60 FPS stream on a 90 Hz device. We want to select 60 Hz to
                    // match the frame rate even if the active display mode is 90 Hz.
                }

                bestMode = candidate;
                refreshRateIsGood = isRefreshRateGoodMatch(candidate.getRefreshRate());
                refreshRateIsEqual = isRefreshRateEqualMatch(candidate.getRefreshRate());
            }

            LimeLog.info("Best display mode: "+bestMode.getPhysicalWidth()+"x"+
                    bestMode.getPhysicalHeight()+"x"+bestMode.getRefreshRate());

            // Only apply new window layout parameters if we've actually changed the display mode
            if (display.getMode().getModeId() != bestMode.getModeId()) {
                // If we only changed refresh rate and we're on an OS that supports Surface.setFrameRate()
                // use that instead of using preferredDisplayModeId to avoid the possibility of triggering
                // bugs that can cause the system to switch from 4K60 to 4K24 on Chromecast 4K.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                        display.getMode().getPhysicalWidth() != bestMode.getPhysicalWidth() ||
                        display.getMode().getPhysicalHeight() != bestMode.getPhysicalHeight()) {
                    // Apply the display mode change
                    windowLayoutParams.preferredDisplayModeId = bestMode.getModeId();
                    getWindow().setAttributes(windowLayoutParams);
                }
                else {
                    LimeLog.info("Using setFrameRate() instead of preferredDisplayModeId due to matching resolution");
                }
            }
            else {
                LimeLog.info("Current display mode is already the best display mode");
            }

            displayRefreshRate = bestMode.getRefreshRate();
        }
        // On L, we can at least tell the OS that we want a refresh rate
        else {
            float bestRefreshRate = display.getRefreshRate();
            for (float candidate : display.getSupportedRefreshRates()) {
                LimeLog.info("Examining refresh rate: "+candidate);

                if (candidate > bestRefreshRate) {
                    // Ensure the frame rate stays around 60 Hz for <= 60 FPS streams
                    if (prefConfig.fps <= 60) {
                        if (candidate >= 63) {
                            continue;
                        }
                    }

                    bestRefreshRate = candidate;
                }
            }

            LimeLog.info("Selected refresh rate: "+bestRefreshRate);
            windowLayoutParams.preferredRefreshRate = bestRefreshRate;
            displayRefreshRate = bestRefreshRate;

            // Apply the refresh rate change
            getWindow().setAttributes(windowLayoutParams);
        }

        // Until Marshmallow, we can't ask for a 4K display mode, so we'll
        // need to hint the OS to provide one.
        boolean aspectRatioMatch = false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            // We'll calculate whether we need to scale by aspect ratio. If not, we'll use
            // setFixedSize so we can handle 4K properly. The only known devices that have
            // >= 4K screens have exactly 4K screens, so we'll be able to hit this good path
            // on these devices. On Marshmallow, we can start changing to 4K manually but no
            // 4K devices run 6.0 at the moment.
            Point screenSize = new Point(0, 0);
            display.getSize(screenSize);

            double screenAspectRatio = ((double)screenSize.y) / screenSize.x;
            double streamAspectRatio = ((double)prefConfig.height) / prefConfig.width;
            if (Math.abs(screenAspectRatio - streamAspectRatio) < 0.001) {
                LimeLog.info("Stream has compatible aspect ratio with output display");
                aspectRatioMatch = true;
            }
        }

        if (prefConfig.stretchVideo || aspectRatioMatch) {
            // Set the surface to the size of the video
            streamView.getHolder().setFixedSize(prefConfig.width, prefConfig.height);
        }
        else {
            // Set the surface to scale based on the aspect ratio of the stream
            streamView.setDesiredAspectRatio((double)prefConfig.width / (double)prefConfig.height);
        }

        // Set the desired refresh rate that will get passed into setFrameRate() later
        desiredRefreshRate = displayRefreshRate;

        if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEVISION) ||
                getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            // TVs may take a few moments to switch refresh rates, and we can probably assume
            // it will be eventually activated.
            // TODO: Improve this
            return displayRefreshRate;
        }
        else {
            // Use the lower of the current refresh rate and the selected refresh rate.
            // The preferred refresh rate may not actually be applied (ex: Battery Saver mode).
            return Math.min(getWindowManager().getDefaultDisplay().getRefreshRate(), displayRefreshRate);
        }
    }

    @SuppressLint("InlinedApi")
    private final Runnable hideSystemUi = new Runnable() {
            @Override
            public void run() {
                // TODO: Do we want to use WindowInsetsController here on R+ instead of
                // SYSTEM_UI_FLAG_IMMERSIVE_STICKY? They seem to do the same thing as of S...

                // In multi-window mode on N+, we need to drop our layout flags or we'll
                // be drawing underneath the system UI.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInMultiWindowMode()) {
                    Game.this.getWindow().getDecorView().setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
                }
                else {
                    // Use immersive mode
                    Game.this.getWindow().getDecorView().setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
                            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                            View.SYSTEM_UI_FLAG_FULLSCREEN |
                            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
                }
            }
    };

    private void hideSystemUi(int delay) {
        Handler h = getWindow().getDecorView().getHandler();
        if (h != null) {
            h.removeCallbacks(hideSystemUi);
            h.postDelayed(hideSystemUi, delay);
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.N)
    public void onMultiWindowModeChanged(boolean isInMultiWindowMode) {
        super.onMultiWindowModeChanged(isInMultiWindowMode);

        // In multi-window, we don't want to use the full-screen layout
        // flag. It will cause us to collide with the system UI.
        // This function will also be called for PiP so we can cover
        // that case here too.
        if (isInMultiWindowMode) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            decoderRenderer.notifyVideoBackground();
        }
        else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            decoderRenderer.notifyVideoForeground();
        }

        // Correct the system UI visibility flags
        hideSystemUi(50);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        // Never replay a launch intent after Android has reclaimed the process.
        state.putBoolean("resumeStream", recoverable && prefConfig.vrDoffGrace && this instanceof GameXR
                && (connected || recovery.active()) && !isFinishing() && !displayedFailureDialog);
    }

    @Override
    public void finish() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(this::finish);
            return;
        }
        stopConnection();
        // The Android panels closed so the 2d panels would not float
        // beside the stream, so there is no back stack to return to. Bring the
        // PC list back instead of dropping the user at the headset home screen.
        // This has to happen before we finish, otherwise it counts as a
        // background launch and gets blocked.
        if (returnToPcView && !pcViewStarted) {
            pcViewStarted = true;

            Intent i = new Intent(this, PcView.class);
            i.setAction(Intent.ACTION_MAIN);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
        }

        super.finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        // A guarded launch can end during creation, before onStop can dismiss the spinner.
        SpinnerDialog.closeDialogs(this);
        FileLog.event("session ended");
        stopConnection();

        // The stream may still have been starting up when this activity went
        // away, in which case the normal decoder teardown never runs and the
        // XR session outlives us
        if (decoderRenderer != null && !decoderRenderer.isXrRetained()) {
            decoderRenderer.stopXrRenderer();
        }
        headsetHoldHandler.removeCallbacks(headsetHoldOver);

        if (controllerHandler != null) {
            controllerHandler.destroy();
        }
        if (keyboardTranslator != null) {
            InputManager inputManager = (InputManager) getSystemService(Context.INPUT_SERVICE);
            inputManager.unregisterInputDeviceListener(keyboardTranslator);
        }

        setStreamingWifi(false);

        if (connectedToUsbDriverService) {
            // Unbind from the discovery service
            unbindService(usbDriverServiceConnection);
        }

        // Destroy the capture provider
        inputCaptureProvider.destroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        xrPaused = false;
    }

    @Override
    protected void onPause() {
        if (this instanceof GameXR) {
            xrPaused = true;
            suspendXrInput();
        }
        if (isFinishing()) {
            // Stop any further input device notifications before we lose focus (and pointer capture)
            if (controllerHandler != null) {
                controllerHandler.stop();
            }

            // Ungrab input to prevent further input device notifications
            setInputGrabState(false);
        }

        super.onPause();
    }

    /**
     * Whether a stop now is the headset holding the launch rather than the
     * user leaving. A Quest asks "stationary or new boundary" over an app that
     * starts away from the saved boundary, and that prompt stops this
     * activity while the session waits behind it. Ending the stream on that
     * stop, as the stream always has, dropped the user back at the PC list
     * every time. So until the session has been focused once, a stop is waited
     * out, and the usual rule holds from then on.
     */
    private boolean waitingForHeadset() {
        if (!(this instanceof GameXR) || relaunchedFlat || displayedFailureDialog || isFinishing()
                || !PreferenceConfiguration.isHeadset(this)) {
            return false;
        }
        MediaCodecDecoderRenderer renderer = decoderRenderer;
        XrRenderer xrRenderer = renderer != null ? renderer.getXrRenderer() : null;
        return xrRenderer == null || !xrRenderer.hasBeenFocused();
    }

    /**
     * Whether the stream may be held for a headset taken off now: an immersive
     * session focused at least once, with the stream still up and nothing on
     * its way out. Whether it is held is the setting's call, in XrDoffGrace.
     */
    private boolean doffMayHold() {
        if (!(this instanceof GameXR) || relaunchedFlat || isFinishing()
                || !PreferenceConfiguration.isHeadset(this) || !(connecting || connected || recovery.active())) {
            return false;
        }
        MediaCodecDecoderRenderer renderer = decoderRenderer;
        XrRenderer xrRenderer = renderer != null ? renderer.getXrRenderer() : null;
        return xrRenderer != null && xrRenderer.hasBeenFocused();
    }

    // The activity stopped or its window surface went. Returns whether the
    // stream is held for the headset rather than ended, which with the setting
    // off it never is.
    private boolean doffHoldsStop(String why) {
        return doffHold != null && doffMayHold() && doffHold.activityStopped(why);
    }

    @Override
    protected void onStart() {
        super.onStart();
        activityStarted = true;
        if (stoppedForHeadset) {
            stoppedForHeadset = false;
            headsetHoldHandler.removeCallbacks(headsetHoldOver);
            FileLog.event("activity back after the headset held the launch, carrying on");
        }
        if (doffHold != null && surfaceCreated) doffHold.activityStarted();
        updateRecovery();
    }

    @Override
    protected void onStop() {
        super.onStop();
        activityStarted = false;

        if (waitingForHeadset()) {
            stoppedForHeadset = true;
            FileLog.event("activity stopped before the VR session was focused,"
                    + " waiting for the headset rather than ending the stream, for up to "
                    + (HEADSET_HOLD_MS / 1000) + " s");
            headsetHoldHandler.removeCallbacks(headsetHoldOver);
            headsetHoldHandler.postDelayed(headsetHoldOver, HEADSET_HOLD_MS);
            return;
        }
        if (doffHoldsStop("the activity stopped")) {
            return;
        }
        // Ending however it ends, so no hold outlives it
        if (doffHold != null) {
            doffHold.cancel();
        }

        SpinnerDialog.closeDialogs(this);
        Dialog.closeDialogs();

        if (virtualController != null) {
            virtualController.hide();
        }

        if (conn != null) {
            int videoFormat = decoderRenderer.getActiveVideoFormat();

            displayedFailureDialog = true;
            stopConnection();

            if (prefConfig.enableLatencyToast) {
                int averageEndToEndLat = decoderRenderer.getAverageEndToEndLatency();
                int averageDecoderLat = decoderRenderer.getAverageDecoderLatency();
                String message = null;
                if (averageEndToEndLat > 0) {
                    message = getResources().getString(R.string.conn_client_latency)+" "+averageEndToEndLat+" ms";
                    if (averageDecoderLat > 0) {
                        message += " ("+getResources().getString(R.string.conn_client_latency_hw)+" "+averageDecoderLat+" ms)";
                    }
                }
                else if (averageDecoderLat > 0) {
                    message = getResources().getString(R.string.conn_hardware_latency)+" "+averageDecoderLat+" ms";
                }

                // Add the video codec to the post-stream toast
                if (message != null) {
                    message += " [";

                    if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H264) != 0) {
                        message += "H.264";
                    }
                    else if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H265) != 0) {
                        message += "HEVC";
                    }
                    else if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_AV1) != 0) {
                        message += "AV1";
                    }
                    else {
                        message += "UNKNOWN";
                    }

                    if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_10BIT) != 0) {
                        message += " HDR";
                    }

                    message += "]";
                }

                if (message != null) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                }
            }

            // Clear the tombstone count if we terminated normally
            if (!reportedCrash && tombstonePrefs.getInt("CrashCount", 0) != 0) {
                tombstonePrefs.edit()
                        .putInt("CrashCount", 0)
                        .putInt("LastNotifiedCrashCount", 0)
                        .apply();
            }
        }

        finish();
    }

    private void setInputGrabState(boolean grab) {
        // Grab/ungrab the mouse cursor
        if (grab) {
            inputCaptureProvider.enableCapture();

            // Enabling capture may hide the cursor again, so
            // we will need to show it again.
            if (cursorVisible) {
                inputCaptureProvider.showCursor();
            }
        }
        else {
            inputCaptureProvider.disableCapture();
        }

        // Grab/ungrab system keyboard shortcuts
        setMetaKeyCaptureState(grab);

        grabbedInput = grab;
    }

    private final Runnable toggleGrab = new Runnable() {
        @Override
        public void run() {
            restoreGrab = !grabbedInput;
            setInputGrabState(restoreGrab);
        }
    };

    // Returns true if the key stroke was consumed
    private boolean handleSpecialKeys(int androidKeyCode, boolean down) {
        int modifierMask = 0;
        int nonModifierKeyCode = KeyEvent.KEYCODE_UNKNOWN;

        if (androidKeyCode == KeyEvent.KEYCODE_CTRL_LEFT ||
            androidKeyCode == KeyEvent.KEYCODE_CTRL_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_CTRL;
        }
        else if (androidKeyCode == KeyEvent.KEYCODE_SHIFT_LEFT ||
                 androidKeyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_SHIFT;
        }
        else if (androidKeyCode == KeyEvent.KEYCODE_ALT_LEFT ||
                 androidKeyCode == KeyEvent.KEYCODE_ALT_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_ALT;
        }
        else if (androidKeyCode == KeyEvent.KEYCODE_META_LEFT ||
                androidKeyCode == KeyEvent.KEYCODE_META_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_META;
        }
        else {
            nonModifierKeyCode = androidKeyCode;
        }

        if (down) {
            this.modifierFlags |= modifierMask;
        }
        else {
            this.modifierFlags &= ~modifierMask;
        }

        // Handle the special combos on the key up
        if (waitingForAllModifiersUp || specialKeyCode != KeyEvent.KEYCODE_UNKNOWN) {
            if (specialKeyCode == androidKeyCode) {
                // If this is a key up for the special key itself, eat that because the host never saw the original key down
                return true;
            }
            else if (modifierFlags != 0) {
                // While we're waiting for modifiers to come up, eat all key downs and allow all key ups to pass
                return down;
            }
            else {
                // When all modifiers are up, perform the special action
                switch (specialKeyCode) {
                    // Toggle input grab
                    case KeyEvent.KEYCODE_Z:
                        Handler h = getWindow().getDecorView().getHandler();
                        if (h != null) {
                            h.postDelayed(toggleGrab, 250);
                        }
                        break;

                    // Quit
                    case KeyEvent.KEYCODE_Q:
                        finish();
                        break;

                    // Toggle cursor visibility
                    case KeyEvent.KEYCODE_C:
                        if (!grabbedInput) {
                            inputCaptureProvider.enableCapture();
                            restoreGrab = grabbedInput = true;
                        }
                        cursorVisible = !cursorVisible;
                        if (cursorVisible) {
                            inputCaptureProvider.showCursor();
                        } else {
                            inputCaptureProvider.hideCursor();
                        }
                        break;

                    default:
                        break;
                }

                // Reset special key state
                specialKeyCode = KeyEvent.KEYCODE_UNKNOWN;
                waitingForAllModifiersUp = false;
            }
        }
        // Check if Ctrl+Alt+Shift is down when a non-modifier key is pressed
        else if ((modifierFlags & (KeyboardPacket.MODIFIER_CTRL | KeyboardPacket.MODIFIER_ALT | KeyboardPacket.MODIFIER_SHIFT)) ==
                (KeyboardPacket.MODIFIER_CTRL | KeyboardPacket.MODIFIER_ALT | KeyboardPacket.MODIFIER_SHIFT) &&
                (down && nonModifierKeyCode != KeyEvent.KEYCODE_UNKNOWN)) {
            switch (androidKeyCode) {
                case KeyEvent.KEYCODE_Z:
                case KeyEvent.KEYCODE_Q:
                case KeyEvent.KEYCODE_C:
                    // Remember that a special key combo was activated, so we can consume all key
                    // events until the modifiers come up
                    specialKeyCode = androidKeyCode;
                    waitingForAllModifiersUp = true;
                    return true;

                default:
                    // This isn't a special combo that we consume on the client side
                    return false;
            }
        }

        // Not a special combo
        return false;
    }

    // We cannot simply use modifierFlags for all key event processing, because
    // some IMEs will not generate real key events for pressing Shift. Instead
    // they will simply send key events with isShiftPressed() returning true,
    // and we will need to send the modifier flag ourselves.
    private byte getModifierState(KeyEvent event) {
        // Start with the global modifier state to ensure we cover the case
        // detailed in https://github.com/moonlight-stream/moonlight-android/issues/840
        byte modifier = getModifierState();
        if (event.isShiftPressed()) {
            modifier |= KeyboardPacket.MODIFIER_SHIFT;
        }
        if (event.isCtrlPressed()) {
            modifier |= KeyboardPacket.MODIFIER_CTRL;
        }
        if (event.isAltPressed()) {
            modifier |= KeyboardPacket.MODIFIER_ALT;
        }
        if (event.isMetaPressed()) {
            modifier |= KeyboardPacket.MODIFIER_META;
        }
        return applyKeySpecificModifiers(event.getKeyCode(), modifier);
    }

    private byte getModifierState(int keyCode) {
        return applyKeySpecificModifiers(keyCode, getModifierState());
    }

    private byte applyKeySpecificModifiers(int keyCode, byte modifier) {
        if (keyCode == KeyEvent.KEYCODE_PLUS) {
            // The host protocol has a single US =/+ virtual key, so Android's semantic plus key needs Shift.
            modifier |= KeyboardPacket.MODIFIER_SHIFT;
        }
        return modifier;
    }

    private byte getModifierState() {
        return (byte) modifierFlags;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (recovery != null && recovery.active() && (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                || event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE)) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) finish();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        return handleKeyDown(event) || super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean handleKeyDown(KeyEvent event) {
        // Pass-through virtual navigation keys
        if ((event.getFlags() & KeyEvent.FLAG_VIRTUAL_HARD_KEY) != 0) {
            return false;
        }

        // Handle a synthetic back button event that some Android OS versions
        // create as a result of a right-click. This event WILL repeat if
        // the right mouse button is held down, so we ignore those.
        int eventSource = event.getSource();
        if ((eventSource == InputDevice.SOURCE_MOUSE ||
                eventSource == InputDevice.SOURCE_MOUSE_RELATIVE) &&
                event.getKeyCode() == KeyEvent.KEYCODE_BACK) {

            // Send the right mouse button event if mouse back and forward
            // are disabled. If they are enabled, handleMotionEvent() will take
            // care of this.
            if (!prefConfig.mouseNavButtons) {
                conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_RIGHT);
            }

            // Always return true, otherwise the back press will be propagated
            // up to the parent and finish the activity.
            return true;
        }

        boolean handled = false;

        if (ControllerHandler.isGameControllerDevice(event.getDevice())) {
            // Always try the controller handler first, unless it's an alphanumeric keyboard device.
            // Otherwise, controller handler will eat keyboard d-pad events.
            handled = controllerHandler.handleButtonDown(event);
        }

        // Try the keyboard handler if it wasn't handled as a game controller
        if (!handled) {
            // Let this method take duplicate key down events
            if (handleSpecialKeys(event.getKeyCode(), true)) {
                return true;
            }

            // Pass through keyboard input if we're not grabbing
            if (!grabbedInput) {
                return false;
            }

            // We'll send it as a raw key event if we have a key mapping, otherwise we'll send it
            // as UTF-8 text (if it's a printable character).
            short translated = keyboardTranslator.translate(event.getKeyCode(), event.getDeviceId());
            if (translated == 0) {
                // Make sure it has a valid Unicode representation and it's not a dead character
                // (which we don't support). If those are true, we can send it as UTF-8 text.
                //
                // NB: We need to be sure this happens before the getRepeatCount() check because
                // UTF-8 events don't auto-repeat on the host side.
                int unicodeChar = event.getUnicodeChar();
                if ((unicodeChar & KeyCharacterMap.COMBINING_ACCENT) == 0 && (unicodeChar & KeyCharacterMap.COMBINING_ACCENT_MASK) != 0) {
                    conn.sendUtf8Text(""+(char)unicodeChar);
                    return true;
                }

                return false;
            }

            // Eat repeat down events
            if (event.getRepeatCount() > 0) {
                return true;
            }

            conn.sendKeyboardInput(translated, KeyboardPacket.KEY_DOWN, getModifierState(event),
                    keyboardTranslator.hasNormalizedMapping(event.getKeyCode(), event.getDeviceId()) ? 0 : MoonBridge.SS_KBE_FLAG_NON_NORMALIZED);
        }

        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        return handleKeyUp(event) || super.onKeyUp(keyCode, event);
    }

    @Override
    public boolean handleKeyUp(KeyEvent event) {
        // Pass-through virtual navigation keys
        if ((event.getFlags() & KeyEvent.FLAG_VIRTUAL_HARD_KEY) != 0) {
            return false;
        }

        // Handle a synthetic back button event that some Android OS versions
        // create as a result of a right-click.
        int eventSource = event.getSource();
        if ((eventSource == InputDevice.SOURCE_MOUSE ||
                eventSource == InputDevice.SOURCE_MOUSE_RELATIVE) &&
                event.getKeyCode() == KeyEvent.KEYCODE_BACK) {

            // Send the right mouse button event if mouse back and forward
            // are disabled. If they are enabled, handleMotionEvent() will take
            // care of this.
            if (!prefConfig.mouseNavButtons) {
                conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
            }

            // Always return true, otherwise the back press will be propagated
            // up to the parent and finish the activity.
            return true;
        }

        boolean handled = false;
        if (ControllerHandler.isGameControllerDevice(event.getDevice())) {
            // Always try the controller handler first, unless it's an alphanumeric keyboard device.
            // Otherwise, controller handler will eat keyboard d-pad events.
            handled = controllerHandler.handleButtonUp(event);
        }

        // Try the keyboard handler if it wasn't handled as a game controller
        if (!handled) {
            if (handleSpecialKeys(event.getKeyCode(), false)) {
                return true;
            }

            // Pass through keyboard input if we're not grabbing
            if (!grabbedInput) {
                return false;
            }

            short translated = keyboardTranslator.translate(event.getKeyCode(), event.getDeviceId());
            if (translated == 0) {
                // If we sent this event as UTF-8 on key down, also report that it was handled
                // when we get the key up event for it.
                int unicodeChar = event.getUnicodeChar();
                return (unicodeChar & KeyCharacterMap.COMBINING_ACCENT) == 0 && (unicodeChar & KeyCharacterMap.COMBINING_ACCENT_MASK) != 0;
            }

            conn.sendKeyboardInput(translated, KeyboardPacket.KEY_UP, getModifierState(event),
                    keyboardTranslator.hasNormalizedMapping(event.getKeyCode(), event.getDeviceId()) ? 0 : MoonBridge.SS_KBE_FLAG_NON_NORMALIZED);
        }

        return true;
    }

    @Override
    public boolean onKeyMultiple(int keyCode, int repeatCount, KeyEvent event) {
        return handleKeyMultiple(event) || super.onKeyMultiple(keyCode, repeatCount, event);
    }

    private boolean handleKeyMultiple(KeyEvent event) {
        // We can receive keys from a software keyboard that don't correspond to any existing
        // KEYCODE value. Android will give those to us as an ACTION_MULTIPLE KeyEvent.
        //
        // Despite the fact that the Android docs say this is unused since API level 29, these
        // events are still sent as of Android 13 for the above case.
        //
        // For other cases of ACTION_MULTIPLE, we will not report those as handled so hopefully
        // they will be passed to us again as regular singular key events.
        if (event.getKeyCode() != KeyEvent.KEYCODE_UNKNOWN || event.getCharacters() == null) {
            return false;
        }

        conn.sendUtf8Text(event.getCharacters());
        return true;
    }

    private TouchContext getTouchContext(int actionIndex)
    {
        if (actionIndex < touchContextMap.length) {
            return touchContextMap[actionIndex];
        }
        else {
            return null;
        }
    }

    @Override
    public void toggleKeyboard() {
        LimeLog.info("Toggling keyboard overlay");
        InputMethodManager inputManager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        inputManager.toggleSoftInput(0, 0);
    }

    private byte getLiTouchTypeFromEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                return MoonBridge.LI_TOUCH_EVENT_DOWN;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                if ((event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                    return MoonBridge.LI_TOUCH_EVENT_CANCEL;
                }
                else {
                    return MoonBridge.LI_TOUCH_EVENT_UP;
                }

            case MotionEvent.ACTION_MOVE:
                return MoonBridge.LI_TOUCH_EVENT_MOVE;

            case MotionEvent.ACTION_CANCEL:
                // ACTION_CANCEL applies to *all* pointers in the gesture, so it maps to CANCEL_ALL
                // rather than CANCEL. For a single pointer cancellation, that's indicated via
                // FLAG_CANCELED on a ACTION_POINTER_UP.
                // https://developer.android.com/develop/ui/views/touch-and-input/gestures/multi
                return MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL;

            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
                return MoonBridge.LI_TOUCH_EVENT_HOVER;

            case MotionEvent.ACTION_HOVER_EXIT:
                return MoonBridge.LI_TOUCH_EVENT_HOVER_LEAVE;

            case MotionEvent.ACTION_BUTTON_PRESS:
            case MotionEvent.ACTION_BUTTON_RELEASE:
                return MoonBridge.LI_TOUCH_EVENT_BUTTON_ONLY;

            default:
               return -1;
        }
    }

    private float[] getStreamViewRelativeNormalizedXY(View view, MotionEvent event, int pointerIndex) {
        float normalizedX = event.getX(pointerIndex);
        float normalizedY = event.getY(pointerIndex);

        // For the containing background view, we must subtract the origin
        // of the StreamView to get video-relative coordinates.
        if (view != streamView) {
            normalizedX -= streamView.getX();
            normalizedY -= streamView.getY();
        }

        normalizedX = Math.max(normalizedX, 0.0f);
        normalizedY = Math.max(normalizedY, 0.0f);

        normalizedX = Math.min(normalizedX, streamView.getWidth());
        normalizedY = Math.min(normalizedY, streamView.getHeight());

        normalizedX /= streamView.getWidth();
        normalizedY /= streamView.getHeight();

        return new float[] { normalizedX, normalizedY };
    }

    private static float normalizeValueInRange(float value, InputDevice.MotionRange range) {
        return (value - range.getMin()) / range.getRange();
    }

    private static float getPressureOrDistance(MotionEvent event, int pointerIndex) {
        InputDevice dev = event.getDevice();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
            case MotionEvent.ACTION_HOVER_EXIT:
                // Hover events report distance
                if (dev != null) {
                    InputDevice.MotionRange distanceRange = dev.getMotionRange(MotionEvent.AXIS_DISTANCE, event.getSource());
                    if (distanceRange != null) {
                        return normalizeValueInRange(event.getAxisValue(MotionEvent.AXIS_DISTANCE, pointerIndex), distanceRange);
                    }
                }
                return 0.0f;

            default:
                // Other events report pressure
                return event.getPressure(pointerIndex);
        }
    }

    private static short getRotationDegrees(MotionEvent event, int pointerIndex) {
        InputDevice dev = event.getDevice();
        if (dev != null) {
            if (dev.getMotionRange(MotionEvent.AXIS_ORIENTATION, event.getSource()) != null) {
                short rotationDegrees = (short) Math.toDegrees(event.getOrientation(pointerIndex));
                if (rotationDegrees < 0) {
                    rotationDegrees += 360;
                }
                return rotationDegrees;
            }
        }
        return MoonBridge.LI_ROT_UNKNOWN;
    }

    private static float[] polarToCartesian(float r, float theta) {
        return new float[] { (float)(r * Math.cos(theta)), (float)(r * Math.sin(theta)) };
    }

    private static float cartesianToR(float[] point) {
        return (float)Math.sqrt(Math.pow(point[0], 2) + Math.pow(point[1], 2));
    }

    private float[] getStreamViewNormalizedContactArea(MotionEvent event, int pointerIndex) {
        float orientation;

        // If the orientation is unknown, we'll just assume it's at a 45 degree angle and scale it by
        // X and Y scaling factors evenly.
        if (event.getDevice() == null || event.getDevice().getMotionRange(MotionEvent.AXIS_ORIENTATION, event.getSource()) == null) {
            orientation = (float)(Math.PI / 4);
        }
        else {
            orientation = event.getOrientation(pointerIndex);
        }

        float contactAreaMajor, contactAreaMinor;
        switch (event.getActionMasked()) {
            // Hover events report the tool size
            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
            case MotionEvent.ACTION_HOVER_EXIT:
                contactAreaMajor = event.getToolMajor(pointerIndex);
                contactAreaMinor = event.getToolMinor(pointerIndex);
                break;

            // Other events report contact area
            default:
                contactAreaMajor = event.getTouchMajor(pointerIndex);
                contactAreaMinor = event.getTouchMinor(pointerIndex);
                break;
        }

        // The contact area major axis is parallel to the orientation, so we simply convert
        // polar to cartesian coordinates using the orientation as theta.
        float[] contactAreaMajorCartesian = polarToCartesian(contactAreaMajor, orientation);

        // The contact area minor axis is perpendicular to the contact area major axis (and thus
        // the orientation), so rotate the orientation angle by 90 degrees.
        float[] contactAreaMinorCartesian = polarToCartesian(contactAreaMinor, (float)(orientation + (Math.PI / 2)));

        // Normalize the contact area to the stream view size
        contactAreaMajorCartesian[0] = Math.min(Math.abs(contactAreaMajorCartesian[0]), streamView.getWidth()) / streamView.getWidth();
        contactAreaMinorCartesian[0] = Math.min(Math.abs(contactAreaMinorCartesian[0]), streamView.getWidth()) / streamView.getWidth();
        contactAreaMajorCartesian[1] = Math.min(Math.abs(contactAreaMajorCartesian[1]), streamView.getHeight()) / streamView.getHeight();
        contactAreaMinorCartesian[1] = Math.min(Math.abs(contactAreaMinorCartesian[1]), streamView.getHeight()) / streamView.getHeight();

        // Convert the normalized values back into polar coordinates
        return new float[] { cartesianToR(contactAreaMajorCartesian), cartesianToR(contactAreaMinorCartesian) };
    }

    private boolean sendPenEventForPointer(View view, MotionEvent event, byte eventType, byte toolType, int pointerIndex) {
        byte penButtons = 0;
        if ((event.getButtonState() & MotionEvent.BUTTON_STYLUS_PRIMARY) != 0) {
            penButtons |= MoonBridge.LI_PEN_BUTTON_PRIMARY;
        }
        if ((event.getButtonState() & MotionEvent.BUTTON_STYLUS_SECONDARY) != 0) {
            penButtons |= MoonBridge.LI_PEN_BUTTON_SECONDARY;
        }

        byte tiltDegrees = MoonBridge.LI_TILT_UNKNOWN;
        InputDevice dev = event.getDevice();
        if (dev != null) {
            if (dev.getMotionRange(MotionEvent.AXIS_TILT, event.getSource()) != null) {
                tiltDegrees = (byte)Math.toDegrees(event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex));
            }
        }

        float[] normalizedCoords = getStreamViewRelativeNormalizedXY(view, event, pointerIndex);
        float[] normalizedContactArea = getStreamViewNormalizedContactArea(event, pointerIndex);
        return conn.sendPenEvent(eventType, toolType, penButtons,
                normalizedCoords[0], normalizedCoords[1],
                getPressureOrDistance(event, pointerIndex),
                normalizedContactArea[0], normalizedContactArea[1],
                getRotationDegrees(event, pointerIndex), tiltDegrees) != MoonBridge.LI_ERR_UNSUPPORTED;
    }

    private static byte convertToolTypeToStylusToolType(MotionEvent event, int pointerIndex) {
        switch (event.getToolType(pointerIndex)) {
            case MotionEvent.TOOL_TYPE_ERASER:
                return MoonBridge.LI_TOOL_TYPE_ERASER;
            case MotionEvent.TOOL_TYPE_STYLUS:
                return MoonBridge.LI_TOOL_TYPE_PEN;
            default:
                return MoonBridge.LI_TOOL_TYPE_UNKNOWN;
        }
    }

    private boolean trySendPenEvent(View view, MotionEvent event) {
        byte eventType = getLiTouchTypeFromEvent(event);
        if (eventType < 0) {
            return false;
        }

        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            // Move events may impact all active pointers
            boolean handledStylusEvent = false;
            for (int i = 0; i < event.getPointerCount(); i++) {
                byte toolType = convertToolTypeToStylusToolType(event, i);
                if (toolType == MoonBridge.LI_TOOL_TYPE_UNKNOWN) {
                    // Not a stylus pointer, so skip it
                    continue;
                }
                else {
                    // This pointer is a stylus, so we'll report that we handled this event
                    handledStylusEvent = true;
                }

                if (!sendPenEventForPointer(view, event, eventType, toolType, i)) {
                    // Pen events aren't supported by the host
                    return false;
                }
            }
            return handledStylusEvent;
        }
        else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            // Cancel impacts all active pointers
            return conn.sendPenEvent(MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL, MoonBridge.LI_TOOL_TYPE_UNKNOWN, (byte)0,
                    0, 0, 0, 0, 0,
                    MoonBridge.LI_ROT_UNKNOWN, MoonBridge.LI_TILT_UNKNOWN) != MoonBridge.LI_ERR_UNSUPPORTED;
        }
        else {
            // Up, Down, and Hover events are specific to the action index
            byte toolType = convertToolTypeToStylusToolType(event, event.getActionIndex());
            if (toolType == MoonBridge.LI_TOOL_TYPE_UNKNOWN) {
                // Not a stylus event
                return false;
            }
            return sendPenEventForPointer(view, event, eventType, toolType, event.getActionIndex());
        }
    }

    private boolean sendTouchEventForPointer(View view, MotionEvent event, byte eventType, int pointerIndex) {
        float[] normalizedCoords = getStreamViewRelativeNormalizedXY(view, event, pointerIndex);
        float[] normalizedContactArea = getStreamViewNormalizedContactArea(event, pointerIndex);
        return conn.sendTouchEvent(eventType, event.getPointerId(pointerIndex),
                normalizedCoords[0], normalizedCoords[1],
                getPressureOrDistance(event, pointerIndex),
                normalizedContactArea[0], normalizedContactArea[1],
                getRotationDegrees(event, pointerIndex)) != MoonBridge.LI_ERR_UNSUPPORTED;
    }

    private boolean trySendTouchEvent(View view, MotionEvent event) {
        byte eventType = getLiTouchTypeFromEvent(event);
        if (eventType < 0) {
            return false;
        }

        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            // Move events may impact all active pointers
            for (int i = 0; i < event.getPointerCount(); i++) {
                if (!sendTouchEventForPointer(view, event, eventType, i)) {
                    return false;
                }
            }
            return true;
        }
        else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            // Cancel impacts all active pointers
            return conn.sendTouchEvent(MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL, 0,
                    0, 0, 0, 0, 0,
                    MoonBridge.LI_ROT_UNKNOWN) != MoonBridge.LI_ERR_UNSUPPORTED;
        }
        else {
            // Up, Down, and Hover events are specific to the action index
            return sendTouchEventForPointer(view, event, eventType, event.getActionIndex());
        }
    }

    // Returns true if the event was consumed
    // NB: View is only present if called from a view callback
    private boolean handleMotionEvent(View view, MotionEvent event) {
        // Pass through mouse/touch/joystick input if we're not grabbing
        if (!grabbedInput) {
            return false;
        }

        int eventSource = event.getSource();
        int deviceSources = event.getDevice() != null ? event.getDevice().getSources() : 0;
        if ((eventSource & InputDevice.SOURCE_CLASS_JOYSTICK) != 0) {
            if (controllerHandler.handleMotionEvent(event)) {
                return true;
            }
        }
        else if ((deviceSources & InputDevice.SOURCE_CLASS_JOYSTICK) != 0 && controllerHandler.tryHandleTouchpadEvent(event)) {
            return true;
        }
        else if ((eventSource & InputDevice.SOURCE_CLASS_POINTER) != 0 ||
                 (eventSource & InputDevice.SOURCE_CLASS_POSITION) != 0 ||
                 eventSource == InputDevice.SOURCE_MOUSE_RELATIVE)
        {
            // This case is for mice and non-finger touch devices
            if (eventSource == InputDevice.SOURCE_MOUSE ||
                    (eventSource & InputDevice.SOURCE_CLASS_POSITION) != 0 || // SOURCE_TOUCHPAD
                    eventSource == InputDevice.SOURCE_MOUSE_RELATIVE ||
                    (event.getPointerCount() >= 1 &&
                            (event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE ||
                                    event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS ||
                                    event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER)) ||
                    eventSource == 12290) // 12290 = Samsung DeX mode desktop mouse
            {
                int buttonState = event.getButtonState();
                int changedButtons = buttonState ^ lastButtonState;

                // The DeX touchpad on the Fold 4 sends proper right click events using BUTTON_SECONDARY,
                // but doesn't send BUTTON_PRIMARY for a regular click. Instead it sends ACTION_DOWN/UP,
                // so we need to fix that up to look like a sane input event to process it correctly.
                if (eventSource == 12290) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        buttonState |= MotionEvent.BUTTON_PRIMARY;
                    }
                    else if (event.getAction() == MotionEvent.ACTION_UP) {
                        buttonState &= ~MotionEvent.BUTTON_PRIMARY;
                    }
                    else {
                        // We may be faking the primary button down from a previous event,
                        // so be sure to add that bit back into the button state.
                        buttonState |= (lastButtonState & MotionEvent.BUTTON_PRIMARY);
                    }

                    changedButtons = buttonState ^ lastButtonState;
                }

                // Ignore mouse input if we're not capturing from our input source
                if (!inputCaptureProvider.isCapturingActive()) {
                    // We return true here because otherwise the events may end up causing
                    // Android to synthesize d-pad events.
                    return true;
                }

                // Always update the position before sending any button events. If we're
                // dealing with a stylus without hover support, our position might be
                // significantly different than before.
                if (inputCaptureProvider.eventHasRelativeMouseAxes(event)) {
                    // Send the deltas straight from the motion event
                    short deltaX = (short)inputCaptureProvider.getRelativeAxisX(event);
                    short deltaY = (short)inputCaptureProvider.getRelativeAxisY(event);

                    if (deltaX != 0 || deltaY != 0) {
                        if (prefConfig.absoluteMouseMode) {
                            // NB: view may be null, but we can unconditionally use streamView because we don't need to adjust
                            // relative axis deltas for the position of the streamView within the parent's coordinate system.
                            conn.sendMouseMoveAsMousePosition(deltaX, deltaY, (short)streamView.getWidth(), (short)streamView.getHeight());
                        }
                        else {
                            conn.sendMouseMove(deltaX, deltaY);
                        }
                    }
                }
                else if ((eventSource & InputDevice.SOURCE_CLASS_POSITION) != 0) {
                    // If this input device is not associated with the view itself (like a trackpad),
                    // we'll convert the device-specific coordinates to use to send the cursor position.
                    // This really isn't ideal but it's probably better than nothing.
                    //
                    // Trackpad on newer versions of Android (Oreo and later) should be caught by the
                    // relative axes case above. If we get here, we're on an older version that doesn't
                    // support pointer capture.
                    InputDevice device = event.getDevice();
                    if (device != null) {
                        InputDevice.MotionRange xRange = device.getMotionRange(MotionEvent.AXIS_X, eventSource);
                        InputDevice.MotionRange yRange = device.getMotionRange(MotionEvent.AXIS_Y, eventSource);

                        // All touchpads coordinate planes should start at (0, 0)
                        if (xRange != null && yRange != null && xRange.getMin() == 0 && yRange.getMin() == 0) {
                            int xMax = (int)xRange.getMax();
                            int yMax = (int)yRange.getMax();

                            // Touchpads must be smaller than (65535, 65535)
                            if (xMax <= Short.MAX_VALUE && yMax <= Short.MAX_VALUE) {
                                conn.sendMousePosition((short)event.getX(), (short)event.getY(),
                                                       (short)xMax, (short)yMax);
                            }
                        }
                    }
                }
                else if (view != null && trySendPenEvent(view, event)) {
                    // If our host supports pen events, send it directly
                    return true;
                }
                else if (view != null) {
                    // Otherwise send absolute position based on the view for SOURCE_CLASS_POINTER
                    updateMousePosition(view, event);
                }

                if (event.getActionMasked() == MotionEvent.ACTION_SCROLL) {
                    // Send the vertical scroll packet
                    conn.sendMouseHighResScroll((short)(event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 120));
                    conn.sendMouseHighResHScroll((short)(event.getAxisValue(MotionEvent.AXIS_HSCROLL) * 120));
                }

                if ((changedButtons & MotionEvent.BUTTON_PRIMARY) != 0) {
                    if ((buttonState & MotionEvent.BUTTON_PRIMARY) != 0) {
                        conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_LEFT);
                    }
                    else {
                        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
                    }
                }

                // Mouse secondary or stylus primary is right click (stylus down is left click)
                if ((changedButtons & (MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_STYLUS_PRIMARY)) != 0) {
                    if ((buttonState & (MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_STYLUS_PRIMARY)) != 0) {
                        conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_RIGHT);
                    }
                    else {
                        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
                    }
                }

                // Mouse tertiary or stylus secondary is middle click
                if ((changedButtons & (MotionEvent.BUTTON_TERTIARY | MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0) {
                    if ((buttonState & (MotionEvent.BUTTON_TERTIARY | MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0) {
                        conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_MIDDLE);
                    }
                    else {
                        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_MIDDLE);
                    }
                }

                if (prefConfig.mouseNavButtons) {
                    if ((changedButtons & MotionEvent.BUTTON_BACK) != 0) {
                        if ((buttonState & MotionEvent.BUTTON_BACK) != 0) {
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_X1);
                        }
                        else {
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_X1);
                        }
                    }

                    if ((changedButtons & MotionEvent.BUTTON_FORWARD) != 0) {
                        if ((buttonState & MotionEvent.BUTTON_FORWARD) != 0) {
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_X2);
                        }
                        else {
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_X2);
                        }
                    }
                }

                // Handle stylus presses
                if (event.getPointerCount() == 1 && event.getActionIndex() == 0) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) {
                            lastAbsTouchDownTime = event.getEventTime();
                            lastAbsTouchDownX = event.getX(0);
                            lastAbsTouchDownY = event.getY(0);

                            // Stylus is left click
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_LEFT);
                        } else if (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER) {
                            lastAbsTouchDownTime = event.getEventTime();
                            lastAbsTouchDownX = event.getX(0);
                            lastAbsTouchDownY = event.getY(0);

                            // Eraser is right click
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_RIGHT);
                        }
                    }
                    else if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) {
                            lastAbsTouchUpTime = event.getEventTime();
                            lastAbsTouchUpX = event.getX(0);
                            lastAbsTouchUpY = event.getY(0);

                            // Stylus is left click
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
                        } else if (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER) {
                            lastAbsTouchUpTime = event.getEventTime();
                            lastAbsTouchUpX = event.getX(0);
                            lastAbsTouchUpY = event.getY(0);

                            // Eraser is right click
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
                        }
                    }
                }

                lastButtonState = buttonState;
            }
            // This case is for fingers
            else
            {
                if (virtualController != null &&
                        (virtualController.getControllerMode() == VirtualController.ControllerMode.MoveButtons ||
                         virtualController.getControllerMode() == VirtualController.ControllerMode.ResizeButtons)) {
                    // Ignore presses when the virtual controller is being configured
                    return true;
                }

                // If this is the parent view, we'll offset our coordinates to appear as if they
                // are relative to the StreamView like our StreamView touch events are.
                float xOffset, yOffset;
                if (view != streamView && !prefConfig.touchscreenTrackpad) {
                    xOffset = -streamView.getX();
                    yOffset = -streamView.getY();
                }
                else {
                    xOffset = 0.f;
                    yOffset = 0.f;
                }

                int actionIndex = event.getActionIndex();

                int eventX = (int)(event.getX(actionIndex) + xOffset);
                int eventY = (int)(event.getY(actionIndex) + yOffset);

                // Special handling for 3 finger gesture
                if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN &&
                        event.getPointerCount() == 3) {
                    // Three fingers down
                    threeFingerDownTime = event.getEventTime();

                    // Cancel the first and second touches to avoid
                    // erroneous events
                    for (TouchContext aTouchContext : touchContextMap) {
                        aTouchContext.cancelTouch();
                    }

                    return true;
                }

                // TODO: Re-enable native touch when have a better solution for handling
                // cancelled touches from Android gestures and 3 finger taps to activate
                // the software keyboard.
                /*if (!prefConfig.touchscreenTrackpad && trySendTouchEvent(view, event)) {
                    // If this host supports touch events and absolute touch is enabled,
                    // send it directly as a touch event.
                    return true;
                }*/

                TouchContext context = getTouchContext(actionIndex);
                if (context == null) {
                    return false;
                }

                switch (event.getActionMasked())
                {
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_DOWN:
                    for (TouchContext touchContext : touchContextMap) {
                        touchContext.setPointerCount(event.getPointerCount());
                    }
                    context.touchDownEvent(eventX, eventY, event.getEventTime(), true);
                    break;
                case MotionEvent.ACTION_POINTER_UP:
                case MotionEvent.ACTION_UP:
                    if (event.getPointerCount() == 1 &&
                            (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || (event.getFlags() & MotionEvent.FLAG_CANCELED) == 0)) {
                        // All fingers up
                        if (event.getEventTime() - threeFingerDownTime < THREE_FINGER_TAP_THRESHOLD) {
                            // This is a 3 finger tap to bring up the keyboard
                            toggleKeyboard();
                            return true;
                        }
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                        context.cancelTouch();
                    }
                    else {
                        context.touchUpEvent(eventX, eventY, event.getEventTime());
                    }

                    for (TouchContext touchContext : touchContextMap) {
                        touchContext.setPointerCount(event.getPointerCount() - 1);
                    }
                    if (actionIndex == 0 && event.getPointerCount() > 1 && !context.isCancelled()) {
                        // The original secondary touch now becomes primary
                        context.touchDownEvent(
                                (int)(event.getX(1) + xOffset),
                                (int)(event.getY(1) + yOffset),
                                event.getEventTime(), false);
                    }
                    break;
                case MotionEvent.ACTION_MOVE:
                    // ACTION_MOVE is special because it always has actionIndex == 0
                    // We'll call the move handlers for all indexes manually

                    // First process the historical events
                    for (int i = 0; i < event.getHistorySize(); i++) {
                        for (TouchContext aTouchContextMap : touchContextMap) {
                            if (aTouchContextMap.getActionIndex() < event.getPointerCount())
                            {
                                aTouchContextMap.touchMoveEvent(
                                        (int)(event.getHistoricalX(aTouchContextMap.getActionIndex(), i) + xOffset),
                                        (int)(event.getHistoricalY(aTouchContextMap.getActionIndex(), i) + yOffset),
                                        event.getHistoricalEventTime(i));
                            }
                        }
                    }

                    // Now process the current values
                    for (TouchContext aTouchContextMap : touchContextMap) {
                        if (aTouchContextMap.getActionIndex() < event.getPointerCount())
                        {
                            aTouchContextMap.touchMoveEvent(
                                    (int)(event.getX(aTouchContextMap.getActionIndex()) + xOffset),
                                    (int)(event.getY(aTouchContextMap.getActionIndex()) + yOffset),
                                    event.getEventTime());
                        }
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    for (TouchContext aTouchContext : touchContextMap) {
                        aTouchContext.cancelTouch();
                        aTouchContext.setPointerCount(0);
                    }
                    break;
                default:
                    return false;
                }
            }

            // Handled a known source
            return true;
        }

        // Unknown class
        return false;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        return handleMotionEvent(null, event) || super.onGenericMotionEvent(event);

    }

    private void updateMousePosition(View touchedView, MotionEvent event) {
        // X and Y are already relative to the provided view object
        float eventX, eventY;

        // For our StreamView itself, we can use the coordinates unmodified.
        if (touchedView == streamView) {
            eventX = event.getX(0);
            eventY = event.getY(0);
        }
        else {
            // For the containing background view, we must subtract the origin
            // of the StreamView to get video-relative coordinates.
            eventX = event.getX(0) - streamView.getX();
            eventY = event.getY(0) - streamView.getY();
        }

        if (event.getPointerCount() == 1 && event.getActionIndex() == 0 &&
                (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER ||
                event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS))
        {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_HOVER_ENTER:
                case MotionEvent.ACTION_HOVER_EXIT:
                case MotionEvent.ACTION_HOVER_MOVE:
                    if (event.getEventTime() - lastAbsTouchUpTime <= STYLUS_UP_DEAD_ZONE_DELAY &&
                            Math.sqrt(Math.pow(eventX - lastAbsTouchUpX, 2) + Math.pow(eventY - lastAbsTouchUpY, 2)) <= STYLUS_UP_DEAD_ZONE_RADIUS) {
                        // Enforce a small deadzone between touch up and hover or touch down to allow more precise double-clicking
                        return;
                    }
                    break;

                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_UP:
                    if (event.getEventTime() - lastAbsTouchDownTime <= STYLUS_DOWN_DEAD_ZONE_DELAY &&
                            Math.sqrt(Math.pow(eventX - lastAbsTouchDownX, 2) + Math.pow(eventY - lastAbsTouchDownY, 2)) <= STYLUS_DOWN_DEAD_ZONE_RADIUS) {
                        // Enforce a small deadzone between touch down and move or touch up to allow more precise double-clicking
                        return;
                    }
                    break;
            }
        }

        // We may get values slightly outside our view region on ACTION_HOVER_ENTER and ACTION_HOVER_EXIT.
        // Normalize these to the view size. We can't just drop them because we won't always get an event
        // right at the boundary of the view, so dropping them would result in our cursor never really
        // reaching the sides of the screen.
        eventX = Math.min(Math.max(eventX, 0), streamView.getWidth());
        eventY = Math.min(Math.max(eventY, 0), streamView.getHeight());

        conn.sendMousePosition((short)eventX, (short)eventY, (short)streamView.getWidth(), (short)streamView.getHeight());
    }

    @Override
    public boolean onGenericMotion(View view, MotionEvent event) {
        return handleMotionEvent(view, event);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouch(View view, MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            // Tell the OS not to buffer input events for us
            //
            // NB: This is still needed even when we call the newer requestUnbufferedDispatch()!
            view.requestUnbufferedDispatch(event);
        }

        return handleMotionEvent(view, event);
    }

    // Every callback belongs to exactly one transport. In particular, a late
    // stage failure after cancellation cannot dismiss or stop a newer stream.
    private final class Attempt implements NvConnectionListener {
        final boolean retry;

        Attempt(boolean retry) {
            this.retry = retry;
        }

        void post(Runnable action) {
            runOnUiThread(() -> {
                if (attempt == this && !isFinishing() && !isDestroyed()) action.run();
            });
        }

        @Override public void stageStarting(String stage) {
            if (!retry) post(() -> Game.this.stageStarting(stage));
        }
        @Override public void stageComplete(String stage) {}
        @Override public void stageFailed(String stage, int ports, int error) {
            if (!retry) {
                if (attempt != this) return;
                if (conn.resumeRefused()) post(() -> endRecovery(getIntent().getBooleanExtra(EXTRA_IDLE_ONLY, false)
                        && !getIntent().getBooleanExtra(EXTRA_RESUME_ONLY, false)
                        ? R.string.xrl_busy : R.string.recovery_refused));
                else if (wired != null && route != wired.usb()) post(() -> endRecovery(R.string.usb_lost));
                else Game.this.stageFailed(this, stage, ports, error);
                return;
            }
            post(() -> {
                FileLog.event("resume failed at " + stage + ", error " + error);
                if (conn.resumeRefused()) endRecovery(R.string.recovery_refused);
                else interruptStream(conn.unreachable());
            });
        }
        @Override public void connectionStarted() {
            post(() -> streamStarted(this));
            if (!retry && attempt == this) reportLaunch();
        }
        @Override public void connectionTerminated(int error) {
            if (recoverable && StreamRecovery.transportLoss(error)) {
                post(() -> {
                    if (recovery.state() == StreamRecovery.State.STARTING) {
                        // The native threads can fail just before the started callback.
                        new Thread(() -> Game.this.connectionTerminated(this, error), "Stream error").start();
                    } else {
                        interruptStream(false);
                    }
                });
            } else if (attempt == this) {
                Game.this.connectionTerminated(this, error);
            }
        }
        @Override public void connectionStatusUpdate(int status) {
            post(() -> Game.this.connectionStatusUpdate(status));
        }
        @Override public void displayMessage(String text) {
            if (!retry) post(() -> Game.this.displayMessage(text));
        }
        @Override public void displayTransientMessage(String text) {
            if (!retry) post(() -> Game.this.displayTransientMessage(text));
        }
        @Override public void rumble(short pad, short low, short high) {
            if (attempt == this && connected && !vrInputHeld) Game.this.rumble(pad, low, high);
        }
        @Override public void rumbleTriggers(short pad, short left, short right) {
            if (attempt == this && connected && !vrInputHeld) Game.this.rumbleTriggers(pad, left, right);
        }
        @Override public void setHdrMode(boolean enabled, byte[] metadata) {
            if (attempt == this) Game.this.setHdrMode(enabled, metadata);
        }
        @Override public void setMotionEventState(short pad, byte type, short rate) {
            if (attempt == this) Game.this.setMotionEventState(pad, type, rate);
        }
        @Override public void setControllerLED(short pad, byte r, byte g, byte b) {
            if (attempt == this) Game.this.setControllerLED(pad, r, g, b);
        }
    }

    private void startStream(boolean retry) {
        connecting = true;
        UiHelper.notifyStreamConnecting(this);
        decoderRenderer.setRenderTarget(streamView.getHolder());
        audioRenderer = new AndroidAudioRenderer(this, prefConfig.enableAudioFx,
                prefConfig.vrVirtualSurround, this::vrHeadYaw);
        audioRenderer.setMuted(vrInputHeld);
        if (diagnostics != null) {
            StreamSample sample = new StreamSample();
            decoderRenderer.measureInto(sample, false);
            conn.measureInto(sample);
        }
        attempt = new Attempt(retry);
        conn.start(audioRenderer, decoderRenderer, attempt);
    }

    private void sampleStream(boolean retry) {
        XrRenderer xr = decoderRenderer.getXrRenderer();
        if (diagnostics != null && xr != null) {
            diagnostics.start(conn, xr, recovery.bitrate(), retry, vrInputHeld);
        }
    }

    private void streamStarted(Attempt source) {
        if (!recovery.started(SystemClock.elapsedRealtime())) return;
        recoveryHandler.removeCallbacksAndMessages(null);
        if (spinner != null) {
            spinner.dismiss();
            spinner = null;
        }
        if (!source.retry) {
            com.limelight.launcher.Library.record(this, getIntent().getStringExtra(EXTRA_PC_UUID), app.getAppId());
        }
        if (source.retry) {
            wakeNoticeUntil = 0;
            hideProgress();
        }
        if (source.retry || route != null) {
            String message = source.retry ? getString(R.string.recovery_success) : "";
            if (route != null) message = (source.retry ? message + " · " : "") + route.label();
            if (decoderRenderer.getXrRenderer() != null) showVrNotice(message, null);
            else showFlatNotice(message, 2500);
        }
        FileLog.event("connection established at " + recovery.bitrate() + " kbps");
        connecting = false;
        sampleStream(source.retry);
        localStream = conn.localStream();
        conn.enableInput(!vrInputHeld);
        connected = true;
        if (!vrInputHeld) {
            controllerHandler.streamStarted(conn);
            if (source.retry) controllerHandler.enableSensors();
        }
        updatePipAutoEnter();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        UiHelper.notifyStreamConnected(this);
        hideSystemUi(1000);
        // Let the window regain focus before capturing the pointer.
        recoveryHandler.postDelayed(() -> {
            if (attempt == source && connected && restoreGrab && !vrInputHeld && !isFinishing()) {
                setInputGrabState(true);
            }
        }, 500);
    }

    private void onCableChanged() {
        if (route == null || !route.usb || route == wired.usb() || isFinishing()
                || displayedFailureDialog || recovery == null) return;
        if (recovery.state() == StreamRecovery.State.STARTING
                || (recovery.state() == StreamRecovery.State.LIVE && !recoverable)) {
            endRecovery(R.string.usb_lost);
        } else if (recovery.state() == StreamRecovery.State.LIVE
                || recovery.state() == StreamRecovery.State.TRYING) {
            interruptStream(false);
        }
    }

    private void interruptStream(boolean unreachable) {
        if (!recoverable || displayedFailureDialog || isFinishing() || relaunchedFlat) return;
        if (!recovery.interrupted(SystemClock.elapsedRealtime())) return;
        if (diagnostics != null) diagnostics.pause(false);
        recoveryHandler.removeCallbacksAndMessages(null);
        if (retainedXr == null) {
            retainedXr = decoderRenderer.getXrRenderer();
            if (retainedXr != null) decoderRenderer.retainXrRenderer(retainedXr);
        }
        if (connected) {
            // Keep the user's choice across another loss during the 500 ms capture delay.
            setInputGrabState(false);
            vrKeyboard.releaseAll();
            controllerHandler.disableSensors();
            for (TouchContext touch : touchContextMap) touch.cancelTouch();
            modifierFlags = lastButtonState = 0;
            lastVrPointerX = lastVrPointerY = -1;
            requestedNotificationOverlayVisibility = View.GONE;
            notificationOverlayView.setVisibility(View.GONE);
        }
        stopAttempt();
        updatePipAutoEnter();
        if (unreachable && recovery.requestWake(prefConfig.wakeOnReconnect, localStream,
                getIntent().getStringExtra(EXTRA_PC_MAC))) wakeHost();
        updateRecovery();
    }

    private void wakeHost() {
        ComputerDetails host = new ComputerDetails();
        host.macAddress = getIntent().getStringExtra(EXTRA_PC_MAC);
        host.localAddress = new ComputerDetails.AddressTuple(getIntent().getStringExtra(EXTRA_HOST),
                getIntent().getIntExtra(EXTRA_PORT, NvHTTP.DEFAULT_HTTP_PORT));
        new Thread(() -> {
            boolean sent;
            try {
                WakeOnLanSender.sendWolPacket(host);
                sent = true;
            } catch (IOException | IllegalArgumentException e) {
                sent = false;
            }
            int notice = sent ? R.string.wol_waking_pc : R.string.wol_fail;
            runOnUiThread(() -> {
                if (recovery.active() && !isFinishing()) {
                    wakeNotice = notice;
                    wakeNoticeUntil = SystemClock.elapsedRealtime() + 2000;
                    updateRecovery();
                }
            });
        }, "Wake streaming PC").start();
    }

    private void updateRecovery() {
        recoveryHandler.removeCallbacks(countdown);
        if (recovery == null || !recovery.active() || isFinishing() || !activityStarted || doffHold.holding()
                || stoppedForHeadset || (!surfaceCreated && retainedXr == null)) return;
        long now = SystemClock.elapsedRealtime();
        if (recovery.state() == StreamRecovery.State.EXHAUSTED || (tearingDown && now >= teardownDeadline)) {
            endRecovery(R.string.recovery_exhausted);
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (!tearingDown && recovery.begin(now)) {
            FileLog.event("resuming stream, attempt " + recovery.attempts());
            if (wired != null) {
                route = wired.retry();
                if (route == null) {
                    // Consume the same bounded retry budget without opening a
                    // socket on Android's default route or acquiring the bridge.
                    recovery.interrupted(now);
                    updateRecovery();
                    return;
                }
                setStreamingWifi(!route.usb);
            }
            conn = conn.newResume(getIntent().getStringExtra(EXTRA_PC_UUID), recovery.bitrate(), route);
            decoderRenderer = createDecoder();
            if (retainedXr != null) decoderRenderer.retainXrRenderer(retainedXr);
            initTouchContexts();
            startStream(true);
            recoveryHandler.postDelayed(() -> interruptStream(false), StreamRecovery.ATTEMPT_MS);
        }
        boolean waiting = recovery.state() == StreamRecovery.State.WAITING;
        long seconds = (recovery.remaining(now) + 999) / 1000;
        String title = getString(R.string.recovery_progress,
                recovery.attempts() + (waiting ? 1 : 0), StreamRecovery.LIMIT);
        if (wired != null) {
            String link = !waiting && route != null ? route.label()
                    : wired.usb() != null ? wired.usb().label() : getString(R.string.usb_lost);
            title = link + " · " + title;
        }
        if (waiting && now < wakeNoticeUntil) title = getString(wakeNotice);
        if (waiting && seconds > 0) title += " · " + seconds + " s";
        if (recovery.reduced()) title += " · " + rateLabel(recovery.bitrate());
        showProgress(title);
        // Once due, teardown completion will wake us. Do not poll the bridge.
        if (waiting && seconds > 0) {
            recoveryHandler.postDelayed(countdown, Math.min(1000, recovery.remaining(now)));
        } else if (tearingDown) {
            recoveryHandler.postDelayed(countdown, teardownDeadline - now);
        }
    }

    private String rateLabel(int kbps) {
        return String.format(Locale.getDefault(), "%.1f %s", kbps / 1000.0,
                getString(R.string.suffix_seekbar_bitrate_mbps));
    }

    private void showProgress(String title) {
        String lower = recovery.canReduce() ? rateLabel(recovery.lowerBitrate()) : null;
        if (retainedXr != null) {
            String controls = getString(R.string.recovery_cancel_vr);
            if (lower != null) controls += " · " + getString(R.string.recovery_lower_vr, lower);
            retainedXr.showRecovery(title, controls);
            return;
        }
        if (progressDialog == null) {
            progressDialog = new AlertDialog.Builder(this)
                    .setTitle(appName == null || "app".equals(appName) ? pcName : appName).setMessage(title)
                    .setNegativeButton(R.string.applist_menu_cancel, (dialog, which) -> finish())
                    .setPositiveButton(R.string.title_seekbar_bitrate, null)
                    .setOnCancelListener(dialog -> finish()).show();
            progressDialog.setCanceledOnTouchOutside(false);
            progressDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(
                    view -> onRecoveryAction(false));
        }
        progressDialog.setMessage(title);
        if (lower != null) progressDialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setText(getString(R.string.recovery_lower, lower));
        progressDialog.getButton(AlertDialog.BUTTON_POSITIVE).setVisibility(lower == null ? View.GONE : View.VISIBLE);
    }

    @Override
    public void onRecoveryAction(boolean cancel) {
        runOnUiThread(() -> {
            if (!recovery.active() || isFinishing() || doffHold.holding()) return;
            if (cancel) finish();
            else if (recovery.reduce()) updateRecovery();
        });
    }

    private void hideProgress() {
        if (progressDialog != null) {
            progressDialog.dismiss();
            progressDialog = null;
        }
        if (retainedXr != null) retainedXr.showRecovery(null, null);
    }

    private void endRecovery(int message) {
        FileLog.event("resume stopped after " + recovery.attempts() + " retries");
        if (spinner != null) {
            spinner.dismiss();
            spinner = null;
        }
        displayedFailureDialog = true;
        stopConnection();
        showStreamError(getString(R.string.conn_terminated_title), getString(message));
    }

    // Keep the decoder surface alive until the old codec has actually released
    // it. No retry can start while the previous bridge is winding down.
    private void stopAttempt() {
        if (attempt == null) return;
        attempt = null;
        synchronized (xrInputLock) {
            if (connected && this instanceof GameXR) suspendXrInput();
            connected = connecting = false;
        }
        NvConnection previous = conn;
        previous.cancelStart();
        tearingDown = true;
        teardownDeadline = SystemClock.elapsedRealtime() + StreamRecovery.ATTEMPT_MS;
        new Thread(() -> {
            previous.stop();
            runOnUiThread(() -> {
                tearingDown = false;
                releaseSessionIfDone();
                updateRecovery();
            });
        }, "Stream teardown").start();
    }

    private void releaseSessionIfDone() {
        if (retainedXr == null || tearingDown || recovery.state() != StreamRecovery.State.CLOSED) return;
        XrRenderer session = retainedXr;
        retainedXr = null;
        new Thread(() -> {
            session.prepareForStop();
            session.cleanup();
        }, "XR teardown").start();
    }

    private void stopConnection() {
        if (recovery == null || recovery.state() == StreamRecovery.State.CLOSED) return;
        recovery.close();
        if (wired != null) wired.unwatch(cableChanged);
        if (diagnostics != null) diagnostics.finish();
        setStreamingWifi(false);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        recoveryHandler.removeCallbacksAndMessages(null);
        hideProgress();
        if (retainedXr != null) retainedXr.requestStop();
        if (doffHold != null) doffHold.cancel();
        if (controllerHandler != null) controllerHandler.stop();
        if (vrKeyboard != null) vrKeyboard.releaseAll();
        stopAttempt();
        releaseSessionIfDone();
        updatePipAutoEnter();
        UiHelper.notifyStreamEnded(this);
    }

    private void stageStarting(String stage) {
        FileLog.event("stage: " + stage);
        if (spinner != null) spinner.setMessage(getString(R.string.conn_starting) + " " + stage);
    }

    private void stageFailed(Attempt source, final String stage, final int portFlags, final int errorCode) {
        FileLog.event("stage failed: " + stage + ", error " + errorCode);

        // Perform a connection test if the failure could be due to a blocked port
        // This does network I/O, so don't do it on the main thread.
        final int portTestResult = wired != null ? MoonBridge.ML_TEST_RESULT_INCONCLUSIVE
                : MoonBridge.testClientConnectivity(ServerHelper.CONNECTION_TEST_SERVER, 443, portFlags);

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (attempt != source || isFinishing() || isDestroyed()) return;
                if (spinner != null) {
                    spinner.dismiss();
                    spinner = null;
                }

                if (!displayedFailureDialog) {
                    displayedFailureDialog = true;
                    LimeLog.severe(stage + " failed: " + errorCode);

                    // If video initialization failed and the surface is still valid, display extra information for the user
                    if (stage.contains("video") && streamView.getHolder().getSurface().isValid()) {
                        Toast.makeText(Game.this, getResources().getText(R.string.video_decoder_init_failed), Toast.LENGTH_LONG).show();
                    }

                    String dialogText = getResources().getString(R.string.conn_error_msg) + " " + stage +" (error "+errorCode+")";

                    if (portFlags != 0) {
                        dialogText += "\n\n" + getResources().getString(R.string.check_ports_msg) + "\n" +
                                MoonBridge.stringifyPortFlags(portFlags, "\n");
                    }

                    if (portTestResult != MoonBridge.ML_TEST_RESULT_INCONCLUSIVE && portTestResult != 0)  {
                        dialogText += "\n\n" + getResources().getString(R.string.nettest_text_blocked);
                    }

                    showStreamError(getString(R.string.conn_error_title), dialogText);
                }
            }
        });
    }

    private void showStreamError(String title, String message) {
        if (isFinishing() || isDestroyed()) return;
        if (this instanceof GameXR && !relaunchedFlat) {
            // A failed stream may never reach the first OpenXR frame. Show
            // the error on the launcher that finish() brings back instead.
            if (returnToPcView && !pcViewStarted) {
                PcView.pendingStreamError = message;
            } else {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            }
            stopConnection();
            finish();
        } else {
            Dialog.displayDialog(this, title, message, true);
        }
    }

    private void connectionTerminated(Attempt source, final int errorCode) {
        FileLog.event("connection terminated: " + errorCode
                + (errorCode == MoonBridge.ML_ERROR_GRACEFUL_TERMINATION ? " (graceful)" : ""));

        // Perform a connection test if the failure could be due to a blocked port
        // This does network I/O, so don't do it on the main thread.
        final int portFlags = MoonBridge.getPortFlagsFromTerminationErrorCode(errorCode);
        final int portTestResult = wired != null ? MoonBridge.ML_TEST_RESULT_INCONCLUSIVE
                : MoonBridge.testClientConnectivity(ServerHelper.CONNECTION_TEST_SERVER,443, portFlags);

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (attempt != source || isFinishing() || isDestroyed()) return;
                recoveryHandler.removeCallbacksAndMessages(null);
                hideProgress();
                // Let the display go to sleep now
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

                // Stop processing controller input
                controllerHandler.stop();

                // Ungrab input
                setInputGrabState(false);

                if (!displayedFailureDialog) {
                    displayedFailureDialog = true;
                    LimeLog.severe("Connection terminated: " + errorCode);
                    // A VR session never shows the dialog's window, so it says
                    // the same on its own toast, and the stream is only
                    // stopped once that has been up long enough to read,
                    // since stopping it ends the session
                    final boolean vrNotice = errorCode != MoonBridge.ML_ERROR_GRACEFUL_TERMINATION
                            && vrSessionUp();
                    if (!vrNotice) {
                        stopConnection();
                    }

                    // Display the error dialog if it was an unexpected termination.
                    // Otherwise, just finish the activity immediately.
                    if (errorCode != MoonBridge.ML_ERROR_GRACEFUL_TERMINATION) {
                        String message;

                        if (portTestResult != MoonBridge.ML_TEST_RESULT_INCONCLUSIVE && portTestResult != 0) {
                            // If we got a blocked result, that supersedes any other error message
                            message = getResources().getString(R.string.nettest_text_blocked);
                        }
                        else {
                            switch (errorCode) {
                                case MoonBridge.ML_ERROR_NO_VIDEO_TRAFFIC:
                                    message = getResources().getString(R.string.no_video_received_error);
                                    break;

                                case MoonBridge.ML_ERROR_NO_VIDEO_FRAME:
                                    message = getResources().getString(R.string.no_frame_received_error);
                                    break;

                                case MoonBridge.ML_ERROR_UNEXPECTED_EARLY_TERMINATION:
                                case MoonBridge.ML_ERROR_PROTECTED_CONTENT:
                                    message = getResources().getString(R.string.early_termination_error);
                                    break;

                                case MoonBridge.ML_ERROR_FRAME_CONVERSION:
                                    message = getResources().getString(R.string.frame_conversion_error);
                                    break;

                                default:
                                    String errorCodeString;
                                    // We'll assume large errors are hex values
                                    if (Math.abs(errorCode) > 1000) {
                                        errorCodeString = Integer.toHexString(errorCode);
                                    }
                                    else {
                                        errorCodeString = Integer.toString(errorCode);
                                    }
                                    message = getResources().getString(R.string.conn_terminated_msg) + "\n\n" +
                                            getResources().getString(R.string.error_code_prefix) + " " + errorCodeString;
                                    break;
                            }
                        }

                        if (portFlags != 0) {
                            message += "\n\n" + getResources().getString(R.string.check_ports_msg) + "\n" +
                                    MoonBridge.stringifyPortFlags(portFlags, "\n");
                        }

                        final String title = getResources().getString(R.string.conn_terminated_title);
                        final String dialogMessage = message;
                        if (vrNotice) {
                            showVrNotice(title, message.replaceAll("\\s*\\n+\\s*", " ").trim());
                            FileLog.event("connection error said on the VR toast");
                            new Handler().postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (isFinishing() || isDestroyed()) return;
                                    stopConnection();
                                    finish();
                                }
                            }, VR_NOTICE_MS);
                        }
                        else {
                            showStreamError(title, dialogMessage);
                        }
                    }
                    else {
                        finish();
                    }
                }
            }
        });
    }

    private void connectionStatusUpdate(final int connectionStatus) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (prefConfig.disableWarnings) {
                    return;
                }

                if (connectionStatus == MoonBridge.CONN_STATUS_POOR) {
                    if (recovery.bitrate() > 5000) {
                        notificationOverlayView.setText(getResources().getString(R.string.slow_connection_msg));
                    }
                    else {
                        notificationOverlayView.setText(getResources().getString(R.string.poor_connection_msg));
                    }

                    if (requestedNotificationOverlayVisibility != View.VISIBLE && vrSessionUp()
                            && !displayedFailureDialog) {
                        showVrNotice(notificationOverlayView.getText().toString(), null);
                    }
                    requestedNotificationOverlayVisibility = View.VISIBLE;
                }
                else if (connectionStatus == MoonBridge.CONN_STATUS_OKAY) {
                    requestedNotificationOverlayVisibility = View.GONE;
                }

                if (!isHidingOverlays) {
                    notificationOverlayView.setVisibility(requestedNotificationOverlayVisibility);
                }
            }
        });
    }

    private void reportLaunch() {
        // Report this shortcut being used (off the main thread to prevent ANRs)
        ComputerDetails computer = new ComputerDetails();
        computer.name = pcName;
        computer.uuid = Game.this.getIntent().getStringExtra(EXTRA_PC_UUID);
        ShortcutHelper shortcutHelper = new ShortcutHelper(this);
        shortcutHelper.reportComputerShortcutUsed(computer);
        if (appName != null) {
            // This may be null if launched from the "Resume Session" PC context menu item
            shortcutHelper.reportGameLaunched(computer, app);
        }
    }

    private void displayMessage(final String message) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || displayedFailureDialog) return;
            if (vrSessionUp()) {
                showVrNotice(message, null);
            } else {
                Toast.makeText(Game.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void displayTransientMessage(final String message) {
        if (!prefConfig.disableWarnings) displayMessage(message);
    }

    private void rumble(short controllerNumber, short lowFreqMotor, short highFreqMotor) {
        LimeLog.info(String.format((Locale)null, "Rumble on gamepad %d: %04x %04x", controllerNumber, lowFreqMotor, highFreqMotor));

        controllerHandler.handleRumble(controllerNumber, lowFreqMotor, highFreqMotor);
    }

    private void rumbleTriggers(short controllerNumber, short leftTrigger, short rightTrigger) {
        LimeLog.info(String.format((Locale)null, "Rumble on gamepad triggers %d: %04x %04x", controllerNumber, leftTrigger, rightTrigger));

        controllerHandler.handleRumbleTriggers(controllerNumber, leftTrigger, rightTrigger);
    }

    private void setHdrMode(boolean enabled, byte[] hdrMetadata) {
        LimeLog.info("Display HDR mode: " + (enabled ? "enabled" : "disabled"));
        decoderRenderer.setHdrMode(enabled, hdrMetadata);
    }

    private void setMotionEventState(short controllerNumber, byte motionType, short reportRateHz) {
        controllerHandler.handleSetMotionEventState(controllerNumber, motionType, reportRateHz);
    }

    private void setControllerLED(short controllerNumber, byte r, byte g, byte b) {
        controllerHandler.handleSetControllerLED(controllerNumber, r, g, b);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (!surfaceCreated) {
            throw new IllegalStateException("Surface changed before creation!");
        }

        if (!attemptedConnection) {
            attemptedConnection = true;

            if (!isFinishing() && recovery.state() == StreamRecovery.State.STARTING) startStream(false);
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        float desiredFrameRate;

        surfaceCreated = true;
        // The runtime can restore the window and activity in either order.
        if (doffHold != null) {
            if (activityStarted) doffHold.activityStarted();
            updateRecovery();
        }

        // Android will pick the lowest matching refresh rate for a given frame rate value, so we want
        // to report the true FPS value if refresh rate reduction is enabled. We also report the true
        // FPS value if there's no suitable matching refresh rate. In that case, Android could try to
        // select a lower refresh rate that avoids uneven pull-down (ex: 30 Hz for a 60 FPS stream on
        // a display that maxes out at 50 Hz).
        if (mayReduceRefreshRate() || desiredRefreshRate < prefConfig.fps) {
            desiredFrameRate = prefConfig.fps;
        }
        else {
            // Otherwise, we will pretend that our frame rate matches the refresh rate we picked in
            // prepareDisplayForRendering(). This will usually be the highest refresh rate that our
            // frame rate evenly divides into, which ensures the lowest possible display latency.
            desiredFrameRate = desiredRefreshRate;
        }

        // Tell the OS about our frame rate to allow it to adapt the display refresh rate appropriately
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // We want to change frame rate even if it's not seamless, since prepareDisplayForRendering()
            // will not set the display mode on S+ if it only differs by the refresh rate. It depends
            // on us to trigger the frame rate switch here.
            holder.getSurface().setFrameRate(desiredFrameRate,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ALWAYS);
        }
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            holder.getSurface().setFrameRate(desiredFrameRate,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE);
        }

        // Disable producer throttling on the underlying surface for reduced latency
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            holder.getSurface().setProducerThrottlingEnabled(false);
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        if (!surfaceCreated) {
            throw new IllegalStateException("Surface destroyed before creation!");
        }

        surfaceCreated = false;
        if (attemptedConnection) {
            // The stream goes into the VR session rather than this surface,
            // so losing it while the headset holds the launch costs nothing
            if (waitingForHeadset()) {
                FileLog.event("window surface gone before the VR session was focused, stream kept");
                return;
            }
            if (doffHoldsStop("the window surface went")) {
                FileLog.event("window surface gone with the stream held for the headset, stream kept");
                return;
            }

            // Let the decoder know immediately that the surface is gone
            decoderRenderer.prepareForStop();

            stopConnection();
        }
    }

    @Override
    public void mouseMove(int deltaX, int deltaY) {
        conn.sendMouseMove((short) deltaX, (short) deltaY);
    }

    @Override
    public void mouseButtonEvent(int buttonId, boolean down) {
        byte buttonIndex;

        switch (buttonId)
        {
        case EvdevListener.BUTTON_LEFT:
            buttonIndex = MouseButtonPacket.BUTTON_LEFT;
            break;
        case EvdevListener.BUTTON_MIDDLE:
            buttonIndex = MouseButtonPacket.BUTTON_MIDDLE;
            break;
        case EvdevListener.BUTTON_RIGHT:
            buttonIndex = MouseButtonPacket.BUTTON_RIGHT;
            break;
        case EvdevListener.BUTTON_X1:
            buttonIndex = MouseButtonPacket.BUTTON_X1;
            break;
        case EvdevListener.BUTTON_X2:
            buttonIndex = MouseButtonPacket.BUTTON_X2;
            break;
        default:
            LimeLog.warning("Unhandled button: "+buttonId);
            return;
        }

        if (down) {
            conn.sendMouseButtonDown(buttonIndex);
        }
        else {
            conn.sendMouseButtonUp(buttonIndex);
        }
    }

    @Override
    public void mouseVScroll(byte amount) {
        conn.sendMouseScroll(amount);
    }

    @Override
    public void mouseHScroll(byte amount) {
        conn.sendMouseHScroll(amount);
    }

    @Override
    public void keyboardEvent(boolean buttonDown, short keyCode) {
        short keyMap = keyboardTranslator.translate(keyCode, -1);
        if (keyMap != 0) {
            // handleSpecialKeys() takes the Android keycode
            if (handleSpecialKeys(keyCode, buttonDown)) {
                return;
            }

            if (buttonDown) {
                conn.sendKeyboardInput(keyMap, KeyboardPacket.KEY_DOWN, getModifierState(keyCode), (byte)0);
            }
            else {
                conn.sendKeyboardInput(keyMap, KeyboardPacket.KEY_UP, getModifierState(keyCode), (byte)0);
            }
        }
    }

    @Override
    public void onSystemUiVisibilityChange(int visibility) {
        // Don't do anything if we're not connected
        if (!connected) {
            return;
        }

        // This flag is set for all devices
        if ((visibility & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) {
            hideSystemUi(2000);
        }
        else if ((visibility & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) == 0) {
            hideSystemUi(2000);
        }
    }

    // Controller pointer out of the VR session, on the renderer's frame loop
    // thread. The hit point is in 0..1 across the streamed picture, so it maps
    // straight onto an absolute mouse position the host already understands.
    @Override
    public void onVrPointerMove(float u, float v) {
        if (!connected || vrInputHeld) {
            return;
        }

        int x = (int)(u * prefConfig.width);
        int y = (int)(v * prefConfig.height);
        x = Math.max(0, Math.min(prefConfig.width - 1, x));
        y = Math.max(0, Math.min(prefConfig.height - 1, y));

        // Just clicked, so small drift is dropped rather than sent on. The
        // host stays on the pixel the click landed at, which is what a second
        // tap needs to find. lastVrPointer is left alone with it.
        if (!vrClickAnchor().onMove(x, y, SystemClock.uptimeMillis())) {
            return;
        }
        if (vrClickAnchor.holdEnd() != null) {
            Log.i(VR_CLICK_TAG, "click: hold ended by " + vrClickAnchor.holdEnd());
        }

        if (x == lastVrPointerX && y == lastVrPointerY) {
            return;
        }
        lastVrPointerX = x;
        lastVrPointerY = y;

        conn.sendMousePosition((short)x, (short)y,
                (short)prefConfig.width, (short)prefConfig.height);
    }

    // Head aim's turn, and the pointer's nudges while it is on, as relative
    // motion, which is what a game's look control reads. The host cursor is no
    // longer where the pointer last put it, so the next absolute move after
    // head aim goes off is always sent, and a click here anchors nothing.
    @Override
    public void onVrMouseMove(int dx, int dy) {
        if (!connected || vrInputHeld) {
            return;
        }
        lastVrPointerX = -1;
        lastVrPointerY = -1;
        conn.sendMouseMove((short)Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, dx)),
                (short)Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, dy)));
    }

    @Override
    public void onVrButton(int button, boolean down) {
        // A release still goes while the stream is held, so nothing sticks
        if (!connected || (down && vrInputHeld)) {
            return;
        }

        // Android can release the host mouse before another XR frame.
        // A stale frame must not release the same button a second time.
        int mask = 1 << button;
        if (((xrMouseButtons & mask) != 0) == down) return;
        xrMouseButtons ^= mask;
        byte code;
        switch (button) {
            case 1:
                code = MouseButtonPacket.BUTTON_RIGHT;
                break;
            case 2:
                code = MouseButtonPacket.BUTTON_MIDDLE;
                break;
            default:
                code = MouseButtonPacket.BUTTON_LEFT;
                break;
        }

        if (down) {
            conn.sendMouseButtonDown(code);

            if (code == MouseButtonPacket.BUTTON_LEFT) {
                long now = SystemClock.uptimeMillis();
                int atX = lastVrPointerX;
                int atY = lastVrPointerY;
                String hold = vrClickAnchor().onLeftDown(atX, atY, now);

                Log.i(VR_CLICK_TAG, "click: down " + sinceVrClick(now, vrLastLeftDownTime)
                        + "ms since down, " + sinceVrClick(now, vrLastLeftUpTime)
                        + "ms since up, at " + atX + "," + atY + ", " + hold);
                vrLastLeftDownTime = now;
            }
        }
        else {
            conn.sendMouseButtonUp(code);

            if (code == MouseButtonPacket.BUTTON_LEFT) {
                long now = SystemClock.uptimeMillis();
                Log.i(VR_CLICK_TAG, "click: up after "
                        + sinceVrClick(now, vrLastLeftDownTime) + "ms held");
                vrLastLeftUpTime = now;
                vrClickAnchor().onLeftUp();
            }
        }
    }

    // -1 for the first click of the session, where there is nothing to measure
    // back to
    private static long sinceVrClick(long now, long then) {
        return then == 0 ? -1 : now - then;
    }

    private XrClickAnchor vrClickAnchor() {
        if (vrClickAnchor == null) {
            vrClickAnchor = new XrClickAnchor(prefConfig.width);
        }
        return vrClickAnchor;
    }

    @Override
    public void onVrScroll(int clicks) {
        if (!connected || vrInputHeld) {
            return;
        }
        conn.sendMouseHighResScroll((short)(clicks * 120));
    }

    // Gamepad mode's pad, off the renderer's frame loop. The controller
    // handler keeps every pad on the main thread, so this one goes there too,
    // in the order it came. Not held back for the connection: a pad plugged
    // in before it is up is heard of with its first state, as a real one is.
    @Override
    public void onVrGamepadPlugged(final boolean plugged) {
        final ControllerHandler handler = controllerHandler;
        if (handler == null) {
            return;
        }
        runOnUiThread(() -> {
            if (plugged) {
                handler.attachXrPad();
            }
            else {
                handler.detachXrPad();
            }
        });
    }

    @Override
    public void onVrGamepadInterrupted() {
        // Drop reports still queued on the main thread. A normal quick
        // tap does not interrupt the pad, so both edges are delivered.
        padEpoch++;
    }

    @Override
    public void onVrGamepadState(final int buttons, final int leftTrigger, final int rightTrigger,
                                 final int leftX, final int leftY, final int rightX,
                                 final int rightY) {
        final ControllerHandler handler = controllerHandler;
        if (handler == null) {
            return;
        }
        long generation = vrInputGeneration();
        long epoch = padEpoch;
        runOnUiThread(() -> {
            if (epoch == padEpoch && generation != 0 && generation == vrInputGeneration()) {
                handler.reportXrPad(buttons, (byte)leftTrigger, (byte)rightTrigger,
                        (short)leftX, (short)leftY, (short)rightX, (short)rightY);
            }
        });
    }

    /**
     * A key pressed on the in world keyboard. The code is Unicode with the
     * shift already applied, and the digits, the capitals and the four control
     * codes happen to share their values with the Windows virtual keys, so
     * those go as key events, as do the Fn sheet's keys, and everything else
     * goes as text, which is what this app already does for characters it
     * cannot map. The modifiers are the Ctrl, Alt and Win held with it.
     */
    @Override
    public void onVrKey(int code, int modifiers) {
        synchronized (vrKeyboard) {
            if (connected && !vrInputHeld) vrKeyboard.type(code, modifiers);
        }
    }

    @Override
    public void onVrBinding(int key, boolean down) {
        synchronized (vrKeyboard) {
            if (connected && (!down || !vrInputHeld)) vrKeyboard.binding(key, down);
        }
    }

    // Ctrl, Alt and Win go down on the host as they light on the keyboard and
    // come up as they go out
    @Override
    public void onVrModifiers(int modifiers) {
        synchronized (vrKeyboard) {
            if (connected) vrKeyboard.hold(vrInputHeld ? 0 : modifiers);
        }
    }

    /**
     * No VR session could be started. On a headset this activity was launched
     * as an immersive app, so the shell will never show the flat surface the
     * decoder falls back to and the user would see nothing at all. The stream
     * is started again in the flat activity instead, which the shell does
     * show, with a word about why. A phone or a TV shows the flat surface as
     * it is, so nothing has to move there.
     */
    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        Boolean gazeAllowed = EyeTrackingPermission.onResult(this, requestCode, permissions,
                grantResults);
        if (gazeAllowed != null && decoderRenderer != null) {
            // A renderer not started yet reads the answer for itself
            XrRenderer xrRenderer = decoderRenderer.getXrRenderer();
            if (xrRenderer != null) {
                xrRenderer.setGazeAllowed(gazeAllowed);
            }
        }
    }

    @Override
    public void onVrUnavailable(final XrStartFailure failure) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!(Game.this instanceof GameXR) || relaunchedFlat || isFinishing()
                        || !PreferenceConfiguration.isHeadset(Game.this)) {
                    return;
                }
                relaunchedFlat = true;
                FileLog.event("VR session unavailable, restarting the stream on a flat panel");

                Intent flat = new Intent(getIntent());
                flat.setClass(Game.this, Game.class);
                flat.removeCategory("com.oculus.intent.category.VR");
                flat.putExtra(EXTRA_VR_UNAVAILABLE, true);
                flat.putExtra(EXTRA_VR_REASON, vrFailureReason(failure));
                startActivity(flat);

                // The flat activity inherits the trip back to the PC list, so
                // this one must not make it as well on the way out
                pcViewStarted = true;
                finish();
            }
        });
    }

    /**
     * The runtime ended the VR session under a running stream, so the host
     * would go on encoding to a headset showing nothing. It ends the way the
     * exit button ends it: finishing stops the stream on the way out.
     */
    @Override
    public void onVrSessionEnded(final String reason) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (isFinishing()) {
                    return;
                }
                FileLog.event("VR session ended by the runtime (" + reason + "), ending the stream");
                finish();
            }
        });
    }

    /**
     * The session went to stopping or idle after its first focus, which a
     * removed headset does where the activity is not stopped for it as well.
     * Treat it like an activity stop, including the user's opt-out.
     */
    @Override
    public void onVrSessionAway() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (doffHold != null && doffMayHold()) {
                    if (prefConfig.vrDoffGrace) doffHold.sessionAway();
                    else {
                        finish();
                    }
                }
            }
        });
    }

    // Focused again, which with the activity started ends a hold
    @Override
    public void onVrSessionBack() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (doffHold != null) {
                    doffHold.sessionBack();
                }
            }
        });
    }

    /**
     * The exit button in the session was confirmed. Finishing is the same way
     * out the quit shortcut takes, and it carries the teardown and the trip
     * back to the PC list with it, so there is nothing to disconnect here.
     * Connected or not: after an error the session can still be up showing
     * it, and the button has to leave it.
     */
    @Override
    public void onVrExit() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                finish();
            }
        });
    }

    // The one line a failed VR start gets on the flat panel
    private String vrFailureReason(XrStartFailure failure) {
        String arg = failure.reasonArg();
        return arg != null ? getResources().getString(failure.reasonRes(), arg)
                : getResources().getString(failure.reasonRes());
    }

    // Words on the notification overlay for a while, put back as they were
    // after unless the connection's own warning has taken the overlay since
    private void showFlatNotice(final String text, long ms) {
        notificationOverlayView.setText(text);
        requestedNotificationOverlayVisibility = View.VISIBLE;
        if (!isHidingOverlays) {
            notificationOverlayView.setVisibility(View.VISIBLE);
        }
        new Handler().postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!text.contentEquals(notificationOverlayView.getText())) {
                    return;
                }
                requestedNotificationOverlayVisibility = View.GONE;
                notificationOverlayView.setVisibility(View.GONE);
            }
        }, ms);
    }

    // Whether a VR session is up to say something in
    private boolean vrSessionUp() {
        MediaCodecDecoderRenderer renderer = decoderRenderer;
        return renderer != null && renderer.getXrRenderer() != null;
    }

    // Says something on the toast inside the VR session, where a 2d toast or
    // dialog is never seen. Nothing happens without a session.
    private void showVrNotice(String text, String more) {
        MediaCodecDecoderRenderer renderer = decoderRenderer;
        XrRenderer xrRenderer = renderer != null ? renderer.getXrRenderer() : null;
        if (xrRenderer != null) {
            xrRenderer.showNotice(text, more);
        }
    }

    // For the virtual surround, on the audio thread once a block. A flat
    // stream has no VR session and no head to turn.
    private float vrHeadYaw() {
        MediaCodecDecoderRenderer renderer = decoderRenderer;
        XrRenderer xrRenderer = renderer != null ? renderer.getXrRenderer() : null;
        return xrRenderer != null ? xrRenderer.getHeadYaw() : 0.0f;
    }

    // The audio track's underruns for the stats, nothing where it cannot say
    private String audioStatsLine() {
        AndroidAudioRenderer audio = audioRenderer;
        int underruns = audio != null ? audio.getUnderrunCount() : -1;
        return underruns >= 0
                ? "\n" + getString(R.string.perf_overlay_audio_underruns, underruns) : "";
    }

    @Override
    public void onPerfUpdate(final String decoderText) {
        final String text = decoderText + audioStatsLine();
        // Also goes to logcat so stats can be read over adb
        LimeLog.info("Perf overlay: " + text.replace('\n', ';'));

        // In VR the activity window is not displayed, so the stats go to the
        // renderer, which draws them as a layer inside the session
        XrRenderer xrRenderer = decoderRenderer != null ? decoderRenderer.getXrRenderer() : null;
        if (xrRenderer != null) {
            xrRenderer.setOverlayText(text);
        }

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                performanceOverlayView.setText(text);
            }
        });
    }

    @Override
    public void onUsbPermissionPromptStarting() {
        // Disable PiP auto-enter while the USB permission prompt is on-screen. This prevents
        // us from entering PiP while the user is interacting with the OS permission dialog.
        suppressPipRefCount++;
        updatePipAutoEnter();
    }

    @Override
    public void onUsbPermissionPromptCompleted() {
        suppressPipRefCount--;
        updatePipAutoEnter();
    }

    @Override
    public boolean onKey(View view, int keyCode, KeyEvent keyEvent) {
        switch (keyEvent.getAction()) {
            case KeyEvent.ACTION_DOWN:
                return handleKeyDown(keyEvent);
            case KeyEvent.ACTION_UP:
                return handleKeyUp(keyEvent);
            case KeyEvent.ACTION_MULTIPLE:
                return handleKeyMultiple(keyEvent);
            default:
                return false;
        }
    }
}
