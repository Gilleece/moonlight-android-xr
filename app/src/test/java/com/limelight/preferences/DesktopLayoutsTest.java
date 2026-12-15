package com.limelight.preferences;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static com.limelight.binding.video.XrShared.*;
import static org.junit.Assert.*;

public class DesktopLayoutsTest {
    private final Map<String, Object> values = new HashMap<>();
    private final SharedPreferences prefs = (SharedPreferences) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class[]{SharedPreferences.class, SharedPreferences.Editor.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getString":
                    case "getInt": return values.containsKey(args[0]) ? values.get(args[0]) : args[1];
                    case "putInt":
                    case "putString": values.put((String)args[0], args[1]); return proxy;
                    case "edit": return proxy;
                    case "apply": return null;
                    default: throw new AssertionError(method);
                }
            });

    @Test public void hostIdentityAndMissingContext() {
        assertNotEquals(DesktopLayouts.name("pc-1"), DesktopLayouts.name("pc-2"));
        assertNull(DesktopLayouts.name("../pc"));
        assertNull(DesktopLayouts.name(null));
        DesktopLayouts detached = new DesktopLayouts(null, 42);
        detached.select(1);
        assertEquals(0, detached.selected());
    }

    @Test public void selectionFollowsAppButPlacementsBelongToPc() {
        DesktopLayouts desk = new DesktopLayouts(prefs, 10);
        DesktopLayouts game = new DesktopLayouts(prefs, 11);
        assertEquals(0, desk.selected());
        assertEquals(1, desk.work());
        assertEquals(4, desk.gaming());
        float[] frame = new float[IN_SLOTS];
        frame[IN_DESKTOP_POSES + 7] = 1.2f;
        desk.save(2, frame);
        game.select(3);
        assertEquals(2, new DesktopLayouts(prefs, 10).selected());
        assertEquals(2, game.work());
        assertEquals(3, desk.gaming());
        assertEquals(1.2f, game.restore()[DESKTOP_VALUES + 7], 0);
        desk.select(0);
        assertEquals(3, game.selected());
        assertEquals(1.2f, desk.restore()[DESKTOP_VALUES + 7], 0);
    }

    @Test public void allFourSlotsRoundTripWithoutSinglePoseOrPresetChanges() {
        values.put("vr_screen_pose", "original");
        values.put("selection", "balanced");
        float[] frame = new float[IN_SLOTS];
        DesktopLayouts desk = new DesktopLayouts(prefs, 10);
        for (int i = 1; i <= 4; i++) {
            Arrays.fill(frame, IN_DESKTOP_POSES, IN_SLOTS, i + .32f);
            desk.save(i, frame);
        }
        float[] result = desk.restore();
        assertEquals(DESKTOP_VALUES * 4, result.length);
        for (int j = 0; j < result.length; j++) assertEquals((j / DESKTOP_VALUES + 1) + .32f, result[j], 0);
        assertEquals("balanced", values.get("selection"));
        assertEquals("original", values.get("vr_screen_pose"));
    }

    @Test public void malformedSlotIsIsolatedAndInvalidSelectionsAreIgnored() {
        DesktopLayouts desk = new DesktopLayouts(prefs, 10);
        float[] frame = new float[IN_SLOTS];
        frame[IN_DESKTOP_POSES] = 7;
        desk.save(4, frame);
        desk.select(5);
        desk.select(-1);
        assertEquals(4, desk.selected());
        String valid = (String)values.get("v1_4");
        for (Object invalid : new Object[]{42, "0,1", valid.replace("7.0", "NaN"),
                valid.replace("7.0", "Infinity"), valid.replace("7.0", "x")}) {
            values.put("v1_1", invalid);
            assertEquals(0, desk.restore()[0], 0);
            assertEquals(7, desk.restore()[3 * DESKTOP_VALUES], 0);
        }
        values.put("app_10", "bad");
        assertEquals(0, desk.selected());
        values.put("app_10", 5);
        assertEquals(0, desk.selected());
    }
}
