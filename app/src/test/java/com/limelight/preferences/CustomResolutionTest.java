package com.limelight.preferences;

import org.junit.Test;

import static org.junit.Assert.*;

public class CustomResolutionTest {
    @Test public void ultrawideUsesTheNormalBitratePath() {
        String size = PreferenceConfiguration.customResolution(" 03440", "1440 ");
        assertEquals("3440x1440", size);
        int rate = PreferenceConfiguration.getDefaultBitrate(size, "90");
        assertTrue(rate > PreferenceConfiguration.getDefaultBitrate("2560x1440", "90"));
        assertTrue(rate < PreferenceConfiguration.getDefaultBitrate("3840x2160", "90"));
        assertEquals("7680x2160", PreferenceConfiguration.customResolution("7680", "2160"));
    }

    @Test public void invalidInputCannotBecomeAStoredSize() {
        for (String width : new String[]{"", "-2", "0", "2", "3439", "8194", "999999999999", "1x2"}) {
            assertNull(PreferenceConfiguration.customResolution(width, "1440"));
        }
        assertNull(PreferenceConfiguration.customResolution("3840", "1079"));
        assertNull(PreferenceConfiguration.customResolution("8192", "8192"));
        assertNull(PreferenceConfiguration.customResolution("1920", "0"));
    }
}
