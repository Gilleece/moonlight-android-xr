package com.limelight.preferences;

import org.junit.Test;

import static org.junit.Assert.*;

public class LauncherSettingsTest {
    private final PreferenceConfiguration prefs = new PreferenceConfiguration();

    @Test public void editDoesNotChangeCustomResolutionOrOriginalPreferences() {
        prefs.width = 3440;
        prefs.height = 1440;
        prefs.fps = 85;
        prefs.bitrate = 7000;
        prefs.videoFormat = PreferenceConfiguration.FormatOption.AUTO;
        LauncherSettings draft = new LauncherSettings(prefs);
        draft.rate(1);
        draft.bitrate(-1);
        draft.format(1);
        assertEquals(3440, draft.width);
        assertEquals(90, draft.fps);
        assertEquals(6000, draft.kbps);
        assertEquals("H.264", draft.codecName());
        draft.resolution(-1);
        assertEquals(1920, draft.width);
        assertEquals(3440, prefs.width);
        assertEquals(85, prefs.fps);
        assertEquals(7000, prefs.bitrate);
        assertEquals(PreferenceConfiguration.FormatOption.AUTO, prefs.videoFormat);
    }

    @Test public void boundedRatesAndResolutions() {
        prefs.width = 1280;
        prefs.height = 720;
        prefs.fps = 60;
        prefs.bitrate = 20000;
        LauncherSettings draft = new LauncherSettings(prefs);
        for (int direction : new int[]{1, -1}) {
            for (int i = 0; i < 70; i++) {
                draft.resolution(direction);
                draft.rate(direction);
                draft.bitrate(direction);
            }
            assertEquals(direction > 0 ? 2160 : 480, draft.height);
            assertEquals(direction > 0 ? 120 : 30, draft.fps);
            assertEquals(direction > 0 ? 150000 : 1000, draft.kbps);
        }
    }

    @Test public void codecWrapsBothWays() {
        prefs.videoFormat = PreferenceConfiguration.FormatOption.AUTO;
        LauncherSettings draft = new LauncherSettings(prefs);
        draft.format(-1);
        assertEquals("AV1", draft.codecName());
        draft.format(1);
        assertEquals("Auto", draft.codecName());
    }
}
