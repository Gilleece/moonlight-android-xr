package com.limelight.preferences;

import android.content.SharedPreferences;
import com.limelight.preferences.DeckProfile.Tile;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static com.limelight.binding.video.XrShared.*;
import static org.junit.Assert.*;

public class DeckProfileTest {
    private final Map<String, Object> data = new HashMap<>();
    private final SharedPreferences prefs = (SharedPreferences) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class[]{SharedPreferences.class, SharedPreferences.Editor.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getAll": return data;
                    case "putString":
                        if (args[1] == null) data.remove(args[0]);
                        else data.put((String)args[0], args[1]);
                        return proxy;
                    case "remove": data.remove(args[0]); return proxy;
                    case "edit": return proxy;
                    case "apply": return null;
                    default: throw new AssertionError(method);
                }
            });

    @Test public void layoutsSurviveProfileChangesAndResetIndependently() {
        DeckProfile p = new DeckProfile(prefs, 77);
        assertTrue(data.isEmpty());
        data.put("77.motion", "unchanged");
        p.put(0, null);
        p.select(2, 1);
        p.put(8, new Tile("Привіт 9", 11, 123, 15, true));
        new StreamProfile().save(prefs, 77, "Test");
        DeckProfile loaded = new DeckProfile(prefs, 77);
        assertEquals(2, loaded.page());
        assertEquals(1, loaded.mount());
        Tile t = loaded.tile(8);
        assertEquals("Привіт 9", t.label);
        assertEquals(11, t.icon);
        assertEquals(123, t.key);
        assertEquals(15, t.mods);
        assertTrue(t.hold);
        loaded.select(0, 2);
        assertNull(loaded.tile(0));
        DeckProfile second = new DeckProfile(prefs, 7);
        assertEquals('C', second.tile(0).key);
        second.select(1, 2);
        loaded.reset();
        assertFalse(data.containsKey("77.deck"));
        assertTrue(data.containsKey("7.deck"));
        assertEquals("unchanged", data.get("77.motion"));
        assertEquals(0, loaded.page());
        assertEquals(0, loaded.mount());
    }

    @Test public void malformedDataNeverInstallsAnUnexpectedShortcut() {
        DeckProfile p = new DeckProfile(prefs, 1);
        p.select(0, 1);
        String original = (String)data.get("1.deck");
        for (Object bad : new Object[]{77, "", "1|0|0", original + original + original + original + original,
                original.replace("1|0|1|", "1|0|-1|"), original.replace("1|0|1|", "1|3|1|"),
                original.replace("1,67,2,0,", "1,-1,2,0,"),
                original.replace("1,67,2,0,", "12,67,2,0,"),
                original.replace("1,67,2,0,", "1,67,16,0,"),
                original.replace("1,67,2,0,", "1,67,2,1,\n")}) {
            data.put("1.deck", bad);
            assertNull(new DeckProfile(prefs, 1).tile(0));
        }
        DeckProfile invalid = DeckProfile.load(null, "../", 0);
        invalid.select(1, 1);
        assertEquals(0, DeckProfile.load(null, "../", 0).page());
    }

    @Test public void allValidShortcutsRoundTripAndModifiersAreSeparate() {
        DeckProfile p = new DeckProfile(prefs, 1);
        for (int key : new int[]{-3, 16, 17, 18, 91, 162, 164, 256, KB_CODE_VK + 9})
            assertFalse(DeckProfile.validKey(key));
        for (int key = 0; key < 256; key++) {
            if (!DeckProfile.validKey(key)) continue;
            for (int mods = key == 0 ? 1 : 0; mods <= 15; mods++) {
                p.put(7, new Tile("12345678901234", 7, key, mods, true));
                Tile tile = new DeckProfile(prefs, 1).tile(7);
                assertEquals(key, tile.key);
                assertEquals(mods, tile.mods);
            }
        }
    }
}
