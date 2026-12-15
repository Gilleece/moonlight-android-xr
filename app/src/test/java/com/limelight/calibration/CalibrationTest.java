package com.limelight.calibration;

import android.content.SharedPreferences;
import com.limelight.calibration.Calibration.Limit;
import com.limelight.calibration.Calibration.Preset;
import com.limelight.calibration.Calibration.Trial;
import com.limelight.calibration.Mode.Codec;
import com.limelight.calibration.StreamSample.Window;
import com.limelight.nvstream.StreamConfiguration;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.preferences.StreamProfile;
import com.limelight.preferences.StreamProfile.Field;

import org.junit.Test;
import java.util.*;

import static org.junit.Assert.*;

public class CalibrationTest {
    private static final Mode HD = new Mode(Codec.AVC, 1080, 60, 16000);
    private static final Mode FAST = new Mode(Codec.HEVC, 1440, 90, 40000);
    private static final Mode UHD = new Mode(Codec.AV1, 2160, 60, 65000);

    private static long words(int high, int low) {
        return ((long)high << 32) | (low & 0xffffffffL);
    }

    private List<Window> simulate(Mode mode) {
        StreamSample stats = new StreamSample();
        stats.negotiated(mode.codec.format, mode.width, mode.height, mode.fps);
        ArrayList<Window> list = new ArrayList<>();
        int frame = 0;
        for (int second = 0; second <= 6; second++) {
            for (int n = 0; n < mode.fps; n++) {
                stats.received(++frame, mode.kbps * 100 / mode.fps);
                stats.decoded(4);
            }
            list.add(stats.take(second * 1000L, words(8, 2), words(6000 * second, 0)));
        }
        return list;
    }

    private Trial measured(Mode mode) {
        Trial t = new Trial(mode);
        t.measure(simulate(mode));
        return t;
    }

    @Test public void healthyModesPrioritiseCadenceAndDetail() {
        Trial hd = measured(HD), fast = measured(FAST), uhd = measured(UHD);
        List<Trial> options = Arrays.asList(hd, fast, uhd);
        assertSame(fast, Calibration.best(options, Preset.COMPETITIVE));
        assertSame(fast, Calibration.best(options, Preset.BALANCED));
        assertSame(uhd, Calibration.best(options, Preset.QUALITY));
        assertEquals(60, hd.received, 0);
        assertEquals(4, hd.decodeMs, 0);
        assertEquals(12800, hd.kbps, 1);
        assertEquals(2, hd.variation, 0);
        assertEquals(0, hd.frameLoss, 0);
    }

    @Test public void recommendationsUseTheTestedLadderIncludingBitrate() {
        List<Trial> ladder = Calibration.plan(0x10101, true, 90, m -> true);
        for (Trial t : ladder) t.measure(simulate(t.request));
        Mode competitive = Calibration.best(ladder, Preset.COMPETITIVE).request;
        Mode balanced = Calibration.best(ladder, Preset.BALANCED).request;
        Mode quality = Calibration.best(ladder, Preset.QUALITY).request;
        assertEquals(90, competitive.fps);
        assertEquals(24000, competitive.kbps);
        assertEquals(1440, balanced.height);
        assertEquals(30000, balanced.kbps);
        assertEquals(2160, quality.height);
        assertEquals(65000, quality.kbps);
        for (Trial t : ladder) {
            if (t.request.kbps > 7000) t.limit = Limit.NETWORK;
        }
        for (Preset p : Preset.values()) {
            assertEquals(7000, Calibration.best(ladder, p).request.kbps);
        }
    }

    @Test public void measuredCodecWinsOverNominalEfficiency() {
        Trial av1 = measured(new Mode(Codec.AV1, 1080, 60, 16000));
        Trial avc = measured(HD);
        av1.decodeMs = 9;
        for (Preset p : Preset.values()) assertSame(avc, Calibration.best(Arrays.asList(av1, avc), p));
        av1.decodeMs = 2;
        for (Preset p : Preset.values()) assertSame(av1, Calibration.best(Arrays.asList(av1, avc), p));
    }

