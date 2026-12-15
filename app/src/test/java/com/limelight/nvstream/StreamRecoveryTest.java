package com.limelight.nvstream;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.nvstream.jni.MoonBridge;

import org.junit.Test;

import static org.junit.Assert.*;

public class StreamRecoveryTest {
    private final StreamRecovery stream = new StreamRecovery(24000);

    private void loseConnection() {
        assertTrue(stream.started(0));
        assertTrue(stream.interrupted(100));
    }

    @Test public void onlyNetworkFailuresAreRecoverable() {
        for (int code : new int[]{-1, 104, 110, MoonBridge.ML_ERROR_NO_VIDEO_FRAME,
                MoonBridge.ML_ERROR_NO_VIDEO_TRAFFIC}) assertTrue(StreamRecovery.transportLoss(code));
        for (int code : new int[]{0, MoonBridge.ML_ERROR_FRAME_CONVERSION,
                MoonBridge.ML_ERROR_PROTECTED_CONTENT, MoonBridge.ML_ERROR_UNEXPECTED_EARLY_TERMINATION,
                0x80030023, 0x100, 470, 525}) assertFalse(StreamRecovery.transportLoss(code));
    }

    @Test public void neverRetryLaunchOrDuplicateCallbacks() {
        assertFalse(stream.interrupted(1));
        assertFalse(stream.begin(5000));
        loseConnection();
        assertFalse(stream.interrupted(500));
        assertFalse(stream.started(900));
        assertTrue(stream.begin(1100));
        assertFalse(stream.begin(5000));
        assertTrue(stream.started(5000));
        assertFalse(stream.started(6000));
    }

    @Test public void delaysAndTotalAttemptsAreBounded() {
        loseConnection();
        long time = 100;
        for (long seconds : new long[]{1, 2, 4, 8, 12, 12, 12, 12}) {
            assertEquals(seconds * 1000, stream.remaining(time));
            time += seconds * 1000;
            assertFalse(stream.begin(time - 1));
            assertTrue(stream.begin(time));
            assertTrue(stream.interrupted(time));
        }
        assertEquals(StreamRecovery.LIMIT, stream.attempts());
        assertEquals(StreamRecovery.State.EXHAUSTED, stream.state());
        assertFalse(stream.begin(Long.MAX_VALUE));
    }

    @Test public void flappingStreamsDoNotLoopForever() {
        loseConnection();
        for (int i = 1; i <= StreamRecovery.LIMIT; i++) {
            long now = 50000L * i;
            assertTrue(stream.begin(now));
            assertTrue(stream.started(now + 200));
            assertTrue(stream.interrupted(now + 25000));
            assertEquals(i, stream.attempts());
        }
        assertEquals(StreamRecovery.State.EXHAUSTED, stream.state());
    }

    @Test public void stableStreamGetsFreshBudget() {
        loseConnection();
        assertTrue(stream.begin(1100));
        assertTrue(stream.started(1400));
        assertTrue(stream.interrupted(31400));
        assertEquals(0, stream.attempts());
        assertEquals(1000, stream.remaining(31400));
    }

    @Test public void cancelDuringDelayOrHandshakeIsFinal() {
        for (boolean inFlight : new boolean[]{true, false}) {
            StreamRecovery r = new StreamRecovery(16000);
            r.started(0);
            r.interrupted(1);
            if (inFlight) assertTrue(r.begin(1200));
            r.close();
            r.resume();
            assertFalse(r.active());
            assertFalse(r.started(1500));
            assertFalse(r.interrupted(1700));
            assertFalse(r.begin(20000));
            assertFalse(r.reduce());
        }
    }

    @Test public void noWorkWhileAway() {
        stream.started(0);
        stream.suspend();
        stream.interrupted(100);
        assertFalse(stream.begin(61000));
        assertEquals(0, stream.attempts());
        stream.resume();
        assertTrue(stream.begin(62000));
        stream.suspend();
        stream.interrupted(63000);
        assertFalse(stream.requestWake(true, true, "02:30:40:50:60:70"));
        assertFalse(stream.begin(98000));
        stream.resume();
        assertTrue(stream.begin(99000));
    }

    @Test public void bitrateIsOptInAndOnlyOncePerSession() {
        loseConnection();
        assertFalse(stream.reduce());
        stream.begin(1100);
        stream.interrupted(1200);
        assertFalse(stream.reduce());
        stream.begin(3200);
        assertFalse(stream.reduce());
        stream.interrupted(3500);
        assertEquals(24000, stream.bitrate());
        assertTrue(stream.reduce());
        assertEquals(12000, stream.bitrate());
        assertFalse(stream.reduce());
        stream.begin(7500);
        stream.started(8000);
        stream.interrupted(49000);
        assertEquals(12000, stream.bitrate());
        assertEquals(24000, new StreamRecovery(24000).bitrate());
    }

    @Test public void reductionNeverIncreasesBitrate() {
        for (int rate : new int[]{500, 1000, 1500}) {
            StreamRecovery r = new StreamRecovery(rate);
            r.started(0);
            r.interrupted(0);
            r.begin(1000);
            r.interrupted(1100);
            r.begin(3100);
            r.interrupted(3200);
            assertEquals(rate > 1000, r.reduce());
            assertEquals(Math.min(rate, 1000), r.bitrate());
        }
    }

    @Test public void wakeRequiresOptInLocalValidUnicastAndFailure() {
        loseConnection();
        String mac = "02:11:22:33:44:55";
        assertFalse(stream.requestWake(true, true, mac));
        stream.begin(1100);
        stream.interrupted(1200);
        assertFalse(stream.requestWake(false, true, mac));
        assertFalse(stream.requestWake(true, false, mac));
        for (String invalid : new String[]{null, "", "00:00:00:00:00:00", "ff:ff:ff:ff:ff:ff",
                "03:11:22:33:44:55", "02:11:22:33:44:xx"}) {
            assertFalse(stream.requestWake(true, true, invalid));
        }
        assertTrue(stream.requestWake(true, true, mac));
        assertFalse(stream.requestWake(true, true, mac));
    }

    @Test public void resumeRequiresTheSameRunningGameAndPairedHost() {
        ComputerDetails host = new ComputerDetails();
        host.uuid = "PC-A";
        host.busy = true;
        host.runningGameId = 12;
        host.pairState = PairingManager.PairState.PAIRED;
        assertTrue(StreamRecovery.matches("pc-a", 12, host));
        assertFalse(StreamRecovery.matches(null, 12, host));
        assertFalse(StreamRecovery.matches("PC-B", 12, host));
        assertFalse(StreamRecovery.matches("PC-A", 13, host));
        host.busy = false;
        assertFalse(StreamRecovery.matches("PC-A", 12, host));
        host.busy = true;
        host.pairState = PairingManager.PairState.NOT_PAIRED;
        assertFalse(StreamRecovery.matches("PC-A", 12, host));
        host.pairState = PairingManager.PairState.PAIRED;
        host.runningGameId = 0;
        assertFalse(StreamRecovery.matches("PC-A", 0, host));
    }
}
