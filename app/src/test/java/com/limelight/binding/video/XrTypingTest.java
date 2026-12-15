package com.limelight.binding.video;

import org.junit.Test;
import static org.junit.Assert.*;

public class XrTypingTest {
    private final StringBuilder text = new StringBuilder();
    private final XrTyping typing = new XrTyping();
    private final XrTyping.Sink sink = (code, mods) -> text.append((char)code);

    @Test public void allKeysFitTheSharedGeometry() {
        for (String layout : new String[]{"qwerty","qwertz","azerty","ru","uk","ja","ko"}) {
            for (boolean upper : new boolean[]{true, false}) {
                String letters = KeyboardLayout.letters(layout, upper);
                assertTrue(layout, letters.length() >= 26 && letters.length() <= 36);
                if (layout.startsWith("qw") || layout.equals("azerty")) {
                    for (char c = 'a'; c <= 'z'; c++) {
                        assertTrue(layout, letters.indexOf(upper ? Character.toUpperCase(c) : c) >= 0);
                    }
                }
                for (char ch : letters.toCharArray()) assertTrue(KeyboardLayout.variants(ch).length() <= 10);
            }
        }
        assertTrue(KeyboardLayout.letters("uk", false).contains("ґ"));
        assertTrue(KeyboardLayout.letters("ru", true).contains("Ё"));
        assertTrue(KeyboardLayout.variants('は').contains("パ"));
    }

    @Test public void aHoldOffersAccentsWithoutSendingTheBaseLetter() {
        typing.press(sink, 'e', 0, 12, 1, 0);
        typing.tick(sink, 2, 0, 500000000);
        assertEquals('e', typing.accent());
        assertEquals(0, text.length());
        typing.press(sink, '2', 0, 1, 1, 600000000);
        assertEquals("é", text.toString());
    }

    @Test public void sameFrameKeysKeepTheirOrderAndFocusLossCancelsAPendingKey() {
        typing.press(sink, 'a', 0, 19, 0, 1);
        typing.press(sink, 'e', 0, 12, 1, 1);
        typing.tick(sink, 0, 0, 2);
        typing.press(sink, 'e', 0, 12, 1, 3);
        typing.reset();
        typing.tick(sink, 0, 0, 4);
        assertEquals("ae", text.toString());
    }

    @Test public void composeSyllablesResyllabifyAndUndo() {
        for (char ch : "ㅎㅏㄴㄱㅜㄱㅇㅓ ㄱㅏㄴㅏ ㄱㅘㄴ".toCharArray()) {
            typing.press(sink, ch, 0, 12, 0, 0);
        }
        typing.press(sink, 8, 0, 12, 0, 1);
        typing.tick(sink, 0, 0, 1600000000L);
        assertEquals("한국어 가나 과", text.toString());
    }
}
