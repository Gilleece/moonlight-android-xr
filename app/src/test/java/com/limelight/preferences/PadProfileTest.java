package com.limelight.preferences;

import android.content.SharedPreferences;

import com.limelight.preferences.StreamProfile.Field;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static com.limelight.binding.video.XrShared.*;
import static org.junit.Assert.*;

public class PadProfileTest {
    private final Map<String, Object> data = new HashMap<>();
    private final SharedPreferences prefs = (SharedPreferences) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class[]{SharedPreferences.class, SharedPreferences.Editor.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getString": return data.containsKey(args[0]) ? data.get(args[0]) : args[1];
                    case "putString":
                        if (args[1] == null) data.remove(args[0]);
                        else data.put((String)args[0], args[1]);
                        return proxy;
                    case "edit": return proxy;
                    case "apply": return null;
                    default: throw new AssertionError(method);
                }
            });

    private PadProfile game(int id) {
        return new PadProfile(prefs, id, data.get(id + ".pad"));
    }

    @Test public void defaultsHaveNoSideEffectsAndMatchThePacket() {
        PadProfile p = game(42);
        p.save();
        assertTrue(data.isEmpty());
        assertArrayEquals(new int[]{PAD_X, PAD_Y, PAD_A, PAD_B, PAD_LB, PAD_RB, PAD_LS_CLICK,
                PAD_RS_CLICK, PAD_TARGET_LT, PAD_TARGET_RT, 0,0,0,0,13,13,100,100,0,0,1200}, p.snapshot());
        assertEquals(PAD_FIELDS, p.snapshot().length);
    }

    @Test public void everyAllowedValueSurvivesStorageAndTransfer() {
        PadProfile p = game(1);
        for (int i = 0; i < PAD_FIELDS; i++) {
            for (int n : p.choices(i)) {
                p.set(i, n);
                p.save();
                assertEquals(n, game(1).get(i));
                String code = PadProfile.encode(p.snapshot());
                assertArrayEquals(p.snapshot(), PadProfile.decode(code));
                assertTrue(code.matches("MXR-PAD-1/[-0-9/]+[a-f0-9]+"));
            }
        }
    }

    @Test public void rejectTruncatedUnknownOrCorruptProfilesAsAUnit() {
        PadProfile p = game(2);
        p.set(0, -3);
        String code = PadProfile.encode(p.snapshot());
        assertNull(PadProfile.decode(null));
        assertNull(PadProfile.decode(code.replace("-1/", "-2/")));
        assertNull(PadProfile.decode(code + code + code));
        for (int i = 0; i < code.length(); i++) {
            assertNull(PadProfile.decode(code.substring(0, i)));
            assertNull(PadProfile.decode(code.substring(0, i) + "#" + code.substring(i + 1)));
        }
        for (int i = 0; i < PAD_FIELDS; i++) {
            int[] invalid = p.snapshot();
            invalid[i] = i < PAD_ZONE_L ? PAD_A | PAD_B : -1;
            String forged = PadProfile.encode(invalid);
            assertNull(PadProfile.decode(forged));
            assertArrayEquals(game(2).snapshot(), new PadProfile(null, 0, forged).snapshot());
        }
        data.put("2.pad", 3);
        assertArrayEquals(game(1).snapshot(), game(2).snapshot());
    }

    @Test public void transferAndResetAreIndependentOfStartupBindingsAndOtherGames() {
        data.put("2.INPUT", "gamepad");
        data.put("2.motion", "calibration");
        data.put("2.deck", "shortcut");
        PadProfile a = game(1);
        a.set(PAD_GYRO, PAD_GYRO_LT);
        a.set(PAD_VIBRATION_L, 0);
        a.set(PAD_MOUSE, 2);
        a.save();
        PadProfile b = game(2);
        b.replace(a);
        a.reset();
        a.save();
        assertFalse(data.containsKey("2.pad"));
        b.save();
        assertFalse(data.containsKey("1.pad"));
        assertEquals("gamepad", StreamProfile.read(data, 2).get(Field.INPUT));
        assertEquals(PAD_GYRO_LT, game(2).get(PAD_GYRO));
        assertEquals(0, game(2).get(PAD_VIBRATION_L));
        assertEquals(2, game(2).get(PAD_MOUSE));
        new StreamProfile().save(prefs, 2, "game");
        assertArrayEquals(b.snapshot(), game(2).snapshot());
        b.reset();
        b.save();
        assertEquals("calibration", data.get("2.motion"));
        assertEquals("shortcut", data.get("2.deck"));
        assertEquals(2, data.size());
    }

    @Test public void pointerAndLaunchArraysCannotModifyTheDraft() {
        PadProfile p = game(1);
        int[] snapshot = p.snapshot();
        snapshot[0] = -1;
        p.choices(0)[0] = -1;
        p.set(0, -4);
        p.set(PAD_ZONE_L, 100);
        p.set(PAD_THRESHOLD_R, 0);
        p.set(PAD_SPEED, Integer.MAX_VALUE);
        p.save();
        assertTrue(data.isEmpty());
        assertEquals(PAD_X, p.choices(0)[0]);
        assertArrayEquals(game(1).snapshot(), p.snapshot());
    }
}
