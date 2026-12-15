package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.preference.PreferenceManager;
import android.view.Display;

import com.limelight.FileLog;
import com.limelight.binding.video.DepthPresets;
import com.limelight.binding.video.MidasDepthSource;
import com.limelight.binding.video.XrShared;
import com.limelight.nvstream.jni.MoonBridge;

public class PreferenceConfiguration {
    public enum FormatOption {
        AUTO,
        FORCE_AV1,
        FORCE_HEVC,
        FORCE_H264,
    };

    public enum AnalogStickForScrolling {
        NONE,
        RIGHT,
        LEFT
    }

    private static final String LEGACY_RES_FPS_PREF_STRING = "list_resolution_fps";
    private static final String LEGACY_ENABLE_51_SURROUND_PREF_STRING = "checkbox_51_surround";

    static final String RESOLUTION_PREF_STRING = "list_resolution";
    static final String FPS_PREF_STRING = "list_fps";
    static final String BITRATE_PREF_STRING = "seekbar_bitrate_kbps";
    private static final String BITRATE_PREF_OLD_STRING = "seekbar_bitrate";
    private static final String STRETCH_PREF_STRING = "checkbox_stretch_video";
    private static final String SOPS_PREF_STRING = "checkbox_enable_sops";
    private static final String DISABLE_TOASTS_PREF_STRING = "checkbox_disable_warnings";
    private static final String HOST_AUDIO_PREF_STRING = "checkbox_host_audio";
    static final String AUTO_DESKTOP_PREF_STRING = "checkbox_auto_launch_desktop";
    // Once a day, ask GitHub for the latest release, see UpdateCheck
    public static final String CHECK_UPDATES_PREF_STRING = "checkbox_check_updates";
    private static final String DEADZONE_PREF_STRING = "seekbar_deadzone";
    private static final String OSC_OPACITY_PREF_STRING = "seekbar_osc_opacity";
    private static final String LANGUAGE_PREF_STRING = "list_languages";
    private static final String SMALL_ICONS_PREF_STRING = "checkbox_small_icon_mode";
    private static final String MULTI_CONTROLLER_PREF_STRING = "checkbox_multi_controller";
    static final String AUDIO_CONFIG_PREF_STRING = "list_audio_config";
    private static final String USB_DRIVER_PREF_SRING = "checkbox_usb_driver";
    static final String VIDEO_FORMAT_PREF_STRING = "video_format";
    private static final String ONSCREEN_CONTROLLER_PREF_STRING = "checkbox_show_onscreen_controls";
    private static final String ONLY_L3_R3_PREF_STRING = "checkbox_only_show_L3R3";
    private static final String SHOW_GUIDE_BUTTON_PREF_STRING = "checkbox_show_guide_button";
    private static final String LEGACY_DISABLE_FRAME_DROP_PREF_STRING = "checkbox_disable_frame_drop";
    private static final String ENABLE_HDR_PREF_STRING = "checkbox_enable_hdr";
    private static final String ENABLE_PIP_PREF_STRING = "checkbox_enable_pip";
    public static final String ENABLE_PERF_OVERLAY_STRING = "checkbox_enable_perf_overlay";
    private static final String ENABLE_GL_RENDER_PATH_PREF_STRING = "checkbox_enable_gl_render_path";
    private static final String ENABLE_VR_MODE_PREF_STRING = "checkbox_enable_vr_mode";
    public static final String VR_HEAD_LOCKED_PREF_STRING = "checkbox_vr_head_locked";
    private static final String VR_DISTANCE_PREF_STRING = "seekbar_vr_distance";
    private static final String VR_SCREEN_SIZE_PREF_STRING = "seekbar_vr_screen_size";
    private static final String VR_CURVATURE_PREF_STRING = "seekbar_vr_curvature";
    public static final String VR_DEPTH_SOURCE_PREF_STRING = "list_vr_depth_source";
    // The three values of that list that name a depth model rather than a test
    // pattern. MiDaS keeps the plain "model" it has always been stored as.
    public static final String VR_DEPTH_SOURCE_EDGEPAD = "edgepad";
    public static final String VR_DEPTH_SOURCE_ZIPDEPTH = "zipdepth";
    public static final String VR_DEPTH_SOURCE_MIDAS = "model";
    public static final String VR_ENV_RES_PREF_STRING = "list_vr_env_res";
    public static final String VR_SHARPENING_PREF_STRING = "list_vr_sharpening";
    public static final String VR_SUPERSAMPLING_PREF_STRING = "list_vr_supersampling";
    private static final String VR_EYE_SWAP_PREF_STRING = "checkbox_vr_eye_swap";
    public static final String VR_PASSTHROUGH_PREF_STRING = "checkbox_vr_passthrough";
    private static final String VR_POINTER_PREF_STRING = "checkbox_vr_pointer";
    private static final String VR_GAZE_PREF_STRING = "checkbox_vr_gaze";
    private static final String VR_HAND_TRACKING_PREF_STRING = "checkbox_vr_hand_tracking";
    // Set once the hand lock hint in the session is put away with "Don't show
    // this again". Not a row in the settings, only ever written from the hint.
    static final String VR_HAND_LOCK_HINT_SEEN_PREF_STRING = "checkbox_vr_hand_lock_hint_seen";
    public static final String VR_POINTER_SLEEP_PREF_STRING = "checkbox_vr_pointer_sleep";
    public static final String VR_CLICK_SOUND_PREF_STRING = "checkbox_vr_click_sound";
    public static final String VR_DOFF_GRACE_PREF_STRING = "checkbox_vr_doff_grace";
    public static final String VR_SHOW_RAY_PREF_STRING = "checkbox_vr_show_ray";
    public static final String VR_CONTROLLER_MODEL_PREF_STRING = "checkbox_vr_controller_model";
    // Head aim, and its pixels a degree and dead zone in degrees a second, in
    // the whole units of the HEAD_AIM_ lanes in XrShared
    public static final String VR_HEAD_AIM_PREF_STRING = "checkbox_vr_head_aim";
    public static final String VR_HEAD_AIM_SENSITIVITY_PREF_STRING = "seekbar_vr_head_aim_sensitivity";
    public static final String VR_HEAD_AIM_DEADZONE_PREF_STRING = "seekbar_vr_head_aim_deadzone";
    // The shortcut on the controllers that switches gamepad mode inside a
    // session, and the three values of that list, in the PAD_SHORTCUT_ order.
    public static final String VR_GAMEPAD_TOGGLE_PREF_STRING = "list_vr_gamepad_toggle";
    public static final String VR_GAMEPAD_TOGGLE_MENU_GRIP = "menu_grip";
    public static final String VR_GAMEPAD_TOGGLE_STICKS = "sticks";
    public static final String VR_GAMEPAD_TOGGLE_TRIGGERS_GRIPS = "triggers_grips";
    // Not a setting, this is where a screen moved with the controllers is kept
    public static final String VR_SCREEN_POSE_PREF_STRING = "vr_screen_pose";
    // Nor is this: the cell the environment grid was last left on. Legacy, and
    // only read now to move an old install onto the ids below.
    public static final String VR_ENVIRONMENT_PREF_STRING = "vr_environment";
    // Where that choice lives now. An id names an environment and is forever, a
    // cell is only where it currently sits in the grid, so rearranging the grid
    // cannot scramble what anyone had picked.
    public static final String VR_ENVIRONMENT_ID_PREF_STRING = "vr_environment_id";
    // The 2D settings' list for that same choice, which keeps nothing under its
    // own key and reads and writes the id above, so it and the picker agree
    public static final String VR_ENVIRONMENT_LIST_PREF_STRING = "list_vr_environment";
    // 2 and 3, and everything from 100 up, named environments that have since
    // gone (see EnvironmentIds) and are never handed out again
    public static final int VR_ENV_PASSTHROUGH = 0;
    public static final int VR_ENV_VOID = 1;
    public static final int VR_ENV_HOME_THEATER = 4;
    public static final int VR_ENV_GRAND_CINEMA = 5;
    public static final int VR_ENV_SYNTHWAVE = 6;
    // Nor is this: a marker that the Gen 1 profile decision has been made
    public static final String GEN1_PROFILE_PREF_STRING = "perf_profile_gen1";
    // Nor this: a marker that a stored MiDaS has had its one move to ZipDepth
    public static final String ZIPDEPTH_MOVE_PREF_STRING = "depth_source_zipdepth";
    // Nor this: a marker that a stored cadence has had its one move to maps a
    // second
    public static final String DEPTH_RATE_MOVE_PREF_STRING = "depth_rate_per_second";
    public static final String VR_SEPARATION_PREF_STRING = "seekbar_vr_separation";
    private static final String VR_DEPTH_DEBUG_PREF_STRING = "checkbox_vr_depth_debug";
    // Depth maps a second. The key is the old cadence's, every Nth frame,
    // whose stored value is moved to a rate once (moveCadenceToDepthRate).
    static final String VR_DEPTH_RATE_PREF_STRING = "seekbar_vr_inference_cadence";
    public static final String VR_CONVERGENCE_PREF_STRING = "seekbar_vr_convergence";
    private static final String VR_DEPTH_SCALE_PREF_STRING = "seekbar_vr_depth_scale";
    public static final String VR_AMBILIGHT_PREF_STRING = "checkbox_vr_ambilight";
    public static final String VR_AMBILIGHT_LEVEL_PREF_STRING = "seekbar_vr_ambilight_level";
    public static final String VR_ROOM_LIGHT_PREF_STRING = "checkbox_vr_room_light";
    // Each room's own values from the headset panel's Room tab, one key per
    // room by its environment id, so room_brightness_4 is the Home Theater's.
    // Brightness and the light level are in the renderer's hundredths, the
    // size in whole percent of the room's screen. The screen light switch and
    // the glow outside a room keep their one app wide key each.
    public static final String ROOM_BRIGHTNESS_PREFIX = "room_brightness_";
    public static final String ROOM_GLOW_PREFIX = "room_glow_";
    public static final String ROOM_LIGHT_PREFIX = "room_light_";
    public static final String ROOM_SCREEN_PREFIX = "room_screen_";
    // The picture grade, one set for every session, in the whole units of
    // the PICTURE_ lanes in XrShared. The 2d seekbars and the headset panel's
    // Picture tab read and write the same keys.
    public static final String VR_PICTURE_BRIGHTNESS_PREF_STRING = "seekbar_vr_picture_brightness";
    public static final String VR_PICTURE_CONTRAST_PREF_STRING = "seekbar_vr_picture_contrast";
    public static final String VR_PICTURE_GAMMA_PREF_STRING = "seekbar_vr_picture_gamma";
    public static final String VR_PICTURE_SATURATION_PREF_STRING = "seekbar_vr_picture_saturation";
    public static final String FILE_LOG_PREF_STRING = "list_vr_file_log";
    private static final String BIND_ALL_USB_STRING = "checkbox_usb_bind_all";
    private static final String MOUSE_EMULATION_STRING = "checkbox_mouse_emulation";
    private static final String ANALOG_SCROLLING_PREF_STRING = "analog_scrolling";
    private static final String MOUSE_NAV_BUTTONS_STRING = "checkbox_mouse_nav_buttons";
    static final String UNLOCK_FPS_STRING = "checkbox_unlock_fps";
    private static final String VIBRATE_OSC_PREF_STRING = "checkbox_vibrate_osc";
    private static final String VIBRATE_FALLBACK_PREF_STRING = "checkbox_vibrate_fallback";
    private static final String VIBRATE_FALLBACK_STRENGTH_PREF_STRING = "seekbar_vibrate_fallback_strength";
    private static final String FLIP_FACE_BUTTONS_PREF_STRING = "checkbox_flip_face_buttons";
    private static final String TOUCHSCREEN_TRACKPAD_PREF_STRING = "checkbox_touchscreen_trackpad";
    private static final String LATENCY_TOAST_PREF_STRING = "checkbox_enable_post_stream_toast";
    private static final String FRAME_PACING_PREF_STRING = "frame_pacing";
    private static final String ABSOLUTE_MOUSE_MODE_PREF_STRING = "checkbox_absolute_mouse_mode";
    private static final String ENABLE_AUDIO_FX_PREF_STRING = "checkbox_enable_audiofx";
    static final String VR_VIRTUAL_SURROUND_PREF_STRING = "checkbox_vr_virtual_surround";
    private static final String REDUCE_REFRESH_RATE_PREF_STRING = "checkbox_reduce_refresh_rate";
    private static final String FULL_RANGE_PREF_STRING = "checkbox_full_range";
    private static final String GAMEPAD_TOUCHPAD_AS_MOUSE_PREF_STRING = "checkbox_gamepad_touchpad_as_mouse";
    private static final String GAMEPAD_MOTION_SENSORS_PREF_STRING = "checkbox_gamepad_motion_sensors";
    private static final String GAMEPAD_MOTION_FALLBACK_PREF_STRING = "checkbox_gamepad_motion_fallback";

