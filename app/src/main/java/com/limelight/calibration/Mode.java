package com.limelight.calibration;

import com.limelight.nvstream.StreamConfiguration;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.preferences.PreferenceConfiguration.FormatOption;

/** One SDR stream request. Server codec flags differ from the RTSP format flags. */
public final class Mode {
    public enum Codec {
        AVC("H.264", "video/avc", 1, MoonBridge.VIDEO_FORMAT_H264, FormatOption.FORCE_H264),
        HEVC("HEVC", "video/hevc", 0x100, MoonBridge.VIDEO_FORMAT_H265, FormatOption.FORCE_HEVC),
        AV1("AV1", "video/av01", 0x10000, MoonBridge.VIDEO_FORMAT_AV1_MAIN8, FormatOption.FORCE_AV1);

        final String label;
        public final String mime;
        final int flag, format;
        final FormatOption preference;

        Codec(String label, String mime, int flag, int format, FormatOption preference) {
            this.label = label;
            this.mime = mime;
            this.flag = flag;
            this.format = format;
            this.preference = preference;
        }

        public boolean advertised(int mask) {
            return (mask & flag) != 0 || (mask == 0 && this == AVC);
        }

        static Codec negotiated(int format) {
            for (Codec c : values()) if (format == c.format) return c;
            return null;
        }
    }

    public final Codec codec;
    public final int width, height, fps, kbps;

    Mode(Codec codec, int height, int fps, int kbps) {
        if ((height != 720 && height != 1080 && height != 1440 && height != 2160)
                || fps < 30 || fps > 120 || kbps < 2000 || kbps > 100000) {
            throw new IllegalArgumentException();
        }
        this.codec = codec;
        this.height = height;
        this.width = height * 16 / 9;
        this.fps = fps;
        this.kbps = kbps;
    }

    public boolean supported(int mask, boolean fourK, int maxFps) {
        return codec.advertised(mask) && (height < 2160 || fourK) && fps <= maxFps;
    }

    public void apply(PreferenceConfiguration prefs) {
        prefs.width = width;
        prefs.height = height;
        prefs.fps = fps;
        prefs.bitrate = kbps;
        prefs.videoFormat = codec.preference;
        prefs.enableHdr = false;
    }

    public static StreamConfiguration.Builder videoSettings(PreferenceConfiguration prefs, int rate, int formats) {
        return new StreamConfiguration.Builder()
                .setSupportedVideoFormats(formats)
                .setResolution(prefs.width, prefs.height)
                .setLaunchRefreshRate(prefs.fps)
                .setRefreshRate(rate)
                .setBitrate(prefs.bitrate);
    }

    String encode() {
        return codec.name() + "," + height + "," + fps + "," + kbps;
    }

    static Mode parse(String encoded) {
        String[] p = encoded.split(",");
        if (p.length != 4) throw new IllegalArgumentException();
        return new Mode(Codec.valueOf(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
    }
}
