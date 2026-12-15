package com.limelight.calibration;

import com.limelight.calibration.StreamHealth.Summary;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.PreferenceConfiguration.FormatOption;
import com.limelight.preferences.StreamProfile;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import static com.limelight.calibration.StreamHealth.Finding.*;
import static com.limelight.calibration.StreamHealth.Metric.*;
import static org.junit.Assert.*;

public class StreamHealthTest {
    private final StreamHealth h = new StreamHealth(3840, 1080, 72, 40000, FormatOption.AUTO,
            1, StreamProfile.Base.PC, true);
    private StreamSample sample = new StreamSample();
    private int frame, drawn, packets, gaps;
    private long time, rtt = (12L << 32) | 4;

    private void tick(int received, int decoded, int released, int rendered, int delay) {
        for (int i = 0; i < received; i++) {
            sample.received(++frame, 25000);
            sample.received(frame, 25000);
        }
        for (int i = 0; i < decoded; i++) sample.decoded(delay);
        for (int i = 0; i < released; i++) sample.released();
        drawn += rendered;
        packets += received * 20;
        h.accept(sample.take(time, rtt, ((long)packets << 32) | (gaps & 0xffffffffL)), drawn);
        time += 1000;
    }

    private void start() {
        sample.negotiated(MoonBridge.VIDEO_FORMAT_H265_MAIN10, 3840, 1088, 60);
        sample.outputSize(3840, 1080);
        tick(0, 0, 0, 0, 0);
    }

    private void good() { tick(60, 60, 60, 60, 4); }

    @Test public void phasesAreIndependentAndLabelsUseActualFormat() {
        start();
        tick(60, 55, 53, 51, 4);
        Summary s = h.summary();
        assertEquals(60, s.value(RECEIVED), 0);
        assertEquals(55, s.value(DECODED), 0);
        assertEquals(53, s.value(RELEASED), 0);
        assertEquals(51, s.value(RENDERED), 0);
        assertEquals(4, s.value(DECODE_MS), 0);
        assertEquals(12, s.value(MBPS), 0);
        assertEquals(12, s.value(RTT), 0);
        assertEquals(4, s.value(VARIATION), 0);
        assertEquals("HEVC 10-bit", s.codec());
        assertEquals(1080, s.height);
        assertEquals(60, s.fps);
        assertEquals(72, s.requestFps);
        assertTrue(s.report().contains("displayed N/A"));
    }

    @Test public void diagnosisUsesRecentActivityAndRollingStorageIsBounded() {
        start();
        for (int i = 0; i < 2; i++) good();
        assertEquals(WARMUP, h.summary().finding);
        for (int i = 0; i < 66; i++) good();
        assertEquals(STABLE, h.summary().finding);
        for (int i = 0; i < 5; i++) tick(40, 40, 40, 40, 5);
        assertEquals(SOURCE, h.recent().finding(60));
        assertEquals(STABLE, h.summary().finding);
        assertEquals(60, h.series().length);
        assertEquals(73000, h.summary().ms);
    }

    @Test public void deliveryDecoderAndRenderingHaveDifferentAdvice() {
        start();
        for (int i = 0; i < 5; i++) tick(60, 30, 30, 30, 4);
        assertEquals(DECODE, h.recent().finding(60));
        for (int i = 0; i < 5; i++) tick(60, 60, 30, 30, 4);
        assertEquals(PACING, h.recent().finding(60));
        for (int i = 0; i < 5; i++) tick(60, 60, 60, 30, 4);
        assertEquals(RENDER, h.recent().finding(60));
        for (int i = 0; i < 5; i++) tick(60, 60, 60, 60, 40);
        assertEquals(DECODE, h.recent().finding(60));
        rtt = 64L << 32;
        for (int i = 0; i < 5; i++) good();
        assertEquals(NETWORK, h.recent().finding(60));
        assertEquals(64, h.summary().peakRtt);
    }