    // 1440p everywhere. 4K looks better on a headset panel but costs decode
    // latency and host bitrate, and it is one list entry away for anyone who
    // wants it.
    static final String DEFAULT_RESOLUTION = "2560x1440";
    static final String DEFAULT_FPS = "90";

    // What a Gen 1 headset starts on. The depth model is most of the cost of a
    // 3D frame, so its rate is the big lever here, and 72 is what these
    // panels run at natively anyway.
    private static final String GEN1_RESOLUTION = "2560x1440";
    private static final String GEN1_FPS = "72";
    static final int GEN1_DEPTH_RATE = XrShared.DEPTH_RATE_GEN1;
    // These headsets have neither the memory nor the fill rate for a full size
    // room, so they start on the smallest tier
    private static final String GEN1_ENV_RES = "low";

    private static final boolean DEFAULT_STRETCH = false;
    private static final boolean DEFAULT_SOPS = true;
    private static final boolean DEFAULT_DISABLE_TOASTS = false;
    private static final boolean DEFAULT_HOST_AUDIO = false;
    static final boolean DEFAULT_AUTO_DESKTOP = false;
    static final boolean DEFAULT_CHECK_UPDATES = true;
    private static final int DEFAULT_DEADZONE = 7;
    private static final int DEFAULT_OPACITY = 90;
    public static final String DEFAULT_LANGUAGE = "default";
    private static final boolean DEFAULT_MULTI_CONTROLLER = true;
    private static final boolean DEFAULT_USB_DRIVER = true;
    private static final String DEFAULT_VIDEO_FORMAT = "auto";

    private static final boolean ONSCREEN_CONTROLLER_DEFAULT = false;
    private static final boolean ONLY_L3_R3_DEFAULT = false;
    private static final boolean SHOW_GUIDE_BUTTON_DEFAULT = true;
    private static final boolean DEFAULT_ENABLE_HDR = false;
    private static final boolean DEFAULT_ENABLE_PIP = false;
    private static final boolean DEFAULT_ENABLE_PERF_OVERLAY = false;
    private static final boolean DEFAULT_ENABLE_GL_RENDER_PATH = false;
    private static final boolean DEFAULT_ENABLE_VR_MODE = true;
    private static final boolean DEFAULT_VR_HEAD_LOCKED = false;
    // Tenths of a metre. 2 m at 3 m wide was reported too close and too
    // large, 3 m at 3 m wide is what a sustained session settled on.
    private static final int DEFAULT_VR_DISTANCE = 30;
    private static final int DEFAULT_VR_SCREEN_SIZE = 30;
    private static final int DEFAULT_VR_CURVATURE = 0;
    // Only an unset preference takes the new default.
    static final String DEFAULT_VR_DEPTH_SOURCE = VR_DEPTH_SOURCE_EDGEPAD;
    // Standard everywhere, which caps the room at a size every headset here can
    // hold. Gen 1 headsets are seeded onto low instead, see seedGen1PerfProfile.
    private static final String DEFAULT_VR_ENV_RES = "standard";
    private static final String DEFAULT_VR_SHARPENING = "quality";
    // Off until the owner has judged it worn: it costs compositor GPU time
    static final String DEFAULT_VR_SUPERSAMPLING = "off";
    private static final boolean DEFAULT_VR_EYE_SWAP = false;
    public static final boolean DEFAULT_VR_PASSTHROUGH = false;
    private static final boolean DEFAULT_VR_GAZE = true;
    private static final boolean DEFAULT_VR_HAND_TRACKING = true;
    // A controller's pointer goes to sleep after a few still seconds and wakes
    // when it moves. Off keeps it up however still the controller is held.
    static final boolean DEFAULT_VR_POINTER_SLEEP = true;
    // A press on the headset panels ticks, since a pinch or a look has nothing
    // under a finger to say it landed
    static final boolean DEFAULT_VR_CLICK_SOUND = true;
    // A headset taken off for a moment keeps the stream for a minute, muted,
    // rather than ending it as the activity stops
    static final boolean DEFAULT_VR_DOFF_GRACE = true;
    // The beam from a controller to the screen. Off leaves the dot where it
    // lands, for a lightgun game, and the bar turns it over for a session.
    static final boolean DEFAULT_VR_SHOW_RAY = true;
    // A generic controller drawn in each hand, where the real one is. Off, as
    // every new drawing starts.
    static final boolean DEFAULT_VR_CONTROLLER_MODEL = false;
    // Turning the head moves the host's mouse while the screen is locked to
    // it. Off, since it takes the mouse over for a game that wants it.
    static final boolean DEFAULT_VR_HEAD_AIM = false;
    // The left menu button held with the left grip, the shortcut gamepad mode
    // first shipped with
    static final String DEFAULT_VR_GAMEPAD_TOGGLE = VR_GAMEPAD_TOGGLE_MENU_GRIP;
    private static final boolean DEFAULT_VR_POINTER = true;
    // MiDaS's separation, tenths of a percent of frame width. 5 measured
    // comfortable on device and 7 already strained, once the depth map started
    // using its full range. Each model carries a pair of its own
    // (MidasDepthSource.Spec), and nothing stored means the running model's.
    public static final int DEFAULT_VR_SEPARATION = 5;
    private static final boolean DEFAULT_VR_DEPTH_DEBUG = false;
    // Maps a second, what a cadence of 3 gave a 60 fps stream. Gen 1 headsets
    // are seeded GEN1_DEPTH_RATE instead.
    static final int DEFAULT_VR_DEPTH_RATE = XrShared.DEPTH_RATE_DEFAULT;
    // Neither of these is in the 2d settings. Measured on device, neither is
    // perceptible at a comfortable separation, so they would be sliders that
    // do nothing. Convergence is on the in headset panel instead, where it sits
    // beside the depth slider that gives it something to do. Both models start
    // it here.
    public static final int DEFAULT_VR_CONVERGENCE = 50;
    private static final int DEFAULT_VR_DEPTH_SCALE = 100;
    // On at half strength, which is where the panel's tick sits. Anyone who has
    // already turned it off keeps their saved value
    public static final boolean DEFAULT_VR_AMBILIGHT = true;
    public static final int DEFAULT_VR_AMBILIGHT_LEVEL = 50;
    // Inside a room the light off the picture is most of what makes the place
    // look lit at all
    public static final boolean DEFAULT_VR_ROOM_LIGHT = true;
    // Warnings and errors by default. The file is small, and a report that
    // arrives without one is a round trip nobody wants.
    public static final String DEFAULT_FILE_LOG = "basic";
    private static final boolean DEFAULT_BIND_ALL_USB = false;
    private static final boolean DEFAULT_MOUSE_EMULATION = true;
    private static final String DEFAULT_ANALOG_STICK_FOR_SCROLLING = "right";
    private static final boolean DEFAULT_MOUSE_NAV_BUTTONS = false;
    private static final boolean DEFAULT_UNLOCK_FPS = false;
    private static final boolean DEFAULT_VIBRATE_OSC = true;
    private static final boolean DEFAULT_VIBRATE_FALLBACK = false;
    private static final int DEFAULT_VIBRATE_FALLBACK_STRENGTH = 100;
    private static final boolean DEFAULT_FLIP_FACE_BUTTONS = false;
    private static final boolean DEFAULT_TOUCHSCREEN_TRACKPAD = true;
    private static final String DEFAULT_AUDIO_CONFIG = "2"; // Stereo
    private static final boolean DEFAULT_LATENCY_TOAST = false;
    private static final String DEFAULT_FRAME_PACING = "latency";
    private static final boolean DEFAULT_ABSOLUTE_MOUSE_MODE = false;
    private static final boolean DEFAULT_ENABLE_AUDIO_FX = false;
    // Off, so a 5.1 or 7.1 stream plays as it always has unless asked
    static final boolean DEFAULT_VR_VIRTUAL_SURROUND = false;
    private static final boolean DEFAULT_REDUCE_REFRESH_RATE = false;
    private static final boolean DEFAULT_FULL_RANGE = false;
    private static final boolean DEFAULT_GAMEPAD_TOUCHPAD_AS_MOUSE = false;
    private static final boolean DEFAULT_GAMEPAD_MOTION_SENSORS = true;
    private static final boolean DEFAULT_GAMEPAD_MOTION_FALLBACK = false;

