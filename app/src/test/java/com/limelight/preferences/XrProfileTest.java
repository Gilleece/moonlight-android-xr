package com.limelight.preferences;

import org.junit.Test;
import static org.junit.Assert.*;

public class XrProfileTest {
    @Test public void copyPanelStatsButKeepHintDismissalGlobal() {
        assertTrue(XrProfile.isVr(PreferenceConfiguration.ENABLE_PERF_OVERLAY_STRING));
        assertFalse(XrProfile.isVr(PreferenceConfiguration.VR_HAND_LOCK_HINT_SEEN_PREF_STRING));
    }

    @Test public void hostAndAppAreBothPartOfTheIdentity() {
        assertNotEquals(XrProfile.name("pc-a", 1), XrProfile.name("pc-b", 1));
        assertNotEquals(XrProfile.name("pc-a", 1), XrProfile.name("pc-a", 2));
        assertNull(XrProfile.name("../pc", 2));
        assertNull(XrProfile.name(null, 2));
        assertNull(XrProfile.name("pc", -1));
    }

    @Test public void onlySessionSettingsAreCopied() {
        for (String key : new String[]{"checkbox_vr_eye_swap", "vr_binding_side",
                "vr_screen_pose", "seekbar_vr_picture_gamma", "list_vr_depth_source"}) {
            assertTrue(XrProfile.isVr(key));
        }
        assertFalse(XrProfile.isVr("checkbox_enable_vr_mode"));
        assertFalse(XrProfile.isVr("list_resolution"));
    }

    @Test public void customAspectMustBeBounded() {
        assertEquals(21f/9, XrOptions.aspect("21:9"), 0.0001f);
        assertEquals(1.5f, XrOptions.aspect(" 3 : 2 "), 0.0001f);
        for (String ratio : new String[]{"NaN:1", "3:0", "-1:-1", "3", "1:2:3", "6:1"}) {
            assertEquals(0, XrOptions.aspect(ratio), 0);
        }
    }
}