    @Test public void poorLinkNeverPromotesAnUnstableMode() {
        List<Window> samples = simulate(UHD);
        samples.get(6).gaps = 1080;
        Trial t = new Trial(UHD);
        t.measure(samples);
        assertEquals(Limit.NETWORK, t.limit);
        assertEquals(3, t.packetLoss, 0);
        assertEquals(0, t.frameLoss, 0);
        assertNull(Calibration.best(Collections.singletonList(t), Preset.QUALITY));
        assertSame(HD, Calibration.best(Arrays.asList(t, measured(HD)), Preset.QUALITY).request);
        samples.get(6).gaps = 0;
        for (Window w : samples) w.variation = 20;
        t.measure(samples);
        assertEquals(Limit.NETWORK, t.limit);
        for (Window w : samples) { w.variation = 1; w.rtt = 140; }
        t.measure(samples);
        assertEquals(Limit.NETWORK, t.limit);
    }

    @Test public void repeatedHeadersAndMissingFramesAreSeparateFromPacketLoss() {
        StreamSample sample = new StreamSample();
        sample.received(10, 500);
        sample.received(10, 400);
        sample.received(13, 500);
        Window w = sample.take(1000, -1, words(100, 1));
        assertEquals(2, w.received);
        assertEquals(2, w.lost);
        assertEquals(1, w.gaps);
        assertEquals(1000, w.bytes);
    }

    @Test public void slowDecoderOrStallsDisqualifyEvenWithGoodRtt() {
        Trial t = new Trial(FAST);
        List<Window> windows = simulate(FAST);
        windows.get(6).decodeMs += 9000;
        t.measure(windows);
        assertEquals(Limit.DECODE, t.limit);
        windows = simulate(FAST);
        windows.get(3).decoded = windows.get(2).decoded;
        t.measure(windows);
        assertEquals(Limit.DELIVERY, t.limit);
    }

    @Test public void missingRttPacketOrTimingCountersAreNotZero() {
        Trial t = new Trial(HD);
        List<Window> windows = simulate(HD);
        for (Window w : windows) w.rtt = -1;
        t.measure(windows);
        assertEquals(Limit.LATENCY, t.limit);
        assertEquals(-1, t.rtt, 0);
        windows = simulate(HD);
        windows.get(6).expected = 0;
        t.measure(windows);
        assertEquals(Limit.PACKETS, t.limit);
        assertEquals(-1, t.packetLoss, 0);
        windows = simulate(HD);
        windows.get(6).timings = windows.get(0).timings;
        t.measure(windows);
        assertEquals(Limit.SAMPLES, t.limit);
        assertEquals(-1, t.decodeMs, 0);
    }

    @Test public void staticVideoAndShortTestsAreRejected() {
        Trial t = new Trial(HD);
        List<Window> windows = simulate(HD);
        t.measure(windows.subList(0, 4));
        assertEquals(Limit.SAMPLES, t.limit);
        windows.get(6).bytes = windows.get(0).bytes + 5000;
        t.measure(windows);
        assertEquals(Limit.SAMPLES, t.limit);
        windows = simulate(HD);
        windows.get(6).received = windows.get(0).received + 5;
        t.measure(windows);
        assertEquals(Limit.SAMPLES, t.limit);
    }

    @Test public void hostFallbackIsNotAResultForRequestedCodec() {
        Trial t = new Trial(UHD);
        t.measure(simulate(HD));
        assertEquals(Codec.AVC, t.codec);
        assertEquals(1080, t.height);
        assertEquals(Limit.CHANGED, t.limit);
        List<Window> windows = simulate(UHD);
        windows.get(6).fps = 30;
        t.measure(windows);
        assertEquals(Limit.CHANGED, t.limit);
    }

    @Test public void planHonoursHostMaskResolutionRefreshAndDecoder() {
        List<Trial> plan = Calibration.plan(0x101, false, 90, mode -> mode.height < 1440);
        boolean fast = false;
        for (Trial t : plan) {
            if (t.request.codec == Codec.AV1 || t.request.height == 2160) assertEquals(Limit.HOST, t.limit);
            else if (t.request.height == 1440) assertEquals(Limit.DEVICE, t.limit);
            else if (t.request.fps == 90) fast = true;
        }
        assertTrue(fast);
        assertTrue(Codec.AVC.advertised(0));
        assertFalse(Codec.AV1.advertised(0x1000));
        assertTrue(Codec.AV1.advertised(0x10000));
        assertFalse(FAST.supported(0x100, true, 72));
    }

