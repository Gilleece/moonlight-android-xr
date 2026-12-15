package com.limelight.preferences;

import android.content.SharedPreferences;

import com.limelight.binding.input.VrBindings;
import com.limelight.preferences.StreamProfile.Field;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static com.limelight.preferences.MotionProfile.*;
import static org.junit.Assert.*;

public class MotionProfileTest {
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

    private MotionProfile game(int id) {
        return new MotionProfile(prefs, id, data.get(id + ".motion"));
    }

    @Test public void startupInheritanceResolvesOneModeOnly() {
        for (String global : Field.INPUT.choices) {
            for (String value : new String[]{null, "pointer", "motion", "gamepad"}) {
                PreferenceConfiguration config = new PreferenceConfiguration();
                config.startupInput(global);
                StreamProfile profile = new StreamProfile();
                profile.set(Field.INPUT, value);
                profile.apply(config);
                assertEquals(value == null ? global : value, StreamProfile.value(config, Field.INPUT));
                assertFalse(config.startGamepad && config.startMotion);
            }
        }
    }

    @Test public void defaultsAreLocalAndLiveEditsKeepOtherGameSettings() {
        MotionProfile first = game(42);
        first.save();
        assertTrue(data.isEmpty());
        data.put("42.INPUT", "gamepad");
        first.set(HAND, 0);
        first.set(X, 31);
        first.set(Y, 4);
        first.set(ACCEL, 180);
        first.set(DEAD, 6);
        first.set(PRECISION, 25);
        first.save();
        assertEquals(first.encode(), game(42).encode());
        assertNull(game(4).encode());
        assertEquals("gamepad", StreamProfile.read(data, 42).get(Field.INPUT));
        new StreamProfile().save(prefs, 42, "A");
        assertEquals(first.encode(), game(42).encode());
        first.reset();
        first.save();
        assertTrue(data.isEmpty());
    }

    @Test public void everyChoiceRoundTripsAndNoLocalActionBecomesAMouseButton() {
        MotionProfile m = game(1);
        for (int i = 0; i < m.count(); i++) {
            for (int value : m.choices(i)) {
                m.set(i, value);
                m.save();
                MotionProfile loaded = game(1);
                assertEquals(value, loaded.get(i));
                if (i >= FIRST_BUTTON) assertTrue(loaded.bindings().code(i - FIRST_BUTTON) >= -3);
            }
        }
    }

    @Test public void corruptAndUnsupportedValuesFallBack() {
        for (Object invalid : new Object[]{42, "1,2", "", "1,0,999,3,0,20,-77,-5,32,82,-2,-4,69,27,87,83,65,68"}) {
            data.put("7.motion", invalid);
            assertNull(game(7).encode());
        }
        assertNull(MotionProfile.load(null, "../", 1).encode());
        assertNull(MotionProfile.load(null, "host", 0).encode());
    }

    @Test public void secondaryImportKeepsBothGripsAndReservesStickClicks() {
        MotionProfile m = game(1);
        data.put(VrBindings.PREFIX + 2, "-3");
        data.put(VrBindings.PREFIX + 3, "32");
        data.put(VrBindings.PREFIX + 5, "83");
        m.importSecondary(prefs);
        assertEquals(-3, m.bindings().code(4));
        assertEquals('X', m.bindings().code(6));
        assertEquals('S', m.bindings().code(9));
        assertEquals(2, m.mask(true));
        assertEquals(32, m.mask(false));
        assertEquals("32", data.get(VrBindings.PREFIX + 3));
    }

    @Test public void duplicateBindingsReleaseOnceAndLocalModifiersStayLocal() {
        MotionProfile m = game(1);
        m.set(FIRST_BUTTON + 4, -6);
        m.set(FIRST_BUTTON + 2, 'W');
        assertEquals(48, m.mask(false));
        VrBindings routing = m.bindings();
        StringBuilder events = new StringBuilder();
        VrBindings.Sink sink = (key, down) -> events.append((char)key).append(down ? '+' : '-');
        assertEquals(3, routing.update(1 | 2 | 4 | 16 | 32, sink));
        assertEquals(0, routing.update(4 | 256, sink));
        assertEquals(0, routing.update(256, sink));
        assertEquals("W+", events.toString());
        routing.update(0, sink);
        routing.update(0, sink);
        assertEquals("W+W-", events.toString());
    }
}
