package com.limelight.calibration;

import java.util.ArrayList;
import java.util.List;

import com.limelight.calibration.Mode.Codec;
import com.limelight.calibration.StreamSample.Window;

/** Planning, measurement and ranking have no Android or transport dependencies. */
public final class Calibration {
    public enum Preset { COMPETITIVE, BALANCED, QUALITY }
    enum Limit { HOST, DEVICE, FAILED, CHANGED, SAMPLES, LATENCY, PACKETS, NETWORK, DECODE, DELIVERY, GOOD }

    interface Support {
        boolean canDecode(Mode mode);
    }

    static List<Trial> plan(int mask, boolean fourK, int maxFps, Support support) {
        return plan(mask, fourK, maxFps, support, false);
    }

    static List<Trial> plan(int mask, boolean fourK, int maxFps, Support support, boolean usb) {
        List<Trial> trials = new ArrayList<>();
        int standard = Math.min(60, maxFps);
        for (Codec codec : Codec.values()) {
            trials.add(candidate(codec, 1080, standard, 16000, mask, fourK, maxFps, support));
        }
        for (Codec codec : Codec.values()) {
            if (maxFps > standard) {
                trials.add(candidate(codec, 1080, maxFps, usb ? 32000 : 24000, mask, fourK, maxFps, support));
            }
            trials.add(candidate(codec, 1440, standard, usb ? 45000 : 30000, mask, fourK, maxFps, support));
            trials.add(candidate(codec, 2160, standard, usb ? 90000 : 65000, mask, fourK, maxFps, support));
        }
        // A lighter reference point for links that struggle at 1080p.
        for (Codec codec : Codec.values()) {
            Trial light = candidate(codec, 720, standard, 7000, mask, fourK, maxFps, support);
            if (light.limit == null) {
                trials.add(0, light);
                break;
            }
        }
        return trials;
    }

    private static Trial candidate(Codec codec, int height, int rate, int kbps, int mask, boolean fourK,
                                   int maxFps, Support support) {
        Trial t = new Trial(new Mode(codec, height, rate, kbps));
        if (!t.request.supported(mask, fourK, maxFps)) t.limit = Limit.HOST;
        else if (!support.canDecode(t.request)) t.limit = Limit.DEVICE;
        return t;
    }

    static final class Trial {
        final Mode request;
        Limit limit;
        Codec codec;
        int width, height, fps;
        double received, decoded, kbps, rtt, variation, frameLoss, packetLoss, decodeMs, worstFps;

        Trial(Mode mode) {
            request = mode;
        }

        void measure(List<Window> samples) {
            limit = Limit.SAMPLES;
            if (samples.size() < 2) return;
            Window start = samples.get(0);
            Window end = samples.get(samples.size() - 1);
            codec = end.codec;
            width = end.width;
            height = end.height;
            fps = end.fps;
            long ms = end.duration - start.duration;
            if (ms <= 0) return;
            double seconds = ms / 1000.0;
            int frames = end.received - start.received;
            int missing = end.lost - start.lost;
            int timings = end.timings - start.timings;
            int packets = end.expected - start.expected;
            received = frames / seconds;
            decoded = (end.decoded - start.decoded) / seconds;
            kbps = (end.bytes - start.bytes) * 8.0 / ms;
            frameLoss = frames > 0 ? 100.0 * missing / (frames + missing) : -1;
            packetLoss = packets > 0 ? 100.0 * Math.max(0, end.gaps - start.gaps) / packets : -1;
            decodeMs = timings > 0 ? (double)(end.decodeMs - start.decodeMs) / timings : -1;
            worstFps = decoded;
            int count = 0;
            double sum = 0, jitter = 0;
            for (int i = 1; i < samples.size(); i++) {
                Window w = samples.get(i), prev = samples.get(i - 1);
                long elapsed = w.duration - prev.duration;
                if (elapsed > 0) worstFps = Math.min(worstFps, 1000.0 * (w.decoded - prev.decoded) / elapsed);
                if (w.rtt > 0 && w.variation >= 0) {
                    sum += w.rtt;
                    jitter += w.variation;
                    count++;
                }
            }
            rtt = count >= 4 ? sum / count : -1;
            variation = count >= 4 ? jitter / count : -1;
            // A parked desktop can generate repeated frames at full cadence.
            // Require appreciable payload as well as valid decoder timings.
            if (codec == null) return;
            if (codec != request.codec || width != request.width || height != request.height || fps != request.fps) {
                limit = Limit.CHANGED;
            } else if (ms < 5000 || frames < 90 || timings < Math.max(60, frames * .8)
                    || kbps < request.kbps * .35) limit = Limit.SAMPLES;
            else if (rtt < 0) limit = Limit.LATENCY;
            else if (packets < 100) limit = Limit.PACKETS;
            else if (frameLoss > 1 || packetLoss > 2 || variation > 12 || rtt > 100) limit = Limit.NETWORK;
            else if (decodeMs > 850.0 / fps || decoded < received * .93) limit = Limit.DECODE;
            else if (decoded < fps * .85 || worstFps < fps * .65 || received < fps * .85) limit = Limit.DELIVERY;
            else limit = Limit.GOOD;
        }

        // Reward detail and cadence only after enforcing a minimum stability floor.
        double score(Preset preset) {
            double detail = height / 1080.0;
            double speed = fps / 60.0;
            double risk = frameLoss * 12 + packetLoss * 5 + variation + (1 - Math.min(1, worstFps / fps)) * 20;
            double delay = rtt + decodeMs + 1000.0 / fps;
            switch (preset) {
                case COMPETITIVE: return speed * 14 - delay - risk - request.kbps / 10000.0;
                case BALANCED: return Math.min(detail, 1.34) * 30 + speed * 9 - delay * .45
                        - risk * 1.5 - request.kbps / 8000.0;
                default: return detail * 45 + speed * 6 - delay * .3 - risk;
            }
        }
    }

    static Trial best(List<Trial> trials, Preset preset) {
        Trial best = null;
        for (Trial t : trials) {
            if (t.limit == Limit.GOOD && (best == null || t.score(preset) > best.score(preset))) best = t;
        }
        return best;
    }
}