    @Test public void allThreeCodecsShareComparisonModesAndHighRateIsOptional() {
        List<Trial> limited = Calibration.plan(0x10101, true, 60, m -> true);
        List<Trial> fast = Calibration.plan(0x10101, true, 90, m -> true);
        assertEquals(10, limited.size());
        assertEquals(13, fast.size());
        for (Codec codec : Codec.values()) {
            Set<String> tested = new HashSet<>();
            for (Trial t : fast) {
                assertNull(t.limit);
                if (t.request.codec == codec) tested.add(t.request.height + "/" + t.request.fps);
            }
            assertTrue(tested.containsAll(Arrays.asList("1080/60", "1080/90", "1440/60", "2160/60")));
        }
    }

    @Test public void measuredOutputSizeCanOverrideRequestedDimensions() {
        StreamSample sample = new StreamSample();
        sample.negotiated(Codec.HEVC.format, 2560, 1440, 60);
        sample.outputSize(1920, 1080);
        Window w = sample.take(1000, words(10, 2), words(500, 0));
        assertEquals(1920, w.width);
        assertEquals(1080, w.height);
        assertEquals(Codec.HEVC, w.codec);
    }

    @Test public void refuseBusyReplacedAndUnpairedHosts() {
        ComputerDetails pc = new ComputerDetails();
        pc.uuid = "pc";
        pc.pairState = PairingManager.PairState.PAIRED;
        assertTrue(CalibrationRun.allowed("pc", pc, 5, false));
        pc.busy = true;
        assertFalse(CalibrationRun.allowed("pc", pc, 5, false));
        pc.runningGameId = 5;
        assertFalse(CalibrationRun.allowed("pc", pc, 5, false));
        assertTrue(CalibrationRun.allowed("pc", pc, 5, true));
        assertFalse(CalibrationRun.allowed("pc", pc, 4, true));
        assertFalse(CalibrationRun.allowed("different", pc, 5, true));
        pc.pairState = PairingManager.PairState.NOT_PAIRED;
        assertFalse(CalibrationRun.allowed("pc", pc, 5, true));
    }

    @Test public void reportAndAppliedSnapshotAreIndependentPerPc() {
        assertNotEquals(PcCalibration.name("a"), PcCalibration.name("b"));
        assertNull(PcCalibration.name("../a"));
        assertNull(PcCalibration.name(null));
        PcCalibration a = new PcCalibration(new FakePrefs()), b = new PcCalibration(new FakePrefs());
        a.save(Arrays.asList(measured(HD), measured(FAST)), false, 0);
        assertNull(a.selected());
        assertEquals(2, a.load().size());
        assertEquals(90, a.load().get(1).decoded, 0);
        a.select(Preset.COMPETITIVE, a.load().get(1));
        a.save(Collections.singletonList(measured(UHD)), false, 0);
        assertEquals(FAST.encode(), a.selected().encode());
        assertNull(b.selected());
        b.select(Preset.QUALITY, measured(UHD));
        a.useGlobal();
        assertNull(a.selected());
        assertEquals(1, a.load().size());
        a.reset();
        assertTrue(a.load().isEmpty());
        assertEquals(UHD.encode(), b.selected().encode());
        b.reset();
        assertNull(b.selected());
    }

    @Test public void cancellationDisconnectAndNoResultPreservePreviousReportAndChoice() {
        PcCalibration store = new PcCalibration(new FakePrefs());
        store.save(Collections.singletonList(measured(HD)), false, 0);
        store.select(Preset.BALANCED, measured(HD));
        store.save(Collections.singletonList(measured(FAST)), true, 0);
        store.save(Collections.singletonList(measured(FAST)), false, 1);
        Trial failed = measured(UHD);
        failed.limit = Limit.FAILED;
        store.save(Collections.singletonList(failed), false, 0);
        store.select(Preset.QUALITY, failed);
        assertEquals(Preset.BALANCED, store.preset());
        assertEquals(HD.encode(), store.selected().encode());
        assertEquals(HD.encode(), store.load().get(0).request.encode());
    }

    @Test public void launcherPresetButtonsShowAndApplyTheSameSnapshot() {
        PcCalibration pc = new PcCalibration(new FakePrefs());
        assertNull(pc.recommendation(Preset.COMPETITIVE));
        pc.applyRecommendation(Preset.QUALITY);
        assertNull(pc.selected());
        pc.save(Arrays.asList(measured(HD), measured(FAST), measured(UHD)), false, 0);
        for (Preset preset : Preset.values()) {
            String shown = pc.recommendation(preset).encode();
            pc.applyRecommendation(preset);
            assertEquals(preset, pc.preset());
            assertEquals(shown, pc.selected().encode());
            pc.useGlobal();
            assertNull(pc.selected());
            assertEquals(shown, pc.recommendation(preset).encode());
        }
    }