    // EnvResTier, as the renderer numbers them
    public static final int VR_ENV_RES_LOW = XrShared.ENV_RES_LOW;
    public static final int VR_ENV_RES_STANDARD = XrShared.ENV_RES_STANDARD;
    public static final int VR_ENV_RES_HIGH = XrShared.ENV_RES_HIGH;
    public static final int VR_ENV_RES_ULTRA = XrShared.ENV_RES_ULTRA;

    public static final int FRAME_PACING_MIN_LATENCY = 0;
    public static final int FRAME_PACING_BALANCED = 1;
    public static final int FRAME_PACING_CAP_FPS = 2;
    public static final int FRAME_PACING_MAX_SMOOTHNESS = 3;

    public static final String RES_360P = "640x360";
    public static final String RES_480P = "854x480";
    public static final String RES_720P = "1280x720";
    public static final String RES_1080P = "1920x1080";
    public static final String RES_1440P = "2560x1440";
    public static final String RES_4K = "3840x2160";
    public static final String RES_NATIVE = "Native";

    public int width, height, fps;
    public int bitrate;
    public FormatOption videoFormat;
    public int deadzonePercentage;
    public int oscOpacity;
    public boolean stretchVideo, enableSops, playHostAudio, disableWarnings;
    // A tap on a PC starts its Desktop app rather than showing the app list
    public boolean autoLaunchDesktop;
    // Whether the PC list asks GitHub, once a day, for a newer release
    public boolean checkUpdates;
    public String language;
    public boolean smallIconMode, multiController, usbDriver, flipFaceButtons;
    public boolean onscreenController;
    public boolean onlyL3R3;
    public boolean showGuideButton;
    public boolean enableHdr;
    public boolean enablePip;
    public boolean enablePerfOverlay;
    public boolean enableGlRenderPath;
    public boolean enableVrMode;
    public boolean vrHeadLocked;
    // Tenths of a meter
    public int vrDistance;
    public int vrScreenSize;
    // 0 to 100
    public int vrCurvature;
    // DEPTH_MODE_* from xr_shared.h, including packed stereo input
    public int vrDepthMode;
    // Which model a depth model session runs, EdgePad, ZipDepth or MiDaS. The
    // default for any other mode, since the test patterns run at its map size.
    public String vrDepthModel;
    // How large the 3d room renders per eye, one of the tiers below. The
    // renderer takes the same numbers.
    public int vrEnvResTier;
    // 0 off, 1 normal, 2 quality
    public int vrSharpening;
    // The same, for the compositor's supersampling
    public int vrSupersampling;
    public boolean vrEyeSwap;
    // Tenths of a percent of frame width
    public int vrStereoSeparation;
    public boolean vrDepthDebug;
    public boolean vrPassthrough;
    public boolean vrPointer;
    public boolean vrGaze;
    public boolean vrHandTracking;
    // Whether the hand lock hint was put away for good in an earlier session
    public boolean vrHandLockHintSeen;
    public boolean vrPointerSleep;
    public boolean vrClickSound;
    public boolean vrRateNotices;
    // Whether a removed headset holds the stream for a minute, see XrDoffGrace
    public boolean vrDoffGrace;
    public boolean autoReconnect, wakeOnReconnect;
    // Whether a session starts with the controller ray drawn
    public boolean vrShowRay;
    // Whether the bundled controller model is drawn at each hand
    public boolean vrControllerModel;
    // Whether a session starts with head aim on, how many pixels the mouse
    // moves for a degree the head turns, and how slow a turn in degrees a
    // second sends nothing
    public boolean vrHeadAim;
    public boolean vrHeadPointer;
    public boolean vrTextInput;
    public SharedPreferences vrSettings;
    public String keyboardLayout;

    public int vrHeadAimSensitivity;
    public int vrHeadAimDeadZone;
    // Which shortcut on the controllers switches them between the pointer and
    // one gamepad on the host, a PAD_SHORTCUT_ value
    public int vrGamepadToggle;
    public boolean startGamepad;
    public boolean startMotion;

    void startupInput(String mode) {
        startGamepad = "gamepad".equals(mode);
        startMotion = "motion".equals(mode);
    }
    // The most depth maps a second the model runs at. The renderer cuts it
    // for a while when the headset cannot keep up, before the display rate.
    public int vrDepthRate;
    public int vrConvergence;
    public int vrDepthScale;
    // Colours from the frame bleeding into the space around the screen, and
    // how strong that is as a percentage
    public boolean vrAmbilight;
    public int vrAmbilightLevel;
    // The same colours washed over the walls of a 3d environment
    public boolean vrRoomLight;
    // Brightness, contrast, gamma and saturation over the picture, in
    // XrShared's PICTURE_ order and units. All four at their defaults is the
    // picture as streamed.
    public int[] vrPicture;
    // The environment last picked in the headset, one of the VR_ENV_ ids, or
    // -1 before anything has been. Read for the logs only: the renderer reads
    // and writes the preference itself.
    public int vrEnvironmentId;
    // That environment's own Room tab values, or null when it is not a room.
    // For the logs too: the renderer reads every room's when it starts.
    public RoomLevels vrRoomLevels;
    // off, basic or verbose
    public String fileLogLevel;
    public boolean enableLatencyToast;
    public boolean bindAllUsb;
    public boolean mouseEmulation;
    public AnalogStickForScrolling analogStickForScrolling;
    public boolean mouseNavButtons;
    public boolean unlockFps;
    public boolean vibrateOsc;
    public boolean vibrateFallbackToDevice;
    public int vibrateFallbackToDeviceStrength;
    public boolean touchscreenTrackpad;
    public MoonBridge.AudioConfiguration audioConfiguration;
    public int framePacing;
    public boolean absoluteMouseMode;
    public boolean enableAudioFx;
    // Render a 5.1 or 7.1 stream to two ears around the screen
    public boolean vrVirtualSurround;
    public boolean reduceRefreshRate;
    public boolean fullRange;
    public boolean gamepadMotionSensors;
    public boolean gamepadTouchpadAsMouse;
    public boolean gamepadMotionSensorsFallbackToDevice;

    public static boolean isNativeResolution(int width, int height) {
        // It's not a native resolution if it matches an existing resolution option
        if (width == 640 && height == 360) {
            return false;
        }
        else if (width == 854 && height == 480) {
            return false;
        }
        else if (width == 1280 && height == 720) {
            return false;
        }
        else if (width == 1920 && height == 1080) {
            return false;
        }
        else if (width == 2560 && height == 1440) {
            return false;
        }
        else if (width == 3840 && height == 2160) {
            return false;
        }

        return true;
    }

    // If we have a screen that has semi-square dimensions, we may want to change our behavior
    // to allow any orientation and vertical+horizontal resolutions.
    public static boolean isSquarishScreen(int width, int height) {
        float longDim = Math.max(width, height);
        float shortDim = Math.min(width, height);

        // We just put the arbitrary cutoff for a square-ish screen at 1.3
        return longDim / shortDim < 1.3f;
    }

    public static boolean isSquarishScreen(Display display) {
        int width, height;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            width = display.getMode().getPhysicalWidth();
            height = display.getMode().getPhysicalHeight();
        }
        else {
            width = display.getWidth();
            height = display.getHeight();
        }

