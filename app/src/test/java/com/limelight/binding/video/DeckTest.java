package com.limelight.binding.video;

import com.limelight.binding.input.VrKeyboard;
import com.limelight.preferences.DeckProfile;
import com.limelight.preferences.DeckProfile.Tile;

import org.junit.Test;

import static com.limelight.binding.video.DeckEditor.*;
import static com.limelight.binding.video.XrShared.*;
import static com.limelight.nvstream.input.KeyboardPacket.KEY_DOWN;
import static org.junit.Assert.*;

public class DeckTest {
    private final DeckProfile profile = DeckProfile.load(null, null, 0);
    private final DeckEditor editor = new DeckEditor(profile, "qwerty");
    private final DeckInput input = new DeckInput();
    private final StringBuilder events = new StringBuilder();
    private final VrKeyboard kb = new VrKeyboard(new VrKeyboard.Sink() {
        @Override public void key(short vk, byte action, byte mods) {
            events.append(action == KEY_DOWN ? "+" : "-").append(vk).append('/').append(mods);
        }
        @Override public void text(String text) { fail(text); }
    }, true);
    private final DeckInput.Sink sink = new DeckInput.Sink() {
        @Override public void onVrBinding(int vk, boolean down) { kb.binding(vk, down); }
        @Override public void onVrModifiers(int mods) { kb.hold(mods); }
    };

    private void act(int... actions) {
        for (int action : actions) editor.act(action);
    }

    @Test public void holdUsesSingleKeyDownAndReverseReleaseAcrossSuspension() {
        Tile t = new Tile("", 3, 'A', 15, true);
        for (int i = 0; i < 150; i++) input.update(sink, t, null);
        kb.releaseAll(); // Game loses the window before another frame
        input.update(sink, null, null);
        kb.releaseAll();
        assertEquals("+162/2+164/6+91/14+16/15+65/15-65/15-16/14-91/6-164/2-162/0", events.toString());
    }

    @Test public void tapSendsVirtualKeyOnceAndModifierOnlyNeedsNoFakeKey() {
        input.update(sink, null, profile.tile(0));
        Tile t = new Tile("", 0, 0, KB_MOD_SHIFT, true);
        input.update(sink, t, null);
        input.update(sink, t, profile.tile(1));
        input.update(sink, null, t);
        input.update(sink, null, null);
        assertEquals("+162/2+67/2-67/2-162/0+16/1-16/0", events.toString());
    }

    @Test public void editingAndCancellingCannotChangeOtherButtons() {
        act(MOUNT+2, PAGE+2, SLOT+4, LABEL, CHARACTER+10, CHARACTER+11, BACK, KEY, VK+112,
                MOD, MOD+2, ICON+5, HOLD, SAVE);
        assertEquals(EDIT, editor.mode);
        Tile t = profile.tile(4);
        assertEquals("Qw", t.label);
        assertEquals(112, t.key);
        assertEquals(5, t.icon);
        assertEquals(3, t.mods);
        assertTrue(t.hold);
        act(SLOT+4, CLEAR, BACK, RESET, BACK);
        assertSame(t, profile.tile(4));
        act(SLOT+4, CLEAR, DONE);
        assertNull(profile.tile(4));
        act(PAGE, SLOT, CLEAR, MOD+3, SAVE);
        assertEquals(0, profile.tile(0).key);
        assertEquals(KB_MOD_WIN, profile.tile(0).mods);
        act(RESET, CONFIRM);
        assertEquals('C', profile.tile(0).key);
        assertEquals(0, profile.mount());
    }

    @Test public void fallbackAndInterruptedDraftDoNotOverwritePreference() {
        act(MOUNT+1);
        assertEquals(1, editor.mount());
        act(DECK_FALLBACK, PAGE+1);
        assertEquals(0, editor.mount());
        assertEquals(1, profile.mount());
        act(EDIT, SLOT, CLEAR, KEY, VK+123, 0);
        assertEquals(PLAY, editor.mode);
        assertEquals(1, editor.mount());
        assertEquals(36, profile.tile(0).key);
    }

    @Test public void kanaStartsOnFirstRowAndKeepsTheSelectedPage() {
        DeckEditor e = new DeckEditor(profile, "ja");
        e.act(PAGE + 2);
        e.act(SLOT);
        e.act(LABEL);
        e.act(CHARACTER + 10);
        e.act(SHIFT);
        e.act(CHARACTER + 10);
        e.act(CHARACTER + 11);
        assertEquals("あはひ", e.label);
        e.act(BACK);
        e.act(KEY);
        e.act(VK + DeckProfile.punctuation(3));
        e.act(SAVE);
        assertEquals(189, profile.tile(0).key);
        assertEquals("あはひ", profile.tile(0).label);
    }

    @Test public void everyLocalKeyboardCharacterCanBeSaved() {
        for (String layout : new String[]{"qwerty", "azerty", "qwertz", "ja", "ko", "ru", "uk"}) {
            DeckEditor e = new DeckEditor(profile, layout);
            e.act(EDIT);
            e.act(SLOT);
            e.act(LABEL);
            for (int j = 0; j < 2; j++) {
                e.upper = j == 1;
                String chars = e.letters();
                assertTrue(chars.length() <= 50);
                for (int i = 0; i < chars.length(); i++) {
                    e.upper = j == 1;
                    e.act(CLEAR);
                    e.act(CHARACTER+i);
                    new Tile(e.label, 0, 13, 0, false);
                }
            }
        }
    }
}