    @Test public void corruptDataReturnsToGlobal() {
        FakePrefs prefs = new FakePrefs();
        prefs.putString("selection", "COMPETITIVE:AV1,2160,0,-1");
        prefs.putString("report1", "broken");
        PcCalibration store = new PcCalibration(prefs);
        assertNull(store.selected());
        assertTrue(store.load().isEmpty());
    }

    @Test public void actualStreamBuilderKeepsManualSettingsUnlessCompatible() {
        PreferenceConfiguration p = new PreferenceConfiguration();
        p.width = 3440;
        p.height = 1440;
        p.fps = 72;
        p.bitrate = 36000;
        p.enableHdr = p.enableVrMode = true;
        p.videoFormat = PreferenceConfiguration.FormatOption.AUTO;
        assertTrue(PcCalibration.resolve(null, p, 0, false, 60, m -> {throw new AssertionError();}));
        assertFalse(PcCalibration.resolve(UHD, p, 1, true, 90, m -> true));
        assertFalse(PcCalibration.resolve(UHD, p, 0x10101, true, 90, m -> false));
        StreamConfiguration original = Mode.videoSettings(p, p.fps, Codec.AVC.format).build();
        assertEquals(3440, original.getWidth());
        assertEquals(36000, original.getBitrate());
        assertTrue(p.enableHdr);
        assertEquals(PreferenceConfiguration.FormatOption.AUTO, p.videoFormat);
        assertTrue(PcCalibration.resolve(FAST, p, 0x101, true, 90, m -> true));
        StreamConfiguration applied = Mode.videoSettings(p, 89, FAST.codec.format | Codec.AVC.format).build();
        assertEquals(2560, applied.getWidth());
        assertEquals(1440, applied.getHeight());
        assertEquals(40000, applied.getBitrate());
        assertEquals(90, applied.getLaunchRefreshRate());
        assertEquals(89, applied.getRefreshRate());
        assertEquals(0x101, applied.getSupportedVideoFormats());
        assertEquals(PreferenceConfiguration.FormatOption.FORCE_HEVC, p.videoFormat);
        assertFalse(p.enableHdr);
        assertTrue(p.enableVrMode);
        assertFalse(p.enablePerfOverlay);
    }

    @Test public void gameOverridesOnlyChosenFieldsOfTheAppliedSnapshot() {
        PcCalibration pc = new PcCalibration(new FakePrefs());
        pc.select(Preset.BALANCED, measured(FAST));
        pc.save(Collections.singletonList(measured(HD)), false, 0);
        PreferenceConfiguration p = new PreferenceConfiguration();
        p.framePacing = PreferenceConfiguration.FRAME_PACING_CAP_FPS;
        p.startGamepad = p.enableHdr = true;
        assertTrue(PcCalibration.resolve(pc.selected(), p, 0x101, true, 90, m -> true));
        StreamProfile game = new StreamProfile();
        game.set(Field.RESOLUTION, "3840x1080");
        game.set(Field.CODEC, "AUTO");
        game.set(Field.INPUT, "pointer");
        game.apply(p);
        StreamConfiguration config = Mode.videoSettings(p, 89, Codec.AVC.format).build();
        assertEquals(3840, config.getWidth());
        assertEquals(1080, config.getHeight());
        assertEquals(40000, config.getBitrate());
        assertEquals(90, config.getLaunchRefreshRate());
        assertEquals(89, config.getRefreshRate());
        assertEquals(PreferenceConfiguration.FormatOption.AUTO, p.videoFormat);
        assertEquals(PreferenceConfiguration.FRAME_PACING_CAP_FPS, p.framePacing);
        assertFalse(p.enableHdr);
        assertFalse(p.startGamepad);
        assertEquals(FAST.encode(), pc.selected().encode());
        assertEquals(HD.encode(), pc.load().get(0).request.encode());
    }

