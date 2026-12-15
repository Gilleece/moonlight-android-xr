package com.limelight.binding.video;

import static com.limelight.ui.MoonColors.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;

import com.limelight.R;
import com.limelight.binding.input.VrBindings;
import com.limelight.preferences.DeckProfile;
import com.limelight.preferences.DeckProfile.Tile;

import java.nio.ByteBuffer;

import static com.limelight.binding.video.DeckEditor.*;
import static com.limelight.binding.video.XrShared.*;

/** One bottom-up settings texture, with its own matching control rectangles. */
final class DeckPanel {
    private static final String[] MOD_NAMES = {"Ctrl", "Alt", "Shift", "Win"};
    private static final int[] NAMES = {R.string.deck_copy, R.string.deck_paste, R.string.deck_undo,
            R.string.deck_all, R.string.deck_find, R.string.xrl_save};
    private final Context context;
    private final DeckEditor edit;
    private final DeckProfile profile;
    private final Bitmap bitmap = Bitmap.createBitmap(COG_TEX_W, COG_TEX_H, Bitmap.Config.ARGB_8888);
    private final Canvas c = new Canvas(bitmap);
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    final ByteBuffer pixels = ByteBuffer.allocateDirect(COG_TEX_W * COG_TEX_H * 4);
    final int[] rects = new int[DECK_STRIDE * DECK_TARGETS];
    final Tile[] live = new Tile[DECK_SLOTS];
    int count, holdMask, mount;

    DeckPanel(Context context, DeckProfile profile, String layout) {
        this.context = context;
        this.profile = profile;
        edit = new DeckEditor(profile, layout);
        c.translate(0, COG_TEX_H);
        c.scale(1, -1);
    }

    void act(int action) { edit.act(action); }
    private String word(int id) { return context.getString(id); }

    private void text(String s, float x, float y, float width, float size, int color) {
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(Paint.Align.CENTER);
        p.setFakeBoldText(size >= 24);
        float length = p.measureText(s);
        if (length > width) p.setTextSize(size * width / length);
        c.drawText(s, x, y - (p.ascent() + p.descent()) * .5f, p);
    }

    private void box(int id, int x, int y, int w, int h, int color) {
        p.setColor(color);
        c.drawRoundRect(x, y, x + w, y + h, 14, 14, p);
        if (id == 0) return;
        int i = count++ * DECK_STRIDE;
        rects[i] = x;
        rects[i + 1] = y;
        rects[i + 2] = w;
        rects[i + 3] = h;
        rects[i + 4] = id;
    }

    private void button(int id, int x, int y, int w, int h, String label, boolean selected) {
        box(id, x, y, w, h, selected ? ACTIVE : TILE);
        text(label, x + w / 2f, y + h / 2f, w - 16, 24, id == 0 ? MUTED : WHITE);
    }

    // Draw the symbols here so they stay monochrome on every system font.
    private void icon(int id, int x, int y, int color) {
        c.save();
        c.translate(x, y);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(3);
        switch (id) {
            case 0: c.drawRoundRect(-16,-12,16,12,5,5,p); c.drawLine(-6,5,6,5,p); break;
            case 1: c.drawRoundRect(-7,-7,14,16,3,3,p); line(-12,7,-14,7,-14,-15,6,-15,6,-12); break;
            case 2: line(-9,-12,-13,-12,-13,16,13,16,13,-12,9,-12);
                c.drawRoundRect(-6,-16,6,-8,2,2,p); c.drawLine(-6,2,6,2,p); c.drawLine(-6,9,3,9,p); break;
            case 3: line(-6,-15,-15,-6,-6,3); c.drawLine(-14,-6,3,-6,p);
                c.drawArc(-8,-6,14,16,-90,180,false,p); break;
            case 4: c.drawRoundRect(-15,-15,15,15,4,4,p); line(-8,0,-2,6,9,-6); break;
            case 5: c.drawCircle(-3,-3,11,p); c.drawLine(5,5,15,15,p); break;
            case 6: line(-14,-14,8,-14,14,-8,14,14,-14,14,-14,-14);
                line(-7,-13,-7,-4,5,-4,5,-13); line(-7,14,-7,4,7,4,7,14); break;
            case 7: line(-15,-7,14,-7,7,-14); line(15,7,-14,7,-7,14); break;
            case 8: line(-6,-6,-15,3,-6,12); line(-14,3,13,3,13,-11); break;
            case 9: line(-13,0,-4,10,14,-11); break;
            case 10: line(-16,-1,0,-15,16,-1); line(-12,-3,-12,14,12,14,12,-3); break;
            case 11: line(-9,-14,14,0,-9,14,-9,-14); break;
        }
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }

