package com.limelight.nvstream;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.nvstream.jni.MoonBridge;

/** One foreground game. All transitions run on the UI thread, using elapsed realtime. */
public final class StreamRecovery {
    private static final int[] DELAYS = {1, 2, 4, 8, 12, 12, 12, 12};
    public static final int LIMIT = DELAYS.length;
    public static final long ATTEMPT_MS = 25_000;
    private static final long STABLE_MS = 30_000;

    public enum State { STARTING, LIVE, WAITING, TRYING, EXHAUSTED, CLOSED }

    private State state = State.STARTING;
    private long liveSince, due;
    private boolean suspended, wakeSent, reduced;
    private int attempts, bitrate;

    public StreamRecovery(int bitrate) {
        this.bitrate = bitrate;
    }

    public State state() { return state; }
    public int attempts() { return attempts; }
    public int bitrate() { return bitrate; }
    public boolean reduced() { return reduced; }

    public boolean active() {
        return state == State.WAITING || state == State.TRYING || state == State.EXHAUSTED;
    }

    public boolean started(long now) {
        if (state != State.STARTING && state != State.TRYING) return false;
        liveSince = now;
        state = State.LIVE;
        return true;
    }

    // An RTSP handshake followed immediately by another disconnect must not
    // reset the budget. In particular, a host can accept but send no video.
    public boolean interrupted(long now) {
        if (state == State.LIVE) {
            if (now - liveSince >= STABLE_MS) {
                attempts = 0;
                wakeSent = false;
            }
        } else if (state != State.TRYING) {
            return false;
        }
        if (attempts == LIMIT) {
            state = State.EXHAUSTED;
        } else {
            state = State.WAITING;
            due = now + DELAYS[attempts] * 1000L;
        }
        return true;
    }

    public void suspend() {
        suspended = true;
    }

    public void resume() {
        suspended = false;
    }

    public long remaining(long now) {
        return Math.max(0, due - now);
    }

    public boolean begin(long now) {
        if (suspended || state != State.WAITING || now < due) return false;
        state = State.TRYING;
        attempts++;
        return true;
    }

    public boolean canReduce() {
        return state == State.WAITING && attempts >= 2 && !reduced && bitrate > 1000;
    }

    public int lowerBitrate() {
        return Math.max(1000, bitrate / 2);
    }

    public boolean reduce() {
        if (suspended || !canReduce()) return false;
        bitrate = lowerBitrate();
        reduced = true;
        return true;
    }

    public boolean requestWake(boolean enabled, boolean local, String mac) {
        if (suspended || state != State.WAITING || attempts == 0 || wakeSent || !enabled || !local
                || mac == null || !mac.matches("(?i)[0-9a-f][02468ace](:[0-9a-f]{2}){5}")
                || mac.equals("00:00:00:00:00:00")) return false;
        wakeSent = true;
        return true;
    }

    public void close() {
        state = State.CLOSED;
    }

    public static boolean transportLoss(int error) {
        // Socket errors, timeout/disconnect and the two video watchdogs.
        // Exclude orderly host stops, host HRESULTs and fatal encoder errors.
        return error == -1 || (error > 0 && error < 256)
                || error == MoonBridge.ML_ERROR_NO_VIDEO_TRAFFIC
                || error == MoonBridge.ML_ERROR_NO_VIDEO_FRAME;
    }

    public static boolean idle(String uuid, ComputerDetails host) {
        return uuid != null && !uuid.isEmpty() && uuid.equalsIgnoreCase(host.uuid)
                && host.pairState == PairingManager.PairState.PAIRED && !host.busy
                && host.runningGameId == 0;
    }

    public static boolean matches(String uuid, int appId, ComputerDetails host) {
        return uuid != null && !uuid.isEmpty() && uuid.equalsIgnoreCase(host.uuid)
                && host.pairState == PairingManager.PairState.PAIRED && host.busy
                && appId != StreamConfiguration.INVALID_APP_ID && appId == host.runningGameId;
    }
}
