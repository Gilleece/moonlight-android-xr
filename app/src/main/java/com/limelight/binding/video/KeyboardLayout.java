package com.limelight.binding.video;

/** A ten-key number row, then 10, 9 and 7 letter keys. Extra letters use
 * the top row. The symbols sheet always retains the complete number row. */
final class KeyboardLayout {
    private KeyboardLayout() {}

    static String letters(String layout, boolean upper) {
        String keys;
        switch (layout) {
            case "azerty": keys = "azertyuiopqsdfghjklmwxcvbn"; break;
            case "qwertz": keys = "qwertzuiopasdfghjklyxcvbnm"; break;
            case "ru": keys = "йцукенгшщзфывапролдячсмитьхъэжбюё"; break;
            case "uk": keys = "йцукенгшщзфівапролдячсмитьхїєжбюґ"; break;
            case "ko": return upper ? "ㅃㅉㄸㄲㅆㅛㅕㅑㅒㅖㅁㄴㅇㄹㅎㅗㅓㅏㅣㅋㅌㅊㅍㅠㅜㅡ"
                                    : "ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔㅁㄴㅇㄹㅎㅗㅓㅏㅣㅋㅌㅊㅍㅠㅜㅡ";
            case "ja": return upper ? "はひふへほまみむめもやゆよらりるれろわをんっゃゅょーぁぃぅぇぉ、。！？"
                                    : "あいうえおかきくけこさしすせそたちつてとなにぬねのー、。！？";
            default: keys = "qwertyuiopasdfghjklzxcvbnm";
        }
        return upper ? keys.toUpperCase(java.util.Locale.ROOT) : keys;
    }

    static String variants(int key) {
        char letter = (char) key;
        if (letter >= 'ぁ' && letter <= 'ん') {
            String plain = "かきくけこさしすせそたちつてとはひふへほう";
            String voiced = "がぎぐげござじずぜぞだぢづでどばびぶべぼゔ";
            int index = plain.indexOf(letter);
            StringBuilder choices = new StringBuilder().append(letter);
            if (index >= 0) choices.append(voiced.charAt(index));
            if (index >= 15 && index < 20) choices.append("ぱぴぷぺぽ".charAt(index - 15));
            int length = choices.length();
            for (int i = 0; i < length; i++) choices.append((char)(choices.charAt(i) + 0x60));
            return choices.toString();
        }
        String accents;
        switch (Character.toLowerCase(letter)) {
            case 'a': accents = "aáàâäãåæąă"; break;
            case 'c': accents = "cçćč"; break;
            case 'd': accents = "dďđð"; break;
            case 'e': accents = "eéèêëęěē"; break;
            case 'g': accents = "gğ"; break;
            case 'i': accents = "iíìîïıī"; break;
            case 'l': accents = "lłľ"; break;
            case 'n': accents = "nñńň"; break;
            case 'o': accents = "oóòôöõøœő"; break;
            case 'r': accents = "rřŕ"; break;
            case 's': accents = "sßśšşș"; break;
            case 't': accents = "tťţțþ"; break;
            case 'u': accents = "uúùûüůűū"; break;
            case 'y': accents = "yýÿ"; break;
            case 'z': accents = "zźżž"; break;
            default: return "";
        }
        return Character.isUpperCase(letter)
                ? accents.replace('ß','ẞ').toUpperCase(java.util.Locale.ROOT) : accents;
    }
}