    private void line(int... points) {
        for (int i = 2; i < points.length; i += 2)
            c.drawLine(points[i-2], points[i-1], points[i], points[i+1], p);
    }

    private String keyName(int key) {
        switch (key) {
            case 0: return "—";
            case 8: return "⌫";
            case 33: return "PgUp";
            case 34: return "PgDn";
            case 35: return "End";
            case 36: return "Home";
            case 45: return "Ins";
            case 46: return "Del";
            default:
                for (int i = 0; i < DeckProfile.PUNCTUATION.length(); i++)
                    if (DeckProfile.punctuation(i) == key) return DeckProfile.PUNCTUATION.substring(i, i + 1);
                return VrBindings.label(context, key);
        }
    }

    private String chord(int key, int mods) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < MODS.length; i++) {
            if ((mods & MODS[i]) != 0) {
                if (s.length() > 0) s.append('+');
                s.append(MOD_NAMES[i]);
            }
        }
        if (key == 0 && mods != 0) return s.toString();
        if (mods != 0) s.append('+');
        return s.append(keyName(key)).toString();
    }

    private void home() {
        boolean editing = edit.mode == EDIT;
        text(word(R.string.deck_title), 115, 51, 186, 30, LAVENDER);
        for (int i = 0; i < DeckProfile.PAGES; i++)
            button(PAGE + i, 222 + 84*i, 19, 76, 64, "" + (i+1), i == profile.page());
        button(EDIT, 490, 19, 182, 64, word(editing ? R.string.deck_done : R.string.deck_edit), editing);
        button(DECK_CLOSE, 680, 19, 68, 64, "×", false);
        for (int i = 0; i < DECK_SLOTS; i++) {
            int x = 20 + 246 * (i % 3), y = 99 + 146 * (i / 3);
            Tile t = profile.tile(i);
            int id = editing || t == null ? SLOT + i : i + 1;
            box(id, x, y, 236, 136, t == null ? 0xff171a30 : TILE);
            if (t == null) {
                text("+", x+118, y+68, 180, 42, MUTED);
                continue;
            }
            if (!editing) {
                live[i] = t;
                if (t.hold) holdMask |= 1 << id;
            }
            int color = t.hold ? GOLD : LAVENDER;
            icon(t.icon, x+118, y+30, color);
            String chord = chord(t.key, t.mods);
            String name = t.label;
            int title = "CVZAFS".indexOf(t.key);
            if (name.isEmpty() && t.mods == KB_MOD_CTRL && title >= 0) name = word(NAMES[title]);
            text(name.isEmpty() ? chord : name, x+118, y+76, 212, 30, WHITE);
            String detail = name.isEmpty() ? "" : chord;
            if (t.hold || name.isEmpty()) detail += (detail.isEmpty() ? "" : " · ") + word(t.hold ? R.string.deck_hold : R.string.deck_tap);
            text(detail, x+118, y+111, 212, 21, t.hold ? GOLD : MUTED);
        }
        if (editing) {
            text(word(R.string.deck_hint), 248, 582, 438, 23, GOLD);
            button(RESET, 482, 549, 266, 68, word(R.string.deck_reset), false);
        } else {
            button(MOUNT, 20, 549, 236, 68, word(R.string.deck_float), mount == 0);
            for (int i = 1; i <= 2; i++) button(MOUNT+i, 20+246*i, 549, 236, 68,
                    (i == 1 ? "L  ·  " : "R  ·  ") + word(R.string.deck_wrist), mount == i);
        }
    }

    private void editor() {
        text(word(R.string.deck_edit) + "   " + (profile.page()+1) + " · " + (edit.slot+1), 158, 53, 260, 28, LAVENDER);
        text(chord(edit.key, edit.mods), 523, 53, 432, 30, WHITE);
        button(LABEL, 20, 103, 424, 80, word(R.string.deck_label) + "   " + edit.label, false);
        button(KEY, 454, 103, 294, 80, word(R.string.deck_key) + "   " + keyName(edit.key), false);
        for (int i = 0; i < MODS.length; i++)
            button(MOD+i, 20+184*i, 199, 176, 70, MOD_NAMES[i], (edit.mods & MODS[i]) != 0);
        for (int i = 0; i < DeckProfile.ICONS; i++) {
            int x = 20 + (i%6)*123, y = 285 + (i/6)*76;
            box(ICON+i, x, y, 113, 68, edit.icon == i ? ACTIVE : TILE);
            icon(i, x+56, y+34, edit.icon == i ? WHITE : LAVENDER);
        }
        button(TAP, 20, 445, 358, 70, word(R.string.deck_tap), !edit.hold);
        button(HOLD, 390, 445, 358, 70, word(R.string.deck_hold), edit.hold);
        button(BACK, 20, 545, 236, 72, word(R.string.applist_menu_cancel), false);
        button(CLEAR, 266, 545, 236, 72, word(R.string.deck_clear), false);
        boolean empty = (edit.key | edit.mods) == 0;
        button(empty ? DONE : SAVE, 512, 545, 236, 72, word(empty ? R.string.deck_remove : R.string.xrl_save), true);
    }

    private void picker() {
        keyRow(0, '1','2','3','4','5','6','7','8','9','0');
        keyRow(1, 'Q','W','E','R','T','Y','U','I','O','P');
        keyRow(2, 'A','S','D','F','G','H','J','K','L',8);
        keyRow(3, 'Z','X','C','V','B','N','M',9,13,32);
        keyRow(4, 27,45,46,36,35,33,34);
        keyRow(5, 37,38,40,39);
        keyRow(6, 112,113,114,115,116,117,118,119,120,121,122,123);
        int[] punctuation = new int[DeckProfile.PUNCTUATION.length()];
        for (int i = 0; i < punctuation.length; i++) punctuation[i] = DeckProfile.punctuation(i);
        keyRow(7, punctuation);
        button(BACK, 20, 549, 354, 68, word(R.string.applist_menu_cancel), false);
        button(VK, 386, 549, 362, 68, word(R.string.deck_key) + "   —", edit.key == 0);
    }

    private void keyRow(int row, int... keys) {
        for (int i = 0; i < keys.length; i++) {
            int x = 740 * i / keys.length, right = 740 * (i+1) / keys.length;
            button(VK + keys[i], 17 + x, 15 + row * 66, right - x - 6, 60,
                    keyName(keys[i]), edit.key == keys[i]);
        }
    }

    private void label() {
        text(edit.label + "│", 315, 52, 570, 32, LAVENDER);
        text(edit.label.length() + " / " + DeckProfile.LABEL_MAX, 674, 52, 134, 22, MUTED);
        String keys = edit.letters();
        // Keep the familiar 10 / 9 / 7 letter rows on Latin layouts.
        boolean latin = keys.length() == 38;
        for (int i = 0; i < keys.length(); i++) {
            int cell = latin && i >= 29 ? i + 1 : i;
            int x = 17 + (cell % 10) * 74 + (latin && cell >= 20 ? 37 : 0);
            button(CHARACTER + i, x, 102 + (cell / 10) * (latin ? 88 : 71),
                    68, latin ? 78 : 64, keys.substring(i, i+1), false);
        }
        button(SHIFT, 20, 464, 144, 66, edit.kana() ? "あ / は" : "Shift", edit.upper);
        button(CHARACTER + keys.length(), 174, 464, 420, 66, word(R.string.vr_key_space), false);
        button(DELETE, 604, 464, 144, 66, "⌫", false);
        button(CLEAR, 20, 549, 354, 68, word(R.string.deck_clear), false);
        button(BACK, 386, 549, 362, 68, word(R.string.deck_done), true);
    }

    void draw() {
        count = holdMask = 0;
        mount = edit.mount();
        java.util.Arrays.fill(live, null);
        bitmap.eraseColor(0);
        box(0, 0, 0, COG_TEX_W, COG_TEX_H, 0xfa101225);
        switch (edit.mode) {
            case BUTTON: editor(); break;
            case KEY: picker(); break;
            case LABEL: label(); break;
            case RESET:
                text(word(R.string.deck_reset), 384, 218, 680, 34, WHITE);
                text(word(R.string.diag_confirm), 384, 290, 680, 25, GOLD);
                button(BACK, 56, 382, 318, 88, word(R.string.applist_menu_cancel), false);
                button(CONFIRM, 394, 382, 318, 88, word(R.string.vr_panel_reset), true);
                break;
            default: home();
        }
        pixels.clear();
        bitmap.copyPixelsToBuffer(pixels);
        pixels.rewind();
    }
}
