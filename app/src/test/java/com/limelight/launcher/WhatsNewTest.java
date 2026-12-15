package com.limelight.launcher;

import com.limelight.R;
import com.limelight.ui.MoonColors;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static com.limelight.launcher.WhatsNew.*;
import static org.junit.Assert.*;

public class WhatsNewTest {
    private static String label(int id) {
        return "[" + id + "]";
    }

    private final WhatsNew guide = new WhatsNew(WhatsNewTest::label);

    @Test public void navigationEndsAndBackAlwaysLeavesAPathOut() {
        assertEquals(CLOSED, back(INDEX));
        assertEquals(CLOSED, restore(Integer.MIN_VALUE));
        assertEquals(CLOSED, restore(TOPICS.length));
        assertEquals(INDEX, restore(INDEX));
        int page = 0;
        for (Topic topic : TOPICS) {
            assertEquals(topic.ordinal(), restore(page));
            assertEquals(INDEX, back(page));
            page = next(page);
        }
        assertEquals(CLOSED, page);
    }

    @Test public void allTopicsHaveDistinctTitlesAndTwoInstructions() {
        Set<Integer> titles = new HashSet<>();
        assertEquals(12, TOPICS.length);
        for (Topic topic : TOPICS) {
            assertTrue(titles.add(topic.title));
            Step[] steps = guide.steps(topic);
            assertEquals(2, steps.length);
            for (Step step : steps) {
                assertFalse(step.path.isEmpty());
                assertFalse(step.body.isEmpty());
            }
        }
    }

    private void route(Topic topic, int step, int... path) {
        String remaining = guide.steps(topic)[step].path;
        for (int id : path) {
            String name = label(id);
            int start = remaining.indexOf(name);
            assertTrue(topic + " missing " + name, start >= 0);
            remaining = remaining.substring(start + name.length());
        }
    }

    @Test public void liveControlsFollowTheirOwnRows() {
        route(Topic.AIM, 0, R.string.news_cog, R.string.vr_panel_tab_display,
                R.string.vr_panel_controllers, R.string.motion_mode);
        route(Topic.DECK, 0, R.string.news_cog, R.string.vr_panel_tab_display,
                R.string.vr_panel_controllers, R.string.deck_title);
        route(Topic.DIAGNOSTICS, 0, R.string.news_cog, R.string.vr_panel_tab_display,
                R.string.vr_panel_stats, R.string.diag_title);
        route(Topic.DESKTOP, 0, R.string.news_cog, R.string.xr_desktop, R.string.xr_work, R.string.xr_gaming);
    }

    @Test public void distinguishesHostAndGameMenusAndSetupRequirements() {
        route(Topic.CALIBRATION, 0, R.string.news_pc, R.string.cal_title);
        route(Topic.CALIBRATION, 1, R.string.cal_start, R.string.cal_apply);
        route(Topic.PROFILE, 1, R.string.news_game, R.string.profile_title, R.string.xr_game_profile);
        route(Topic.PAD, 0, R.string.news_game, R.string.profile_title, R.string.pad_title);
        route(Topic.PAD, 1, R.string.profile_input, R.string.vr_toast_gamepad_mode);
        route(Topic.AIM, 1, R.string.news_game, R.string.profile_title, R.string.motion_mode);
        route(Topic.LIBRARY, 0, R.string.news_pcs, R.string.xrl_all);
        route(Topic.LIBRARY, 1, R.string.xrl_recent, R.string.xrl_favs);
        route(Topic.PROFILE, 0, R.string.profile_templates, R.string.xrl_save);
        route(Topic.USB, 0, R.string.xrl_all, R.string.xrl_settings, R.string.usb_title);
        route(Topic.USB, 1, R.string.news_pc, R.string.usb_title);
        route(Topic.RECOVERY, 0, R.string.category_basic_settings, R.string.recovery_auto);
        assertTrue(guide.steps(Topic.CALIBRATION)[0].body.contains(label(R.string.cal_desktop)));
        assertTrue(guide.steps(Topic.USB)[0].body.contains(label(R.string.news_usb)));
        assertTrue(guide.steps(Topic.RECOVERY)[1].body.contains(label(R.string.news_lower)));
    }

    private static double channel(int value) {
        double v = (value & 255) / 255.0;
        return v <= .04045 ? v / 12.92 : Math.pow((v + .055) / 1.055, 2.4);
    }

    private static double luminance(int rgb) {
        return .2126 * channel(rgb >> 16) + .7152 * channel(rgb >> 8) + .0722 * channel(rgb);
    }

    @Test public void launcherTextStaysLegibleThroughSelectionAndHover() {
        for (int bg : new int[]{MoonColors.NAVY, MoonColors.TILE, MoonColors.HOVER}) {
            for (int fg : new int[]{MoonColors.WHITE, MoonColors.LAVENDER, MoonColors.MUTED}) {
                assertTrue((luminance(fg) + .05) / (luminance(bg) + .05) >= 4.5);
            }
        }
        assertTrue((luminance(MoonColors.WHITE) + .05) / (luminance(MoonColors.ACTIVE) + .05) >= 4.5);
    }
}