        return isSquarishScreen(width, height);
    }

    private static String convertFromLegacyResolutionString(String resString) {
        if (resString.equalsIgnoreCase("360p")) {
            return RES_360P;
        }
        else if (resString.equalsIgnoreCase("480p")) {
            return RES_480P;
        }
        else if (resString.equalsIgnoreCase("720p")) {
            return RES_720P;
        }
        else if (resString.equalsIgnoreCase("1080p")) {
            return RES_1080P;
        }
        else if (resString.equalsIgnoreCase("1440p")) {
            return RES_1440P;
        }
        else if (resString.equalsIgnoreCase("4K")) {
            return RES_4K;
        }
        else {
            // Should be unreachable
            return RES_720P;
        }
    }

    // Even dimensions for chroma subsampling. Accept ultrawide frames within
    // an 8K frame budget without multiplying untrusted integers as ints.
    static String customResolution(String width, String height) {
        try {
            int w = Integer.parseInt(width.trim());
            int h = Integer.parseInt(height.trim());
            if (w >= 320 && h >= 180 && w <= 8192 && h <= 8192
                    && ((w | h) & 1) == 0 && (long)w * h <= 7680L * 4320) {
                return w + "x" + h;
            }
        } catch (NumberFormatException ignored) {
            // Empty fields or numbers too large to parse.
        }
        return null;
    }

    private static int getWidthFromResolutionString(String resString) {
        return Integer.parseInt(resString.split("x")[0]);
    }

    private static int getHeightFromResolutionString(String resString) {
        return Integer.parseInt(resString.split("x")[1]);
    }

    private static String getResolutionString(int width, int height) {
        switch (height) {
            case 360:
                return RES_360P;
            case 480:
                return RES_480P;
            default:
            case 720:
                return RES_720P;
            case 1080:
                return RES_1080P;
            case 1440:
                return RES_1440P;
            case 2160:
                return RES_4K;
        }
    }

    // Whether this is a headset at all, as against a phone or a TV that has
    // VR mode on because it is the default. Meta and Pico both declare the
    // head tracking feature, Android XR its OpenXR one; the vendor check is
    // there for a firmware that forgets to.
    public static boolean isHeadset(Context context) {
        PackageManager pm = context.getPackageManager();
        if (pm.hasSystemFeature("android.hardware.vr.headtracking")
                || pm.hasSystemFeature("android.software.xr.api.openxr")) {
            return true;
        }
        String maker = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
        return maker.equalsIgnoreCase("pico") || maker.equalsIgnoreCase("oculus")
                || maker.equalsIgnoreCase("meta");
    }

    // Quest 2, Quest Pro and Pico 4 are the XR2 Gen 1 headsets and have a lot
    // less GPU headroom than the Gen 2 devices this was tuned on, so a full
    // rate 3D stream is too much for them.
    public static boolean isXr2Gen1Headset() {
        String model = Build.MODEL != null ? Build.MODEL : "";

        // Meta puts the marketing name in the model, but the board name is the
        // more stable of the two, so check both.
        if (model.equalsIgnoreCase("Quest 2") || model.equalsIgnoreCase("Quest Pro") ||
                "hollywood".equalsIgnoreCase(Build.DEVICE) || "seacliff".equalsIgnoreCase(Build.DEVICE)) {
            return true;
        }

        // Pico ships a model number rather than a name. The 4 and the 4
        // Enterprise are A81xx, the later headsets are not.
        boolean isPico = "pico".equalsIgnoreCase(Build.MANUFACTURER) || "pico".equalsIgnoreCase(Build.BRAND);
        return isPico && model.regionMatches(true, 0, "A81", 0, 3);
    }

    // The stored supersampling choice as the renderer takes it: 0 off, 1
    // normal, 2 quality. Anything it does not know is off, the default.
    static int supersamplingMode(String value) {
        if ("normal".equals(value)) {
            return 1;
        }
        if ("quality".equals(value)) {
            return 2;
        }
        return 0;
    }

    /** Whether a list_vr_depth_source value names a model rather than a pattern. */
    public static boolean isDepthModel(String depthSource) {
        return VR_DEPTH_SOURCE_EDGEPAD.equals(depthSource)
                || VR_DEPTH_SOURCE_ZIPDEPTH.equals(depthSource)
                || VR_DEPTH_SOURCE_MIDAS.equals(depthSource);
    }

    // Keep Gen 1 on the smaller CPU model. Packed stereo needs no model.
    public static boolean isDepthSourceOffered(String depthSource, boolean gen1) {
        return !gen1 || (!VR_DEPTH_SOURCE_MIDAS.equals(depthSource)
                && !VR_DEPTH_SOURCE_EDGEPAD.equals(depthSource));
    }

    /** The value a headset runs for a stored one: ZipDepth for unsupported models. */
    public static String depthSourceForHeadset(String depthSource, boolean gen1) {
        return isDepthSourceOffered(depthSource, gen1) ? depthSource : VR_DEPTH_SOURCE_ZIPDEPTH;
    }

    /**
     * The separation a model starts on, in tenths of a percent of frame width.
     * A session with a test pattern or with depth off takes the default
     * model's, as it takes that model's map size.
     */
    public static int defaultSeparation(String depthModel) {
        return MidasDepthSource.specFor(depthModel).defaultSeparation;
    }

    /** And the convergence it starts on, in percent. */
    public static int defaultConvergence(String depthModel) {
        return MidasDepthSource.specFor(depthModel).defaultConvergence;
    }

    // The pair as stored, or the running model's own where nothing is. Only
    // someone moving a value stores it, so a change of model moves the pair
    // nobody chose and never one somebody did.
    static int storedSeparation(SharedPreferences prefs, String depthModel) {
        // Older sliders stored up to 50. Match the live track without rewriting the snapshot.
        int units = prefs.getInt(VR_SEPARATION_PREF_STRING, defaultSeparation(depthModel));
        return Math.max(0, Math.min(XrShared.COG_SEP_STEPS, units));
    }

    static int storedConvergence(SharedPreferences prefs, String depthModel) {
        return prefs.getInt(VR_CONVERGENCE_PREF_STRING, defaultConvergence(depthModel));
    }

    /** A model's own pair as the log lines give it, separation then convergence. */
    public static String defaultPairLabel(String depthModel) {
        return defaultSeparation(depthModel) + "/" + defaultConvergence(depthModel);
    }

    /**
     * Whether a session with this depth mode starts in 3D, as the log lines
     * give it. The bar and the 3D tab can switch it off and on again for the
     * session only, and each switch is a line in the log of its own.
     */
    public static String stereoAtStartLabel(int depthMode) {
        return depthMode != XrShared.DEPTH_MODE_OFF ? "on" : "off";
    }

    static boolean handLockHintSeen(SharedPreferences prefs) {
        return prefs.getBoolean(VR_HAND_LOCK_HINT_SEEN_PREF_STRING, false);
    }

    /** The hand lock hint was put away for good: later sessions skip it. */
    public static void markHandLockHintSeen(SharedPreferences prefs) {
        prefs.edit().putBoolean(VR_HAND_LOCK_HINT_SEEN_PREF_STRING, true).apply();
    }

    static boolean pointerSleepOn(SharedPreferences prefs) {
        return prefs.getBoolean(VR_POINTER_SLEEP_PREF_STRING, DEFAULT_VR_POINTER_SLEEP);
    }

    public static boolean checkUpdatesOn(SharedPreferences prefs) {
        return prefs.getBoolean(CHECK_UPDATES_PREF_STRING, DEFAULT_CHECK_UPDATES);
    }

    static boolean clickSoundOn(SharedPreferences prefs) {
        return prefs.getBoolean(VR_CLICK_SOUND_PREF_STRING, DEFAULT_VR_CLICK_SOUND);
    }

    static boolean doffGraceOn(SharedPreferences prefs) {
        return prefs.getBoolean(VR_DOFF_GRACE_PREF_STRING, DEFAULT_VR_DOFF_GRACE);
    }

    static boolean rayShown(SharedPreferences prefs) {
        return prefs.getBoolean(VR_SHOW_RAY_PREF_STRING, DEFAULT_VR_SHOW_RAY);
    }

    static boolean controllerModelOn(SharedPreferences prefs) {
        return prefs.getBoolean(VR_CONTROLLER_MODEL_PREF_STRING, DEFAULT_VR_CONTROLLER_MODEL);
    }

    static boolean headAimOn(SharedPreferences prefs) {
        return prefs.getBoolean(VR_HEAD_AIM_PREF_STRING, DEFAULT_VR_HEAD_AIM);
    }

    /** Head aim's pixels a degree as stored, held to its lane. */
    public static int headAimSensitivity(SharedPreferences prefs) {
        int units = prefs.getInt(VR_HEAD_AIM_SENSITIVITY_PREF_STRING,
                XrShared.HEAD_AIM_SENSITIVITY_DEFAULT);
        return Math.max(XrShared.HEAD_AIM_SENSITIVITY_MIN,
                Math.min(XrShared.HEAD_AIM_SENSITIVITY_MAX, units));
    }

    /** Head aim's dead zone in degrees a second as stored, held to its lane. */
    public static int headAimDeadZone(SharedPreferences prefs) {
        int units = prefs.getInt(VR_HEAD_AIM_DEADZONE_PREF_STRING,
                XrShared.HEAD_AIM_DEADZONE_DEFAULT);
        return Math.max(XrShared.HEAD_AIM_DEADZONE_MIN,
                Math.min(XrShared.HEAD_AIM_DEADZONE_MAX, units));
    }

    /**
     * The gamepad mode shortcut as a PAD_SHORTCUT_ value. Anything it does not
     * know, an unknown value included, is the menu button and grip.
     */
    static int gamepadToggle(SharedPreferences prefs) {
        String value = prefs.getString(VR_GAMEPAD_TOGGLE_PREF_STRING, DEFAULT_VR_GAMEPAD_TOGGLE);
        if (VR_GAMEPAD_TOGGLE_STICKS.equals(value)) {
            return XrShared.PAD_SHORTCUT_STICKS;
        }
        if (VR_GAMEPAD_TOGGLE_TRIGGERS_GRIPS.equals(value)) {
            return XrShared.PAD_SHORTCUT_TRIGGERS_GRIPS;
        }
        return XrShared.PAD_SHORTCUT_MENU_GRIP;
    }

    /**
     * The gamepad mode shortcut for a log line, by its stored value, joined the
     * way that line joins its keys to their values
     */
    public static String gamepadToggleLabel(int shortcut, String join) {
        String value = shortcut == XrShared.PAD_SHORTCUT_STICKS ? VR_GAMEPAD_TOGGLE_STICKS
                : shortcut == XrShared.PAD_SHORTCUT_TRIGGERS_GRIPS
                        ? VR_GAMEPAD_TOGGLE_TRIGGERS_GRIPS : VR_GAMEPAD_TOGGLE_MENU_GRIP;
        return "gamepadShortcut" + join + value;
    }

    /**
     * The pointer's own switches and how the controllers are drawn, for a log
     * line, joined the way that line joins its keys to their values
     */
    public static String inputLabel(boolean pointerSleep, boolean showRay, boolean controllerModel,
                                    String join) {
        return "pointerSleep" + join + pointerSleep + " showRay" + join + showRay
                + " controllerModel" + join + controllerModel;
    }

    /**
     * Head aim's switch, pixels a degree and dead zone for a log line, joined
     * the way that line joins its keys to their values
     */
    public static String headAimLabel(boolean on, int sensitivity, int deadZone, String join) {
        return "headAim" + join + on + " headAimSensitivity" + join + sensitivity
                + " headAimDeadZone" + join + deadZone;
    }

    /** Which of the 3D tab's presets a separation is under that model, or none, for the logs. */
    public static String presetLabel(int separation, String depthModel) {
        return DepthPresets.name(DepthPresets.presetFor(separation, defaultSeparation(depthModel)));
    }

    /** One room's own values for the headset panel's Room tab. */
    public static final class RoomLevels {
        // Hundredths of the room as it was baked
        public final int brightness;
        public final boolean glow;
        // Hundredths of the light the room's own row gives it
        public final int light;
        // Whole percent of the room's screen
        public final int screen;

        public RoomLevels(int brightness, boolean glow, int light, int screen) {
            this.brightness = brightness;
            this.glow = glow;
            this.light = light;
            this.screen = screen;
        }

        // All four for a log line, joined the way that line joins its keys to
        // their values
        public String describe(String join) {
            return "roomBrightness" + join + brightness + " roomGlow" + join + glow
                    + " roomLight" + join + light + " roomScreen" + join + screen;
        }
    }

    /** Whether an environment id is one of the baked rooms, which keep values of their own. */
    public static boolean isRoomEnvironment(int envId) {
        return envId == VR_ENV_HOME_THEATER || envId == VR_ENV_GRAND_CINEMA
                || envId == VR_ENV_SYNTHWAVE;
    }

    public static String roomBrightnessKey(int envId) {
        return ROOM_BRIGHTNESS_PREFIX + envId;
    }

    public static String roomGlowKey(int envId) {
        return ROOM_GLOW_PREFIX + envId;
    }

    public static String roomLightKey(int envId) {
        return ROOM_LIGHT_PREFIX + envId;
    }

    public static String roomScreenKey(int envId) {
        return ROOM_SCREEN_PREFIX + envId;
    }

    // Where each room starts, which is its row in the renderer's room table,
    // read off the same constants so the two cannot drift apart
    public static int defaultRoomBrightness(int envId) {
        switch (envId) {
            case VR_ENV_HOME_THEATER: return XrShared.ROOM_THEATER_BRIGHTNESS;
            case VR_ENV_GRAND_CINEMA: return XrShared.ROOM_GRAND_CINEMA_BRIGHTNESS;
            case VR_ENV_SYNTHWAVE: return XrShared.ROOM_SYNTHWAVE_BRIGHTNESS;
            default: return 100;
        }
    }

    public static boolean defaultRoomGlow(int envId) {
        switch (envId) {
            case VR_ENV_HOME_THEATER: return XrShared.ROOM_THEATER_GLOW != 0;
            case VR_ENV_GRAND_CINEMA: return XrShared.ROOM_GRAND_CINEMA_GLOW != 0;
            case VR_ENV_SYNTHWAVE: return XrShared.ROOM_SYNTHWAVE_GLOW != 0;
            default: return DEFAULT_VR_AMBILIGHT;
        }
    }

    // The same in every room
    public static int defaultRoomLight() {
        return XrShared.ROOM_LIGHT_DEFAULT;
    }

    public static int defaultRoomScreen(int envId) {
        switch (envId) {
            case VR_ENV_HOME_THEATER: return XrShared.ROOM_THEATER_SCREEN;
            case VR_ENV_GRAND_CINEMA: return XrShared.ROOM_GRAND_CINEMA_SCREEN;
            case VR_ENV_SYNTHWAVE: return XrShared.ROOM_SYNTHWAVE_SCREEN;
            default: return XrShared.ROOM_SCREEN_MAX;
        }
    }

    public static boolean roomResizable(int envId) {
        switch (envId) {
            case VR_ENV_HOME_THEATER: return XrShared.ROOM_THEATER_RESIZABLE != 0;
            case VR_ENV_GRAND_CINEMA: return XrShared.ROOM_GRAND_CINEMA_RESIZABLE != 0;
            case VR_ENV_SYNTHWAVE: return XrShared.ROOM_SYNTHWAVE_RESIZABLE != 0;
            default: return false;
        }
    }

    /**
     * The size a room hangs its picture at for a stored percent: a quarter of
     * its screen to all of it where the room may be resized, and all of it in
     * a room that keeps its picture whole, whatever was stored.
     */
    public static int clampRoomScreen(int envId, int percent) {
        if (!roomResizable(envId)) {
            return XrShared.ROOM_SCREEN_MAX;
        }
        return Math.max(XrShared.ROOM_SCREEN_MIN, Math.min(XrShared.ROOM_SCREEN_MAX, percent));
    }

    /** One room's values as stored, the room's own defaults where nothing is, each in its lane. */
    public static RoomLevels readRoomLevels(SharedPreferences prefs, int envId) {
        int brightness = prefs.getInt(roomBrightnessKey(envId), defaultRoomBrightness(envId));
        int light = prefs.getInt(roomLightKey(envId), defaultRoomLight());
        return new RoomLevels(
                Math.max(XrShared.ROOM_BRIGHTNESS_MIN,
                        Math.min(XrShared.ROOM_BRIGHTNESS_MAX, brightness)),
                prefs.getBoolean(roomGlowKey(envId), defaultRoomGlow(envId)),
                Math.max(XrShared.ROOM_LIGHT_MIN, Math.min(XrShared.ROOM_LIGHT_MAX, light)),
                clampRoomScreen(envId, prefs.getInt(roomScreenKey(envId),
                        defaultRoomScreen(envId))));
    }

    /** The key a picture value is kept under, by its PICTURE_ row. */
    public static String pictureKey(int row) {
        switch (row) {
            case XrShared.PICTURE_CONTRAST: return VR_PICTURE_CONTRAST_PREF_STRING;
            case XrShared.PICTURE_GAMMA: return VR_PICTURE_GAMMA_PREF_STRING;
            case XrShared.PICTURE_SATURATION: return VR_PICTURE_SATURATION_PREF_STRING;
            default: return VR_PICTURE_BRIGHTNESS_PREF_STRING;
        }
    }

    /** Where a picture row starts, the picture as streamed. */
    public static int pictureDefault(int row) {
        switch (row) {
            case XrShared.PICTURE_CONTRAST: return XrShared.PICTURE_CONTRAST_DEFAULT;
            case XrShared.PICTURE_GAMMA: return XrShared.PICTURE_GAMMA_DEFAULT;
            case XrShared.PICTURE_SATURATION: return XrShared.PICTURE_SATURATION_DEFAULT;
            default: return XrShared.PICTURE_BRIGHTNESS_DEFAULT;
        }
    }

    /** A picture value held to its row's lane. */
    public static int clampPicture(int row, int units) {
        int min, max;
        switch (row) {
            case XrShared.PICTURE_CONTRAST:
                min = XrShared.PICTURE_CONTRAST_MIN;
                max = XrShared.PICTURE_CONTRAST_MAX;
                break;
            case XrShared.PICTURE_GAMMA:
                min = XrShared.PICTURE_GAMMA_MIN;
                max = XrShared.PICTURE_GAMMA_MAX;
                break;
            case XrShared.PICTURE_SATURATION:
                min = XrShared.PICTURE_SATURATION_MIN;
                max = XrShared.PICTURE_SATURATION_MAX;
                break;
            default:
                min = XrShared.PICTURE_BRIGHTNESS_MIN;
                max = XrShared.PICTURE_BRIGHTNESS_MAX;
                break;
        }
        return Math.max(min, Math.min(max, units));
    }

    /** All four picture values as stored, each in its lane, the defaults where nothing is. */
    public static int[] readPicture(SharedPreferences prefs) {
        int[] picture = new int[XrShared.PICTURE_VALUES];
        for (int row = 0; row < picture.length; row++) {
            picture[row] = clampPicture(row, prefs.getInt(pictureKey(row), pictureDefault(row)));
        }
        return picture;
    }

    /** The four picture values for a log line, joined the way that line joins its keys to their values. */
    public static String pictureLabel(int[] picture, String join) {
        return "pictureBrightness" + join + picture[XrShared.PICTURE_BRIGHTNESS]
                + " pictureContrast" + join + picture[XrShared.PICTURE_CONTRAST]
                + " pictureGamma" + join + picture[XrShared.PICTURE_GAMMA]
                + " pictureSaturation" + join + picture[XrShared.PICTURE_SATURATION];
    }

    // Moves a stored MiDaS to ZipDepth, once. Installs from before ZipDepth
    // have "model" stored whether anyone chose it or setDefaultValues wrote
    // it, and the two cannot be told apart, so everyone gets the new default
    // once and anything chosen after that sticks. Returns whether it moved.
    static boolean moveDepthSourceToZipDepth(SharedPreferences prefs) {
        if (prefs.contains(ZIPDEPTH_MOVE_PREF_STRING)) {
            return false;
        }
        boolean move = VR_DEPTH_SOURCE_MIDAS.equals(
                prefs.getString(VR_DEPTH_SOURCE_PREF_STRING, null));
        SharedPreferences.Editor editor = prefs.edit();
        if (move) {
            editor.putString(VR_DEPTH_SOURCE_PREF_STRING, VR_DEPTH_SOURCE_ZIPDEPTH);
        }
        editor.putBoolean(ZIPDEPTH_MOVE_PREF_STRING, move);
        editor.apply();
        return move;
    }

    // Runs from the application before any activity applies the xml defaults
    public static void migrateDepthSource(Context context) {
        if (moveDepthSourceToZipDepth(PreferenceManager.getDefaultSharedPreferences(context))) {
            FileLog.event("depth model: legacy MiDaS setting moved to ZipDepth");
        }
    }

    // The depth maps a second a stored cadence comes to. Cadence c on a stream
    // at f fps was f/c maps a second, and f is not known here, so 60 stands
    // in for it: 1 is 45, the most there is, 2 is 30, 3 is 20, 4 is 15, 5 is
    // 12 and 6 is 10.
    static int depthRateForCadence(int cadence) {
        if (cadence <= 1) {
            return XrShared.DEPTH_RATE_MAX;
        }
        return clampDepthRate(Math.round(60.0f / cadence));
    }

    static int clampDepthRate(int perSecond) {
        return Math.max(XrShared.DEPTH_RATE_MIN, Math.min(XrShared.DEPTH_RATE_MAX, perSecond));
    }

    // The stored rate in range, or where this headset starts with nothing
    // stored
    static int storedDepthRate(SharedPreferences prefs, boolean gen1) {
        return clampDepthRate(prefs.getInt(VR_DEPTH_RATE_PREF_STRING,
                gen1 ? GEN1_DEPTH_RATE : DEFAULT_VR_DEPTH_RATE));
    }

    // Moves a stored cadence to the rate it stood for, once, under the same
    // key. Has to run before the Gen 1 seed and the xml defaults, which write
    // rates there. Returns the cadence moved, or 0 for none.
    static int moveCadenceToDepthRate(SharedPreferences prefs) {
        if (prefs.contains(DEPTH_RATE_MOVE_PREF_STRING)) {
            return 0;
        }
        int cadence = prefs.contains(VR_DEPTH_RATE_PREF_STRING)
                ? prefs.getInt(VR_DEPTH_RATE_PREF_STRING, 0) : 0;
        SharedPreferences.Editor editor = prefs.edit();
        if (cadence > 0) {
            editor.putInt(VR_DEPTH_RATE_PREF_STRING, depthRateForCadence(cadence));
        }
        editor.putBoolean(DEPTH_RATE_MOVE_PREF_STRING, cadence > 0);
        editor.apply();
        return cadence;
    }

    public static void migrateDepthRate(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        int cadence = moveCadenceToDepthRate(prefs);
        if (cadence > 0) {
            FileLog.event("depth rate: stored cadence " + cadence + " moved to "
                    + depthRateForCadence(cadence) + " maps a second");
        }
    }

    // A Gen 1 headset gets a gentler starting point, written before the xml
    // defaults are applied so it only lands on a fresh install. Whether the
    // key exists says the decision was made, its value says the profile was
    // actually applied rather than an existing install being left alone.
    public static void seedGen1PerfProfile(Context context) {
        if (!isXr2Gen1Headset()) {
            return;
        }

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);

        // The room size tier is newer than the marker, so it is seeded even on
        // an install that already carries one, which would otherwise be moved
        // off the small room it has been drawing all along. The key does not
        // exist until it has been picked or seeded, so a choice already made
        // is still left alone.
        if (!prefs.contains(VR_ENV_RES_PREF_STRING)) {
            prefs.edit().putString(VR_ENV_RES_PREF_STRING, GEN1_ENV_RES).apply();
            FileLog.event("perf profile: XR2 Gen 1 headset, environment res " + GEN1_ENV_RES);
        }

        if (prefs.contains(GEN1_PROFILE_PREF_STRING)) {
            return;
        }

        // The legacy key carries both res and fps, so an install that still
        // has it counts as having chosen them
        boolean seedResFps = !prefs.contains(LEGACY_RES_FPS_PREF_STRING);
        boolean seedResolution = seedResFps && !prefs.contains(RESOLUTION_PREF_STRING);
        boolean seedFps = seedResFps && !prefs.contains(FPS_PREF_STRING);
        boolean seedDepthRate = !prefs.contains(VR_DEPTH_RATE_PREF_STRING);
        boolean appliedAny = seedResolution || seedFps || seedDepthRate;

        SharedPreferences.Editor editor = prefs.edit();
        StringBuilder applied = new StringBuilder();
        if (seedResolution) {
            editor.putString(RESOLUTION_PREF_STRING, GEN1_RESOLUTION);
            applied.append(GEN1_RESOLUTION);
        }
        if (seedFps) {
            editor.putString(FPS_PREF_STRING, GEN1_FPS);
            applied.append(applied.length() > 0 ? " " : "").append(GEN1_FPS).append(" fps");
        }
        if (seedDepthRate) {
            editor.putInt(VR_DEPTH_RATE_PREF_STRING, GEN1_DEPTH_RATE);
            applied.append(applied.length() > 0 ? " " : "").append("depth ")
                    .append(GEN1_DEPTH_RATE).append(" maps/s");
        }
        editor.putBoolean(GEN1_PROFILE_PREF_STRING, appliedAny);
        editor.apply();

        FileLog.event("perf profile: XR2 Gen 1 headset (" + Build.MANUFACTURER + " " + Build.MODEL
                + "/" + Build.DEVICE + "), "
                + (appliedAny ? "applied " + applied : "existing settings left alone"));
    }

    public static int getDefaultBitrate(String resString, String fpsString) {
        int width = getWidthFromResolutionString(resString);
        int height = getHeightFromResolutionString(resString);
        int fps = Integer.parseInt(fpsString);

        // This logic is shamelessly stolen from Moonlight Qt:
        // https://github.com/moonlight-stream/moonlight-qt/blob/master/app/settings/streamingpreferences.cpp

        // Don't scale bitrate linearly beyond 60 FPS. It's definitely not a linear
        // bitrate increase for frame rate once we get to values that high.
        double frameRateFactor = (fps <= 60 ? fps : (Math.sqrt(fps / 60.f) * 60.f)) / 30.f;

        // TODO: Collect some empirical data to see if these defaults make sense.
        // We're just using the values that the Shield used, as we have for years.
        int[] pixelVals = {
            640 * 360,
            854 * 480,
            1280 * 720,
            1920 * 1080,
            2560 * 1440,
            3840 * 2160,
            -1,
        };
        int[] factorVals = {
            1,
            2,
            5,
            10,
            20,
            40,
            -1
        };

        // Calculate the resolution factor by linear interpolation of the resolution table
        float resolutionFactor;
        int pixels = width * height;
        for (int i = 0; ; i++) {
            if (pixels == pixelVals[i]) {
                // We can bail immediately for exact matches
                resolutionFactor = factorVals[i];
                break;
            }
            else if (pixels < pixelVals[i]) {
                if (i == 0) {
                    // Never go below the lowest resolution entry
                    resolutionFactor = factorVals[i];
                }
                else {
                    // Interpolate between the entry greater than the chosen resolution (i) and the entry less than the chosen resolution (i-1)
                    resolutionFactor = ((float)(pixels - pixelVals[i-1]) / (pixelVals[i] - pixelVals[i-1])) * (factorVals[i] - factorVals[i-1]) + factorVals[i-1];
                }
                break;
            }
            else if (pixelVals[i] == -1) {
                // Never go above the highest resolution entry
                resolutionFactor = factorVals[i-1];
                break;
            }
        }

        return (int)Math.round(resolutionFactor * frameRateFactor) * 1000;
    }

    public static boolean getDefaultSmallMode(Context context) {
        PackageManager manager = context.getPackageManager();
        if (manager != null) {
            // TVs shouldn't use small mode by default
            if (manager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)) {
                return false;
            }

            // API 21 uses LEANBACK instead of TELEVISION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                if (manager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
                    return false;
                }
            }
        }

        // Use small mode on anything smaller than a 7" tablet
        return context.getResources().getConfiguration().smallestScreenWidthDp < 500;
    }

    public static int getDefaultBitrate(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return getDefaultBitrate(
                prefs.getString(RESOLUTION_PREF_STRING, DEFAULT_RESOLUTION),
                prefs.getString(FPS_PREF_STRING, DEFAULT_FPS));
    }

    private static FormatOption getVideoFormatValue(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);

        String str = prefs.getString(VIDEO_FORMAT_PREF_STRING, DEFAULT_VIDEO_FORMAT);
        if (str.equals("auto")) {
            return FormatOption.AUTO;
        }
        else if (str.equals("forceav1")) {
            return FormatOption.FORCE_AV1;
        }
        else if (str.equals("forceh265")) {
            return FormatOption.FORCE_HEVC;
        }
        else if (str.equals("neverh265")) {
            return FormatOption.FORCE_H264;
        }
        else {
            // Should never get here
            return FormatOption.AUTO;
        }
    }

    private static int getFramePacingValue(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);

        // Migrate legacy never drop frames option to the new location
        if (prefs.contains(LEGACY_DISABLE_FRAME_DROP_PREF_STRING)) {
            boolean legacyNeverDropFrames = prefs.getBoolean(LEGACY_DISABLE_FRAME_DROP_PREF_STRING, false);
            prefs.edit()
                    .remove(LEGACY_DISABLE_FRAME_DROP_PREF_STRING)
                    .putString(FRAME_PACING_PREF_STRING, legacyNeverDropFrames ? "balanced" : "latency")
                    .apply();
        }

        String str = prefs.getString(FRAME_PACING_PREF_STRING, DEFAULT_FRAME_PACING);
        if (str.equals("latency")) {
            return FRAME_PACING_MIN_LATENCY;
        }
        else if (str.equals("balanced")) {
            return FRAME_PACING_BALANCED;
        }
        else if (str.equals("cap-fps")) {
            return FRAME_PACING_CAP_FPS;
        }
        else if (str.equals("smoothness")) {
            return FRAME_PACING_MAX_SMOOTHNESS;
        }
        else {
            // Should never get here
            return FRAME_PACING_MIN_LATENCY;
        }
    }

    private static AnalogStickForScrolling getAnalogStickForScrollingValue(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);

        String str = prefs.getString(ANALOG_SCROLLING_PREF_STRING, DEFAULT_ANALOG_STICK_FOR_SCROLLING);
        if (str.equals("right")) {
            return AnalogStickForScrolling.RIGHT;
        }
        else if (str.equals("left")) {
            return AnalogStickForScrolling.LEFT;
        }
        else {
            return AnalogStickForScrolling.NONE;
        }
    }

    public static void resetStreamingSettings(Context context) {
        // We consider resolution, FPS, bitrate, HDR, and video format as "streaming settings" here
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit()
                .remove(BITRATE_PREF_STRING)
                .remove(BITRATE_PREF_OLD_STRING)
                .remove(LEGACY_RES_FPS_PREF_STRING)
                .remove(RESOLUTION_PREF_STRING)
                .remove(FPS_PREF_STRING)
                .remove(VIDEO_FORMAT_PREF_STRING)
                .remove(ENABLE_HDR_PREF_STRING)
                .remove(UNLOCK_FPS_STRING)
                .remove(FULL_RANGE_PREF_STRING)
                .apply();
    }

    public static void completeLanguagePreferenceMigration(Context context) {
        // Put our language option back to default which tells us that we've already migrated it
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putString(LANGUAGE_PREF_STRING, DEFAULT_LANGUAGE).apply();
    }

    public static boolean isShieldAtvFirmwareWithBrokenHdr() {
        // This particular Shield TV firmware crashes when using HDR
        // https://www.nvidia.com/en-us/geforce/forums/notifications/comment/155192/
        return Build.MANUFACTURER.equalsIgnoreCase("NVIDIA") &&
                Build.FINGERPRINT.contains("PPR1.180610.011/4079208_2235.1395");
    }

    public static PreferenceConfiguration readPreferences(Context context) {
        return readPreferences(context, null);
    }

    public static PreferenceConfiguration readPreferences(Context context, SharedPreferences profile) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        PreferenceConfiguration config = new PreferenceConfiguration();

        // Migrate legacy preferences to the new locations
        if (prefs.contains(LEGACY_ENABLE_51_SURROUND_PREF_STRING)) {
            if (prefs.getBoolean(LEGACY_ENABLE_51_SURROUND_PREF_STRING, false)) {
                prefs.edit()
                        .remove(LEGACY_ENABLE_51_SURROUND_PREF_STRING)
                        .putString(AUDIO_CONFIG_PREF_STRING, "51")
                        .apply();
            }
        }

        String str = prefs.getString(LEGACY_RES_FPS_PREF_STRING, null);
        if (str != null) {
            if (str.equals("360p30")) {
                config.width = 640;
                config.height = 360;
                config.fps = 30;
            }
            else if (str.equals("360p60")) {
                config.width = 640;
                config.height = 360;
                config.fps = 60;
            }
            else if (str.equals("720p30")) {
                config.width = 1280;
                config.height = 720;
                config.fps = 30;
            }
            else if (str.equals("720p60")) {
                config.width = 1280;
                config.height = 720;
                config.fps = 60;
            }
            else if (str.equals("1080p30")) {
                config.width = 1920;
                config.height = 1080;
                config.fps = 30;
            }
            else if (str.equals("1080p60")) {
                config.width = 1920;
                config.height = 1080;
                config.fps = 60;
            }
            else if (str.equals("4K30")) {
                config.width = 3840;
                config.height = 2160;
                config.fps = 30;
            }
            else if (str.equals("4K60")) {
                config.width = 3840;
                config.height = 2160;
                config.fps = 60;
            }
            else {
                // Should never get here
                config.width = 1280;
                config.height = 720;
                config.fps = 60;
            }

            prefs.edit()
                    .remove(LEGACY_RES_FPS_PREF_STRING)
                    .putString(RESOLUTION_PREF_STRING, getResolutionString(config.width, config.height))
                    .putString(FPS_PREF_STRING, ""+config.fps)
                    .apply();
        }
        else {
            // Use the new preference location
            String resStr = prefs.getString(RESOLUTION_PREF_STRING, PreferenceConfiguration.DEFAULT_RESOLUTION);

            // Convert legacy resolution strings to the new style
            if (!resStr.contains("x")) {
                resStr = PreferenceConfiguration.convertFromLegacyResolutionString(resStr);
                prefs.edit().putString(RESOLUTION_PREF_STRING, resStr).apply();
            }

            config.width = PreferenceConfiguration.getWidthFromResolutionString(resStr);
            config.height = PreferenceConfiguration.getHeightFromResolutionString(resStr);
            config.fps = Integer.parseInt(prefs.getString(FPS_PREF_STRING, PreferenceConfiguration.DEFAULT_FPS));
        }

        if (!prefs.contains(SMALL_ICONS_PREF_STRING)) {
            // We need to write small icon mode's default to disk for the settings page to display
            // the current state of the option properly
            prefs.edit().putBoolean(SMALL_ICONS_PREF_STRING, getDefaultSmallMode(context)).apply();
        }

        if (!prefs.contains(GAMEPAD_MOTION_SENSORS_PREF_STRING) && Build.VERSION.SDK_INT == Build.VERSION_CODES.S) {
            // Android 12 has a nasty bug that causes crashes when the app touches the InputDevice's
            // associated InputDeviceSensorManager (just calling getSensorManager() is enough).
            // As a workaround, we will override the default value for the gamepad motion sensor
            // option to disabled on Android 12 to reduce the impact of this bug.
            // https://cs.android.com/android/_/android/platform/frameworks/base/+/8970010a5e9f3dc5c069f56b4147552accfcbbeb
            prefs.edit().putBoolean(GAMEPAD_MOTION_SENSORS_PREF_STRING, false).apply();
        }

        // This must happen after the preferences migration to ensure the preferences are populated
        config.bitrate = prefs.getInt(BITRATE_PREF_STRING, prefs.getInt(BITRATE_PREF_OLD_STRING, 0) * 1000);
        if (config.bitrate == 0) {
            config.bitrate = getDefaultBitrate(context);
        }

        String audioConfig = prefs.getString(AUDIO_CONFIG_PREF_STRING, DEFAULT_AUDIO_CONFIG);
        if (audioConfig.equals("71")) {
            config.audioConfiguration = MoonBridge.AUDIO_CONFIGURATION_71_SURROUND;
        }
        else if (audioConfig.equals("51")) {
            config.audioConfiguration = MoonBridge.AUDIO_CONFIGURATION_51_SURROUND;
        }
        else /* if (audioConfig.equals("2")) */ {
            config.audioConfiguration = MoonBridge.AUDIO_CONFIGURATION_STEREO;
        }

        config.videoFormat = getVideoFormatValue(context);
        config.framePacing = getFramePacingValue(context);

        config.analogStickForScrolling = getAnalogStickForScrollingValue(context);

        config.deadzonePercentage = prefs.getInt(DEADZONE_PREF_STRING, DEFAULT_DEADZONE);

        config.oscOpacity = prefs.getInt(OSC_OPACITY_PREF_STRING, DEFAULT_OPACITY);

        config.language = prefs.getString(LANGUAGE_PREF_STRING, DEFAULT_LANGUAGE);

        // Checkbox preferences
        config.disableWarnings = prefs.getBoolean(DISABLE_TOASTS_PREF_STRING, DEFAULT_DISABLE_TOASTS);
        config.enableSops = prefs.getBoolean(SOPS_PREF_STRING, DEFAULT_SOPS);
        config.stretchVideo = prefs.getBoolean(STRETCH_PREF_STRING, DEFAULT_STRETCH);
        config.playHostAudio = prefs.getBoolean(HOST_AUDIO_PREF_STRING, DEFAULT_HOST_AUDIO);
        config.autoLaunchDesktop = prefs.getBoolean(AUTO_DESKTOP_PREF_STRING, DEFAULT_AUTO_DESKTOP);
        config.checkUpdates = checkUpdatesOn(prefs);
        config.smallIconMode = prefs.getBoolean(SMALL_ICONS_PREF_STRING, getDefaultSmallMode(context));
        config.multiController = prefs.getBoolean(MULTI_CONTROLLER_PREF_STRING, DEFAULT_MULTI_CONTROLLER);
        config.usbDriver = prefs.getBoolean(USB_DRIVER_PREF_SRING, DEFAULT_USB_DRIVER);
        config.onscreenController = prefs.getBoolean(ONSCREEN_CONTROLLER_PREF_STRING, ONSCREEN_CONTROLLER_DEFAULT);
        config.onlyL3R3 = prefs.getBoolean(ONLY_L3_R3_PREF_STRING, ONLY_L3_R3_DEFAULT);
        config.showGuideButton = prefs.getBoolean(SHOW_GUIDE_BUTTON_PREF_STRING, SHOW_GUIDE_BUTTON_DEFAULT);
        config.enableHdr = prefs.getBoolean(ENABLE_HDR_PREF_STRING, DEFAULT_ENABLE_HDR) && !isShieldAtvFirmwareWithBrokenHdr();
        config.enablePip = prefs.getBoolean(ENABLE_PIP_PREF_STRING, DEFAULT_ENABLE_PIP);
        config.enablePerfOverlay = prefs.getBoolean(ENABLE_PERF_OVERLAY_STRING, DEFAULT_ENABLE_PERF_OVERLAY);
        config.enableGlRenderPath = prefs.getBoolean(ENABLE_GL_RENDER_PATH_PREF_STRING, DEFAULT_ENABLE_GL_RENDER_PATH);
        config.enableVrMode = prefs.getBoolean(ENABLE_VR_MODE_PREF_STRING, DEFAULT_ENABLE_VR_MODE);
        config.startupInput(prefs.getString("stream_start_input", "pointer"));
        config.autoReconnect = prefs.getBoolean("checkbox_auto_reconnect", true);
        config.wakeOnReconnect = prefs.getBoolean("checkbox_reconnect_wake", false);
        SharedPreferences global = prefs;
        if (profile != null) prefs = profile;
        config.vrSettings = prefs;
        config.keyboardLayout = prefs.getString("vr_layout", "qwerty");
        config.vrHeadLocked = prefs.getBoolean(VR_HEAD_LOCKED_PREF_STRING, DEFAULT_VR_HEAD_LOCKED);
        config.vrDistance = prefs.getInt(VR_DISTANCE_PREF_STRING, DEFAULT_VR_DISTANCE);
        config.vrScreenSize = prefs.getInt(VR_SCREEN_SIZE_PREF_STRING, DEFAULT_VR_SCREEN_SIZE);
        config.vrCurvature = prefs.getInt(VR_CURVATURE_PREF_STRING, DEFAULT_VR_CURVATURE);
        // Resolve the headset route before choosing the depth map dimensions.
        String depthSource = depthSourceForHeadset(
                prefs.getString(VR_DEPTH_SOURCE_PREF_STRING, DEFAULT_VR_DEPTH_SOURCE),
                isXr2Gen1Headset());
        config.vrDepthModel = VR_DEPTH_SOURCE_ZIPDEPTH;
        if (depthSource.equals("half_sbs")) {
            config.vrDepthMode = XrShared.DEPTH_MODE_HALF_SBS;
        }
        else if (depthSource.equals("full_sbs")) {
            config.vrDepthMode = XrShared.DEPTH_MODE_FULL_SBS;
        }
        else if (depthSource.equals("top_bottom")) {
            config.vrDepthMode = XrShared.DEPTH_MODE_TOP_BOTTOM;
        }
        else if (depthSource.equals("flat")) {
            config.vrDepthMode = XrShared.DEPTH_MODE_FLAT;
        }
        else if (depthSource.equals("ramp")) {
            config.vrDepthMode = XrShared.DEPTH_MODE_RAMP;
        }
        else if (depthSource.equals("blob")) {
            config.vrDepthMode = XrShared.DEPTH_MODE_BLOB;
        }
        else if (depthSource.equals("eyetest")) {
            config.vrDepthMode = XrShared.DEPTH_MODE_EYETEST;
        }
        else if (depthSource.equals("shifttest")) {
            config.vrDepthMode = XrShared.DEPTH_MODE_SHIFTTEST;
        }
        else if (isDepthModel(depthSource)) {
            config.vrDepthMode = XrShared.DEPTH_MODE_MODEL;
            config.vrDepthModel = depthSource;
        }
        else {
            config.vrDepthMode = XrShared.DEPTH_MODE_OFF;
        }
        String envRes = prefs.getString(VR_ENV_RES_PREF_STRING, DEFAULT_VR_ENV_RES);
        if (envRes.equals("low")) {
            config.vrEnvResTier = VR_ENV_RES_LOW;
        }
        else if (envRes.equals("high")) {
            config.vrEnvResTier = VR_ENV_RES_HIGH;
        }
        else if (envRes.equals("ultra")) {
            config.vrEnvResTier = VR_ENV_RES_ULTRA;
        }
        else {
            config.vrEnvResTier = VR_ENV_RES_STANDARD;
        }
        String sharpening = prefs.getString(VR_SHARPENING_PREF_STRING, DEFAULT_VR_SHARPENING);
        if (sharpening.equals("off")) {
            config.vrSharpening = 0;
        }
        else if (sharpening.equals("normal")) {
            config.vrSharpening = 1;
        }
        else {
            config.vrSharpening = 2;
        }
        config.vrSupersampling = supersamplingMode(
                prefs.getString(VR_SUPERSAMPLING_PREF_STRING, DEFAULT_VR_SUPERSAMPLING));
        config.vrEyeSwap = prefs.getBoolean(VR_EYE_SWAP_PREF_STRING, DEFAULT_VR_EYE_SWAP);
        config.vrPassthrough = prefs.getBoolean(VR_PASSTHROUGH_PREF_STRING, DEFAULT_VR_PASSTHROUGH);
        config.vrPointer = prefs.getBoolean(VR_POINTER_PREF_STRING, DEFAULT_VR_POINTER);
        config.vrGaze = prefs.getBoolean(VR_GAZE_PREF_STRING, DEFAULT_VR_GAZE);
        config.vrHandTracking = prefs.getBoolean(VR_HAND_TRACKING_PREF_STRING, DEFAULT_VR_HAND_TRACKING);
        config.vrHandLockHintSeen = handLockHintSeen(global);
        config.vrPointerSleep = pointerSleepOn(prefs);
        config.vrClickSound = clickSoundOn(prefs);
        config.vrRateNotices = prefs.getBoolean("checkbox_vr_rate_notices", true);
        config.vrDoffGrace = doffGraceOn(prefs);
        config.vrShowRay = rayShown(prefs);
        config.vrControllerModel = controllerModelOn(prefs);
        config.vrHeadAim = headAimOn(prefs);
        config.vrTextInput = prefs.getBoolean("checkbox_vr_text_input", false)
                || !"qwerty".equals(config.keyboardLayout);
        config.vrHeadPointer = prefs.getBoolean("checkbox_vr_head_pointer", false);
        config.vrHeadAimSensitivity = headAimSensitivity(prefs);
        config.vrHeadAimDeadZone = headAimDeadZone(prefs);
        config.vrGamepadToggle = gamepadToggle(prefs);
        config.vrStereoSeparation = storedSeparation(prefs, config.vrDepthModel);
        config.vrDepthDebug = prefs.getBoolean(VR_DEPTH_DEBUG_PREF_STRING, DEFAULT_VR_DEPTH_DEBUG);
        config.vrDepthRate = storedDepthRate(prefs, isXr2Gen1Headset());
        config.vrConvergence = storedConvergence(prefs, config.vrDepthModel);
        config.vrDepthScale = prefs.getInt(VR_DEPTH_SCALE_PREF_STRING, DEFAULT_VR_DEPTH_SCALE);
        config.vrAmbilight = prefs.getBoolean(VR_AMBILIGHT_PREF_STRING, DEFAULT_VR_AMBILIGHT);
        config.vrAmbilightLevel = prefs.getInt(VR_AMBILIGHT_LEVEL_PREF_STRING,
                DEFAULT_VR_AMBILIGHT_LEVEL);
        config.vrRoomLight = prefs.getBoolean(VR_ROOM_LIGHT_PREF_STRING, DEFAULT_VR_ROOM_LIGHT);
        config.vrPicture = readPicture(prefs);
        config.vrEnvironmentId = prefs.getInt(VR_ENVIRONMENT_ID_PREF_STRING, -1);
        config.vrRoomLevels = isRoomEnvironment(config.vrEnvironmentId)
                ? readRoomLevels(prefs, config.vrEnvironmentId) : null;
        prefs = global;
        config.fileLogLevel = prefs.getString(FILE_LOG_PREF_STRING, DEFAULT_FILE_LOG);
        config.bindAllUsb = prefs.getBoolean(BIND_ALL_USB_STRING, DEFAULT_BIND_ALL_USB);
        config.mouseEmulation = prefs.getBoolean(MOUSE_EMULATION_STRING, DEFAULT_MOUSE_EMULATION);
        config.mouseNavButtons = prefs.getBoolean(MOUSE_NAV_BUTTONS_STRING, DEFAULT_MOUSE_NAV_BUTTONS);
        config.unlockFps = prefs.getBoolean(UNLOCK_FPS_STRING, DEFAULT_UNLOCK_FPS);
        config.vibrateOsc = prefs.getBoolean(VIBRATE_OSC_PREF_STRING, DEFAULT_VIBRATE_OSC);
        config.vibrateFallbackToDevice = prefs.getBoolean(VIBRATE_FALLBACK_PREF_STRING, DEFAULT_VIBRATE_FALLBACK);
        config.vibrateFallbackToDeviceStrength = prefs.getInt(VIBRATE_FALLBACK_STRENGTH_PREF_STRING, DEFAULT_VIBRATE_FALLBACK_STRENGTH);
        config.flipFaceButtons = prefs.getBoolean(FLIP_FACE_BUTTONS_PREF_STRING, DEFAULT_FLIP_FACE_BUTTONS);
        config.touchscreenTrackpad = prefs.getBoolean(TOUCHSCREEN_TRACKPAD_PREF_STRING, DEFAULT_TOUCHSCREEN_TRACKPAD);
        config.enableLatencyToast = prefs.getBoolean(LATENCY_TOAST_PREF_STRING, DEFAULT_LATENCY_TOAST);
        config.absoluteMouseMode = prefs.getBoolean(ABSOLUTE_MOUSE_MODE_PREF_STRING, DEFAULT_ABSOLUTE_MOUSE_MODE);
        config.enableAudioFx = prefs.getBoolean(ENABLE_AUDIO_FX_PREF_STRING, DEFAULT_ENABLE_AUDIO_FX);
        config.vrVirtualSurround = prefs.getBoolean(VR_VIRTUAL_SURROUND_PREF_STRING,
                DEFAULT_VR_VIRTUAL_SURROUND);
        config.reduceRefreshRate = prefs.getBoolean(REDUCE_REFRESH_RATE_PREF_STRING, DEFAULT_REDUCE_REFRESH_RATE);
        config.fullRange = prefs.getBoolean(FULL_RANGE_PREF_STRING, DEFAULT_FULL_RANGE);
        config.gamepadTouchpadAsMouse = prefs.getBoolean(GAMEPAD_TOUCHPAD_AS_MOUSE_PREF_STRING, DEFAULT_GAMEPAD_TOUCHPAD_AS_MOUSE);
        config.gamepadMotionSensors = prefs.getBoolean(GAMEPAD_MOTION_SENSORS_PREF_STRING, DEFAULT_GAMEPAD_MOTION_SENSORS);
        config.gamepadMotionSensorsFallbackToDevice = prefs.getBoolean(GAMEPAD_MOTION_FALLBACK_PREF_STRING, DEFAULT_GAMEPAD_MOTION_FALLBACK);

        return config;
    }
}
