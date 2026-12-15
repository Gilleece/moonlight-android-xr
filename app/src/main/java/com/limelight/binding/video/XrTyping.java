package com.limelight.binding.video;

/** Frame-thread text composition. The host never sees a speculative character
 * followed by a backspace when a held key opens the accent row. */
final class XrTyping {
    interface Sink { void onVrKey(int code, int mods); }
    private static final long HOLD_NS = 450_000_000L;
    private final Hangul hangul = new Hangul();
    private int pending, hand, accent;
    private long since;

    int accent() { return accent; }

    void reset() {
        pending = accent = 0;
        hangul.clear();
    }

    void tick(Sink sink, int held, int mods, long now) {
        if (pending != 0) {
            if (mods != 0 || (held & (1 << hand)) == 0) {
                sink.onVrKey(pending, 0);
                pending = 0;
            } else if (now - since >= HOLD_NS) {
                accent = pending;
                pending = 0;
            }
        }
        if (mods != 0) accent = 0;
        if (hangul.size != 0 && (mods != 0 || now - since >= 1_500_000_000L)) {
            hangul.commit(sink);
        }
    }

    void press(Sink sink, int code, int mods, int index, int source, long now) {
        if (code < 0) return;
        if (pending != 0) {
            sink.onVrKey(pending, 0);
            pending = 0;
        }
        if (accent != 0) {
            String row = KeyboardLayout.variants(accent);
            accent = 0;
            if (index >= 0 && index < 10) {
                if (index < row.length()) sink.onVrKey(row.charAt(index), 0);
                return;
            }
            if (code == 8) return;
        }
        since = now;
        if (mods == 0 && code >= 0x3131 && code <= 0x3163) {
            hangul.add(sink, (char)code);
            return;
        }
        if (code == 8 && mods == 0 && hangul.size > 0) {
            hangul.size--;
            return;
        }
        hangul.commit(sink);
        if (mods == 0 && code < 65536 && !KeyboardLayout.variants(code).isEmpty()) {
            pending = code;
            hand = source;
        } else {
            sink.onVrKey(code, mods);
        }
    }

    // A syllable consists of an initial, a vowel and an optional final.
    // Keep individual keystrokes so Backspace can undo a compound vowel.
    private static final class Hangul {
        private static final String FIRST = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
        private static final String VOWEL = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ";
        private static final String LAST = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";
        private static final String PAIRS = "ㅗㅏㅘㅗㅐㅙㅗㅣㅚㅜㅓㅝㅜㅔㅞㅜㅣㅟㅡㅣㅢ"
                + "ㄱㅅㄳㄴㅈㄵㄴㅎㄶㄹㄱㄺㄹㅁㄻㄹㅂㄼㄹㅅㄽㄹㅌㄾㄹㅍㄿㄹㅎㅀㅂㅅㅄ";
        private final char[] keys = new char[6];
        private int size;

        void clear() { size = 0; }

        private char pair(char a, char b) {
            for (int i = 0; i < PAIRS.length(); i += 3) {
                if (a == PAIRS.charAt(i) && b == PAIRS.charAt(i + 1)) return PAIRS.charAt(i + 2);
            }
            return 0;
        }

        private int syllable(int length) {
            if (length == 1) return keys[0];
            int first = FIRST.indexOf(keys[0]), vowel = VOWEL.indexOf(keys[1]);
            if (first < 0 || vowel < 0) return -1;
            int at = 2;
            if (at < length && VOWEL.indexOf(keys[at]) >= 0) {
                vowel = VOWEL.indexOf(pair(keys[1], keys[at++]));
                if (vowel < 0) return -1;
            }
            int tail = 0;
            if (at < length) {
                char last = keys[at++];
                if (at < length) last = pair(last, keys[at++]);
                tail = LAST.indexOf(last);
            }
            if (at != length || tail < 0) return -1;
            return 0xac00 + (first * 21 + vowel) * 28 + tail;
        }

        void commit(Sink sink) {
            if (size > 0) sink.onVrKey(syllable(size), 0);
            clear();
        }

        void add(Sink sink, char c) {
            keys[size++] = c;
            if (syllable(size) >= 0) return;
            size--;
            if (size >= 3 && VOWEL.indexOf(c) >= 0 && FIRST.indexOf(keys[size - 1]) >= 0) {
                char next = keys[--size];
                commit(sink);
                keys[size++] = next;
            } else {
                commit(sink);
            }
            keys[size++] = c;
        }
    }
}
