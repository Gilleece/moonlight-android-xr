package com.limelight.calibration;

import com.limelight.calibration.StreamSample.Window;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.PreferenceConfiguration.FormatOption;
import com.limelight.preferences.StreamProfile;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Locale;

/** Single worker. A graph never joins two transports or spans a sleep. */
public final class StreamHealth {
    public static final int CAPACITY = 60;
    public enum Metric { RECEIVED, DECODED, RELEASED, RENDERED, RTT, VARIATION, DECODE_MS, RTP, FRAMES, MBPS }
    public enum Finding { WARMUP, IDLE, NETWORK, DECODE, PACING, RENDER, SOURCE, INCOMPLETE, STABLE }

    public static final class Stats {
        private long ms, received, decoded, released, rendered, lost, bytes, timings, decodeMs;
        private long expected, gaps, latencyCount, rtt, variation;
        private int windows, peakRtt = -1;
        private boolean packetCorrection;

        private void add(Stats s) {
            ms += s.ms;
            received += s.received;
            decoded += s.decoded;
            released += s.released;
            rendered += s.rendered;
            lost += s.lost;
            bytes += s.bytes;
            timings += s.timings;
            decodeMs += s.decodeMs;
            // A late packet may repair a hole counted in the previous window.
            expected += s.expected;
            gaps += s.gaps;
            latencyCount += s.latencyCount;
            rtt += s.rtt;
            variation += s.variation;
            peakRtt = Math.max(peakRtt, s.peakRtt);
            windows += s.windows;
        }

        public double value(Metric metric) {
            if (ms == 0) return Double.NaN;
            switch (metric) {
                case RECEIVED: return received * 1000.0 / ms;
                case DECODED: return decoded * 1000.0 / ms;
                case RELEASED: return released * 1000.0 / ms;
                case RENDERED: return rendered * 1000.0 / ms;
                case MBPS: return bytes * .008 / ms;
                case DECODE_MS: return timings == 0 ? Double.NaN : (double)decodeMs / timings;
                case RTT: return latencyCount == 0 ? Double.NaN : (double)rtt / latencyCount;
                case VARIATION: return latencyCount == 0 ? Double.NaN : (double)variation / latencyCount;
                case RTP: return packetCorrection || expected == 0 || gaps < 0 || gaps > expected
                        ? Double.NaN : gaps * 100.0 / expected;
                case FRAMES: return received + lost == 0 ? Double.NaN : lost * 100.0 / (received + lost);
                default: throw new AssertionError();
            }
        }

        // Indicators, not attribution. Pipelined decoding can take more than
        // a frame period without falling behind. An idle host may send very little.
        public Finding linkFinding() {
            if (windows < 3) return Finding.WARMUP;
            if (received < 10 * ms / 1000) return Finding.IDLE;
            if (value(Metric.FRAMES) >= 1 || value(Metric.RTP) >= 2 ||
                    value(Metric.RTT) > 50 || value(Metric.VARIATION) > 10) return Finding.NETWORK;
            if (latencyCount * 2 < windows || Double.isNaN(value(Metric.RTP))) return Finding.INCOMPLETE;
            return Finding.STABLE;
        }

        public Finding finding(int fps) {
            if (fps <= 0) return Finding.WARMUP;
            Finding link = linkFinding();
            if (link != Finding.STABLE && link != Finding.INCOMPLETE) return link;
            if (decoded < received * .90 || value(Metric.DECODE_MS) > 1500.0 / fps) return Finding.DECODE;
            if (released < decoded * .90) return Finding.PACING;
            if (rendered < released * .90) return Finding.RENDER;
            if (value(Metric.RECEIVED) < fps * .80) return Finding.SOURCE;
            if (link == Finding.INCOMPLETE || timings * 2 < decoded) return Finding.INCOMPLETE;
            return Finding.STABLE;
        }
    }

    /** Only numbers and closed vocabularies can reach history or the clipboard. */
    public static final class Summary {
        public int width, height, fps, format, kbps, reconnects, sleeps, peakRtt = -1;
        public int requestWidth, requestHeight, requestFps, launchKbps, pacing;
        public long ms;
        public FormatOption requested;
        public StreamProfile.Base base;
        public boolean game;
        public Finding finding = Finding.WARMUP;
        private final double[] values = new double[Metric.values().length];

        public double value(Metric metric) {
            return ms == 0 ? Double.NaN : values[metric.ordinal()];
        }

        public String codec() {
            switch (format) {
                case MoonBridge.VIDEO_FORMAT_H264: return "H.264";
                case MoonBridge.VIDEO_FORMAT_H265: return "HEVC";
                case MoonBridge.VIDEO_FORMAT_H265_MAIN10: return "HEVC 10-bit";
                case MoonBridge.VIDEO_FORMAT_AV1_MAIN8: return "AV1";
                case MoonBridge.VIDEO_FORMAT_AV1_MAIN10: return "AV1 10-bit";
                default: return "N/A";
            }
        }

        public String mode() {
            return (width > 0 && height > 0 ? width + "×" + height : "N/A") + "   " + codec()
                    + "   " + (fps > 0 ? fps + " FPS" : "N/A") + "   " + kbps / 1000f + " Mbps";
        }

        private String number(Metric metric) {
            double n = value(metric);
            return Double.isNaN(n) ? "N/A" : String.format(Locale.US, "%.2f", n);
        }

