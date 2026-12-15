package com.limelight.preferences;

import com.limelight.nvstream.StreamRecovery;
import com.limelight.preferences.PreferenceConfiguration.FormatOption;
import com.limelight.preferences.StreamProfile.Field;
import com.limelight.preferences.StreamProfile.Source;
import com.limelight.preferences.StreamProfile.Template;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class StreamProfileTest {
    private PreferenceConfiguration defaults() {
        PreferenceConfiguration p = new PreferenceConfiguration();
        p.width = 3440;
        p.height = 1440;
        p.bitrate = 46000;
        p.fps = 80;
        p.videoFormat = FormatOption.FORCE_HEVC;
        p.framePacing = PreferenceConfiguration.FRAME_PACING_CAP_FPS;
        p.enableHdr = p.autoReconnect = p.vrDoffGrace = true;
        p.vrDistance = 5;
        return p;
    }

    @Test public void eachFieldInheritsIndependentlyEvenWhenExplicitlyEqualToOldDefault() {
        String[] values = {"1920x1080", "60", "30000", "AUTO", "0", "gamepad"};
        for (int mask = 0; mask < 64; mask++) {
            StreamProfile profile = new StreamProfile();
            for (Field field : Field.values()) {
                if ((mask & 1 << field.ordinal()) != 0) profile.set(field, values[field.ordinal()]);
            }
            PreferenceConfiguration p = defaults();
            profile.apply(p);
            for (Field field : Field.values()) {
                assertEquals((mask & 1 << field.ordinal()) != 0 ? values[field.ordinal()]
                        : StreamProfile.value(defaults(), field), StreamProfile.value(p, field));
            }
            assertTrue(p.enableHdr && p.autoReconnect && p.vrDoffGrace);
            assertEquals(5, p.vrDistance);
        }
    }

    @Test public void identicalExplicitValueIsNotInheritance() {
        StreamProfile p = new StreamProfile();
        p.set(Field.FPS, "80");
        PreferenceConfiguration config = defaults();
        p.apply(config);
        config.fps = 90;
        p.apply(config);
        assertEquals(80, config.fps);
        p.set(Field.FPS, null);
        config.fps = 120;
        p.apply(config);
        assertEquals(120, config.fps);
    }

    @Test public void eachChoiceSurvivesStorageAndLaunch() {
        for (Field f : Field.values()) {
            for (String v : f.choices) {
                StreamProfile profile = new StreamProfile();
                profile.set(f, v);
                PreferenceConfiguration config = defaults();
                profile.apply(config);
                assertEquals(v, StreamProfile.value(config, f));
                assertEquals(v, StreamProfile.read(java.util.Collections.singletonMap("42." + f, v), 42).get(f));
            }
        }
    }

    @Test public void onlyValidGameKeysAreRead() {
        Map<String, Object> entries = new HashMap<>();
        entries.put("42.RESOLUTION", "3440x1440");
        entries.put("42.FPS", 90);
        entries.put("42.BITRATE", "-5");
        entries.put("42.CODEC", "av2");
        entries.put("42.PACING", "4");
        entries.put("42.INPUT", "keyboard");
        entries.put("42.checkbox_vr_pointer", false);
        entries.put("4.FPS", "90");
        StreamProfile p = StreamProfile.read(entries, 42);
        assertEquals("3440x1440", p.get(Field.RESOLUTION));
        p.set(Field.RESOLUTION, null);
        assertTrue(p.empty());
        assertEquals("90", StreamProfile.read(entries, 4).get(Field.FPS));
        assertTrue(StreamProfile.read(entries, 2).empty());
    }

    @Test public void boundsAndCustomWideSizes() {
        for (String size : new String[]{"1x1", "8192x8192", "9999999999x1000", "3441x1440", "1920x1080x"}) {
            assertFalse(Field.RESOLUTION.valid(size));
        }
        assertTrue(Field.RESOLUTION.valid("5120x1440"));
        assertTrue(Field.BITRATE.valid("500"));
        assertTrue(Field.BITRATE.valid("150000"));
        assertFalse(Field.BITRATE.valid("499"));
        assertFalse(Field.BITRATE.valid("150001"));
        assertFalse(Field.FPS.valid("0"));
        assertFalse(Field.FPS.valid("241"));
    }

    @Test public void templatesAreIndependentAndPreserveInheritedCodecAndInput() {
        for (Template t : Template.values()) {
            StreamProfile a = t.profile();
            assertNull(a.get(Field.CODEC));
            assertNull(a.get(Field.INPUT));
            assertNotNull(a.get(Field.PACING));
            a.replace(null);
            assertTrue(a.empty());
            assertFalse(t.profile().empty());
        }
    }

    @Test public void copyReplacesOverridesAndCannotMutateSource() {
        Map<String, Object> saved = new HashMap<>();
        saved.put("1.name", "B");
        saved.put("1.FPS", "72");
        saved.put("2.name", "A");
        saved.put("2.INPUT", "gamepad");
        saved.put("3.name", "Target");
        saved.put("3.CODEC", "AUTO");
        saved.put("4.name", "Empty");
        saved.put("bad.name", "Corrupt");
        List<Source> list = StreamProfile.sources(saved, 3);
        assertEquals(2, list.size());
        assertEquals(2, list.get(0).id);
        StreamProfile draft = StreamProfile.read(saved, 3);
        draft.replace(list.get(1).profile);
        assertNull(draft.get(Field.CODEC));
        assertEquals("72", draft.get(Field.FPS));
        draft.set(Field.FPS, "90");
        assertEquals("72", list.get(1).profile.get(Field.FPS));
        assertEquals("AUTO", StreamProfile.read(saved, 3).get(Field.CODEC));
    }

    @Test public void sleepAndRetryReductionCannotRetuneTheNextLaunch() {
        StreamProfile profile = Template.COMPETITIVE.profile();
        PreferenceConfiguration launch = defaults();
        profile.apply(launch);
        StreamRecovery session = new StreamRecovery(launch.bitrate);
        assertTrue(session.started(0));
        assertTrue(session.interrupted(0));
        session.suspend();
        assertFalse(session.begin(1000));
        session.resume();
        assertTrue(session.begin(1000));
        assertTrue(session.interrupted(1000));
        assertTrue(session.begin(3000));
        assertTrue(session.interrupted(3000));
        assertTrue(session.reduce());
        assertEquals(12000, session.bitrate());
        assertEquals(24000, launch.bitrate);
        session.close();
        PreferenceConfiguration next = defaults();
        profile.apply(next);
        assertEquals(24000, next.bitrate);
    }
}
