package com.limelight.calibration;

/** The two codec threads only update counters. The worker samples them once per second. */
public final class StreamSample {
    private int width, height, rate, format;
    private int received, decoded, released, lastFrame, lost, timings;
    private long bytes, decodeMs;

    public synchronized void negotiated(int format, int width, int height, int rate) {
        this.format = format;
        this.width = width;
        this.height = height;
        this.rate = rate;
    }

    public synchronized void outputSize(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public synchronized void received(int frame, int length) {
        if (received > 0 && frame == lastFrame) return;
        if (received > 0) lost += Math.max(0, frame - lastFrame - 1);
        lastFrame = frame;
        received++;
        bytes += length;
    }

    public synchronized void decoded(long elapsedMs) {
        decoded++;
        if (elapsedMs >= 0 && elapsedMs < 1000) {
            timings++;
            decodeMs += elapsedMs;
        }
    }

    public synchronized void released() {
        released++;
    }

    public synchronized Window take(long duration, long rttInfo, long packets) {
        Window window = new Window();
        window.format = format;
        window.released = released;
        window.width = width;
        window.height = height;
        window.fps = rate;
        window.codec = Mode.Codec.negotiated(format);
        window.duration = duration;
        window.received = received;
        window.decoded = decoded;
        window.lost = lost;
        window.timings = timings;
        window.decodeMs = decodeMs;
        window.bytes = bytes;
        window.rtt = (int)(rttInfo >> 32);
        window.variation = (int)rttInfo;
        window.expected = (int)(packets >>> 32);
        window.gaps = (int)packets;
        // Preserve the frame number across sampling boundaries.
        return window;
    }

    public static final class Window {
        int format, released;
        int width, height, fps, received, decoded, lost, timings, rtt, variation, expected, gaps;
        long duration, bytes, decodeMs;
        Mode.Codec codec;
    }
}