        public String report() {
            return "Moonlight XR | sampled " + ms / 1000 + " s | reconnects " + reconnects + " | holds " + sleeps
                    + "\nBase " + base + " | game overrides " + game
                    + "\nRequested " + requestWidth + "x" + requestHeight + " " + requestFps + " FPS "
                    + requested + " " + launchKbps + " kbps | pacing "
                    + new String[]{"minimum latency", "balanced", "FPS cap", "smoothness"}[pacing]
                    + "\nLast decoder output / stream target " + mode()
                    + "\nSession averages (active intervals only)"
                    + "\nFPS received " + number(Metric.RECEIVED) + " | decoded " + number(Metric.DECODED)
                    + " | released to Surface " + number(Metric.RELEASED)
                    + " | XR rendered ~" + number(Metric.RENDERED) + " | displayed N/A"
                    + "\nXR counts fresh texture draws, excluding repeat submissions. Display not measured."
                    + "\nVideo payload Mbps " + number(Metric.MBPS) + " | decoder output ms " + number(Metric.DECODE_MS)
                    + "\nEstimated control RTT ms " + number(Metric.RTT) + " | peak "
                    + (peakRtt < 0 ? "N/A" : peakRtt) + " | variation " + number(Metric.VARIATION)
                    + "\nEstimated RTP gaps % " + number(Metric.RTP) + " (video incl. parity, before recovery)"
                    + " | frame number gaps % " + number(Metric.FRAMES)
                    + "\nSession indicator " + finding + " (heuristic)";
        }

        public void write(DataOutput out) throws IOException {
            out.writeLong(ms);
            for (int n : new int[]{width, height, fps, format, kbps, reconnects, sleeps, peakRtt,
                    requestWidth, requestHeight, requestFps, launchKbps, pacing}) out.writeInt(n);
            out.writeUTF(requested.name());
            out.writeUTF(base.name());
            out.writeBoolean(game);
            out.writeUTF(finding.name());
            for (double n : values) out.writeDouble(n);
        }

        public static Summary read(DataInput in) throws IOException {
            Summary s = new Summary();
            s.ms = in.readLong();
            s.width = in.readInt();
            s.height = in.readInt();
            s.fps = in.readInt();
            s.format = in.readInt();
            s.kbps = in.readInt();
            s.reconnects = in.readInt();
            s.sleeps = in.readInt();
            s.peakRtt = in.readInt();
            s.requestWidth = in.readInt();
            s.requestHeight = in.readInt();
            s.requestFps = in.readInt();
            s.launchKbps = in.readInt();
            s.pacing = in.readInt();
            if (s.ms <= 0 || s.pacing < 0 || s.pacing > 3) throw new IOException();
            try {
                s.requested = FormatOption.valueOf(in.readUTF());
                s.base = StreamProfile.Base.valueOf(in.readUTF());
                s.game = in.readBoolean();
                s.finding = Finding.valueOf(in.readUTF());
            } catch (IllegalArgumentException e) {
                throw new IOException(e);
            }
            for (int i = 0; i < s.values.length; i++) {
                double n = in.readDouble();
                if (n < 0 || n > 1e9) throw new IOException();
                s.values[i] = n;
            }
            return s;
        }
    }

    private final ArrayDeque<Stats> series = new ArrayDeque<>(CAPACITY);
    private final Stats total = new Stats();
    private final Summary session = new Summary();
    private Window previous;
    private int previousDraws;

    public StreamHealth(int width, int height, int fps, int kbps, FormatOption codec,
                        int pacing, StreamProfile.Base base, boolean game) {
        session.requestWidth = width;
        session.requestHeight = height;
        session.requestFps = fps;
        session.launchKbps = session.kbps = kbps;
        session.requested = codec;
        session.pacing = pacing;
        session.base = base;
        session.game = game;
    }

    public void restart(int kbps, boolean retry, boolean sleep) {
        if (retry) session.reconnects++;
        if (sleep) session.sleeps++;
        session.kbps = kbps;
        series.clear();
        previous = null;
    }

    public void accept(Window w, int draws) {
        Window p = previous;
        int rendered = draws - previousDraws;
        previousDraws = draws;
        previous = w;
        session.width = w.width;
        session.height = w.height;
        session.fps = w.fps;
        session.format = w.format;
        if (p == null || w.duration - p.duration > 2500 || w.duration <= p.duration ||
                w.width != p.width || w.height != p.height || w.format != p.format || w.fps != p.fps) {
            series.clear();
            return;
        }
        Stats s = new Stats();
        s.windows = 1;
        s.ms = w.duration - p.duration;
        s.received = w.received - p.received;
        s.decoded = w.decoded - p.decoded;
        s.released = w.released - p.released;
        s.rendered = rendered;
        s.bytes = w.bytes - p.bytes;
        s.timings = w.timings - p.timings;
        s.decodeMs = w.decodeMs - p.decodeMs;
        s.lost = w.lost - p.lost;
        s.expected = w.expected - p.expected;
        s.gaps = w.gaps - p.gaps;
        s.packetCorrection = s.gaps < 0;
        if (w.rtt > 0 && w.variation >= 0) {
            s.rtt = s.peakRtt = w.rtt;
            s.variation = w.variation;
            s.latencyCount = 1;
        }
        if (series.size() == CAPACITY) series.removeFirst();
        series.addLast(s);
        total.add(s);
    }

    public Stats[] series() {
        return series.toArray(new Stats[0]);
    }

    public Stats recent() {
        Stats recent = new Stats();
        int skip = series.size() - 5;
        for (Stats s : series) if (--skip < 0) recent.add(s);
        return recent;
    }

    public Summary summary() {
        session.ms = total.ms;
        session.peakRtt = total.peakRtt;
        session.finding = total.finding(session.fps);
        for (Metric metric : Metric.values()) session.values[metric.ordinal()] = total.value(metric);
        return session;
    }
}