    @Test public void linkBadgeIsIndependentOfTheDecoderAndRestartsOnFallback() {
        start();
        for (int i = 0; i < 5; i++) tick(60, 30, 30, 30, 4);
        assertEquals(DECODE, h.recent().finding(60));
        assertEquals(STABLE, h.recent().linkFinding());
        h.restart(40000, true, false);
        assertEquals(WARMUP, h.recent().linkFinding());
        rtt = -1;
        for (int i = 0; i < 6; i++) good();
        assertEquals(INCOMPLETE, h.recent().linkFinding());
        rtt = 75L << 32;
        for (int i = 0; i < 5; i++) good();
        assertEquals(NETWORK, h.recent().linkFinding());
        for (int i = 0; i < 5; i++) tick(0, 0, 0, 0, 0);
        assertEquals(IDLE, h.recent().linkFinding());
    }

    @Test public void missingCountersAndPausedDesktopDoNotPass() {
        start();
        rtt = -1;
        for (int i = 0; i < 4; i++) tick(0, 0, 0, 0, 0);
        Summary s = h.summary();
        assertEquals(IDLE, s.finding);
        assertTrue(Double.isNaN(s.value(RTP)));
        assertTrue(Double.isNaN(s.value(FRAMES)));
        assertTrue(Double.isNaN(s.value(DECODE_MS)));
        assertTrue(Double.isNaN(s.value(RTT)));
        rtt = 0;
        for (int i = 0; i < 5; i++) tick(60, 60, 60, 60, -1);
        assertEquals(INCOMPLETE, h.recent().finding(60));
        assertTrue(h.summary().report().contains("peak N/A"));
    }

    @Test public void sequenceHolesAndReorderingAreSeparateFromFrameLoss() {
        packets = Integer.MAX_VALUE - 5;
        start();
        good();
        gaps = 120;
        good();
        assertEquals(10, h.series()[1].value(RTP), 0);
        assertEquals(0, h.series()[1].value(FRAMES), 0);
        gaps -= 12;
        good();
        assertTrue(Double.isNaN(h.series()[2].value(RTP)));
        assertEquals(3, h.summary().value(RTP), 0);
        assertEquals(NETWORK, h.summary().finding);
        frame += 10;
        good();
        assertEquals(1000.0 / 70, h.series()[3].value(FRAMES), .001);
    }

    @Test public void sleepAndRetryHaveFreshBaselinesAndOneWeightedReport() {
        start();
        good();
        h.restart(40000, false, true);
        time += 55000;
        tick(900, 900, 0, 0, 1);
        assertEquals(0, h.series().length);
        good();
        h.restart(20000, true, false);
        sample = new StreamSample();
        packets = frame = 0;
        start();
        time += 500;
        tick(30, 30, 30, 30, 10);
        Summary s = h.summary();
        assertEquals(1, h.series().length);
        assertEquals(20, h.series()[0].value(RECEIVED), 0);
        assertEquals(150000.0 / 3500, s.value(RECEIVED), .001);
        assertEquals(5.2, s.value(DECODE_MS), .001);
        assertEquals(1, s.sleeps);
        assertEquals(1, s.reconnects);
        assertEquals(40000, s.launchKbps);
        assertEquals(20000, s.kbps);
        assertEquals(0, s.value(FRAMES), 0);
    }

    @Test public void longPauseAndFormatChangesBreakLines() {
        start();
        good();
        time += 4000;
        good();
        assertEquals(0, h.series().length);
        good();
        sample.negotiated(MoonBridge.VIDEO_FORMAT_AV1_MAIN10, 1920, 1080, 60);
        good();
        assertEquals(0, h.series().length);
        assertEquals("AV1 10-bit", h.summary().codec());
        assertEquals(2000, h.summary().ms);
    }

    @Test public void historyRoundTripContainsNoFreeTextOrHostMetadata() throws IOException {
        start();
        good();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        h.summary().write(new DataOutputStream(b));
        Summary restored = Summary.read(new DataInputStream(new ByteArrayInputStream(b.toByteArray())));
        assertEquals(h.summary().report(), restored.report());
        assertTrue(b.size() < 256);
        assertFalse(restored.report().contains("NaN"));
        byte[] damaged = b.toByteArray();
        damaged[8 + 13 * 4 + 2] = '!';
        try {
            Summary.read(new DataInputStream(new ByteArrayInputStream(damaged)));
            fail("unknown codec preference accepted");
        } catch (IOException expected) {}
    }
}