    @Test public void unavailablePresetStillAllowsGameOverridesAboveCustomGlobals() {
        PreferenceConfiguration p = new PreferenceConfiguration();
        p.width = 3440;
        p.height = 1440;
        p.bitrate = 20000;
        p.videoFormat = PreferenceConfiguration.FormatOption.FORCE_H264;
        p.enableHdr = true;
        assertFalse(PcCalibration.resolve(UHD, p, 1, false, 60, m -> true));
        StreamProfile game = new StreamProfile();
        game.set(Field.FPS, "72");
        game.set(Field.BITRATE, "32500");
        game.set(Field.PACING, "3");
        game.set(Field.INPUT, "gamepad");
        game.apply(p);
        StreamConfiguration config = Mode.videoSettings(p, p.fps, Codec.AVC.format).build();
        assertEquals(3440, config.getWidth());
        assertEquals(1440, config.getHeight());
        assertEquals(32500, config.getBitrate());
        assertEquals(72, config.getLaunchRefreshRate());
        assertEquals(PreferenceConfiguration.FormatOption.FORCE_H264, p.videoFormat);
        assertEquals(PreferenceConfiguration.FRAME_PACING_MAX_SMOOTHNESS, p.framePacing);
        assertTrue(p.startGamepad);
        assertTrue(p.enableHdr);
    }

    @Test public void usbStorageCannotOverlapOrdinarySnapshots() {
        assertEquals(PcCalibration.name("host"), PcCalibration.name("host", false));
        assertNotEquals(PcCalibration.name("host", false), PcCalibration.name("host", true));
        assertNotEquals(PcCalibration.name("usb_host"), PcCalibration.name("host", true));
        assertNotEquals(PcCalibration.name("host", true), PcCalibration.name("other", true));
        assertNull(PcCalibration.name(null, true));
        assertNull(PcCalibration.name("../host", true));
    }

    @Test public void usbOnlyOffersMeasuredStableModesAndHonoursOverrides() {
        List<Trial> ladder = Calibration.plan(0x10101, true, 90, m -> true, true);
        assertNull(Calibration.best(ladder, Preset.QUALITY));
        for (Trial t : ladder) t.measure(simulate(t.request));
        assertEquals(32000, Calibration.best(ladder, Preset.COMPETITIVE).request.kbps);
        assertEquals(45000, Calibration.best(ladder, Preset.BALANCED).request.kbps);
        assertEquals(90000, Calibration.best(ladder, Preset.QUALITY).request.kbps);
        for (Trial t : ladder) if (t.request.height == 2160) t.limit = Limit.NETWORK;
        PcCalibration usb = new PcCalibration(new FakePrefs());
        usb.save(ladder, false, 0);
        usb.applyRecommendation(Preset.QUALITY);
        PreferenceConfiguration settings = new PreferenceConfiguration();
        assertTrue(PcCalibration.resolve(usb.selected(), settings, 0x10101, true, 90, m -> true));
        assertEquals(45000, settings.bitrate);
        StreamProfile profile = new StreamProfile();
        profile.set(Field.BITRATE, "15000");
        profile.apply(settings);
        assertEquals(15000, settings.bitrate);
        assertEquals(45000, usb.selected().kbps);
    }

    private static final class FakePrefs implements SharedPreferences, SharedPreferences.Editor {
        final Map<String, Object> values = new HashMap<>();

        @Override public Map<String, ?> getAll() { return values; }
        @Override public String getString(String key, String def) {
            return values.containsKey(key) ? (String)values.get(key) : def;
        }
        @Override public Set<String> getStringSet(String key, Set<String> def) { return def; }
        @Override public int getInt(String key, int def) {
            return values.containsKey(key) ? (Integer)values.get(key) : def;
        }
        @Override public long getLong(String key, long def) { return values.containsKey(key) ? (Long)values.get(key) : def; }
        @Override public float getFloat(String key, float def) { return def; }
        @Override public boolean getBoolean(String key, boolean def) {
            return values.containsKey(key) ? (Boolean)values.get(key) : def;
        }
        @Override public boolean contains(String key) { return values.containsKey(key); }
        @Override public Editor edit() { return this; }
        @Override public void registerOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) { }
        @Override public void unregisterOnSharedPreferenceChangeListener(
                OnSharedPreferenceChangeListener listener) { }

        @Override public Editor putString(String key, String value) {
            values.put(key, value);
            return this;
        }
        @Override public Editor putStringSet(String key, Set<String> value) { return this; }
        @Override public Editor putInt(String key, int value) {
            values.put(key, value);
            return this;
        }
        @Override public Editor putLong(String key, long value) { values.put(key, value); return this; }
        @Override public Editor putFloat(String key, float value) { return this; }
        @Override public Editor putBoolean(String key, boolean value) {
            values.put(key, value);
            return this;
        }
        @Override public Editor remove(String key) {
            values.remove(key);
            return this;
        }
        @Override public Editor clear() {
            values.clear();
            return this;
        }
        @Override public boolean commit() { return true; }
        @Override public void apply() { }
    }
}
