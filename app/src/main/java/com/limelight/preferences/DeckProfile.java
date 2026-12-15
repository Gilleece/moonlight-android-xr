package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;

import com.limelight.binding.input.VrKeyboard;

import static com.limelight.binding.video.XrShared.*;

/** A private, bounded set of virtual keys. Never interpret stored text as input. */
public final class DeckProfile {
    public static final int PAGES = 3, LABEL_MAX = 14, ICONS = 12;
    public static final String PUNCTUATION = ";=,-./`[\\]'";

    public static int punctuation(int i) { return VrKeyboard.punctuationKey(PUNCTUATION.charAt(i)); }

    public static boolean validKey(int key) {
        if (key == 0 || key == 8 || key == 9 || key == 13 || key == 27 || key == 32
                || key >= 33 && key <= 40 || key == 45 || key == 46
                || key >= 'A' && key <= 'Z' || key >= '0' && key <= '9'
                || key >= 112 && key <= 123) return true;
        for (int i = 0; i < PUNCTUATION.length(); i++) if (key == punctuation(i)) return true;
        return false;
    }

    public static final class Tile {
        public final String label;
        public final int icon, key, mods;
        public final boolean hold;

        public Tile(String label, int icon, int key, int mods, boolean hold) {
            if (label.length() > LABEL_MAX || icon < 0 || icon >= ICONS || !validKey(key)
                    || (mods & ~15) != 0 || (key | mods) == 0) throw new IllegalArgumentException();
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                if (!Character.isLetterOrDigit(c) && " -+、。！？".indexOf(c) < 0) throw new IllegalArgumentException();
            }
            this.label = label.trim();
            this.icon = icon;
            this.key = key;
            this.mods = mods;
            this.hold = hold;
        }
    }

    private final SharedPreferences store;
    private final String name;
    private final Tile[] tiles = new Tile[PAGES * DECK_SLOTS];
    private int page, mount;

    public static DeckProfile load(Context context, String host, int id) {
        return new DeckProfile(XrProfile.name(host, id) == null ? null : StreamProfile.store(context, host), id);
    }

    DeckProfile(SharedPreferences store, int id) {
        this.store = store;
        name = id + ".deck";
        Object raw = store == null ? null : store.getAll().get(name);
        if (raw == null) {
            defaults();
            return;
        }
        // Malformed layouts open empty, never with an unexpected replacement chord.
        if (!(raw instanceof String) || ((String)raw).length() > 1200) return;
        String[] fields = ((String)raw).split("\\|", -1);
        if (fields.length != tiles.length + 3 || !fields[0].equals("1")) return;
        try {
            int p = Integer.parseInt(fields[1]), m = Integer.parseInt(fields[2]);
            if (p < 0 || p >= PAGES || m < 0 || m > 2) return;
            page = p;
            mount = m;
        } catch (NumberFormatException bad) { return; }
        for (int i = 0; i < tiles.length; i++) {
            if (fields[i + 3].isEmpty()) continue;
            String[] item = fields[i + 3].split(",", -1);
            if (item.length != 5 || !(item[3].equals("0") || item[3].equals("1"))) continue;
            try {
                tiles[i] = new Tile(item[4], Integer.parseInt(item[0]), Integer.parseInt(item[1]),
                        Integer.parseInt(item[2]), item[3].equals("1"));
            } catch (IllegalArgumentException bad) { /* Leave the slot empty. */ }
        }
    }

    private void defaults() {
        int[] keys = {'C','V','Z','A','F','S',9,27,13, 36,38,35,37,32,39,33,40,34};
        int[] icons = {1,2,3,4,5,6,7,8,9, 10,0,10,0,11,0,0,0,0};
        for (int i = 0; i < keys.length; i++) {
            tiles[i] = new Tile("", icons[i], keys[i], i < 6 ? KB_MOD_CTRL : i == 6 ? KB_MOD_ALT : 0, false);
        }
    }

    public int page() { return page; }
    public int mount() { return mount; }
    public Tile tile(int slot) { return tiles[page * DECK_SLOTS + slot]; }

    public void select(int page, int mount) {
        if (page < 0 || page >= PAGES || mount < 0 || mount > 2) throw new IllegalArgumentException();
        this.page = page;
        this.mount = mount;
        save();
    }

    public void put(int slot, Tile tile) {
        if (slot < 0 || slot >= DECK_SLOTS) throw new IllegalArgumentException();
        tiles[page * DECK_SLOTS + slot] = tile;
        save();
    }

    public void reset() {
        java.util.Arrays.fill(tiles, null);
        defaults();
        page = mount = 0;
        if (store != null) store.edit().remove(name).apply();
    }

    private void save() {
        if (store == null) return;
        StringBuilder out = new StringBuilder("1|").append(page).append('|').append(mount);
        for (Tile tile : tiles) {
            out.append('|');
            if (tile != null) out.append(tile.icon).append(',').append(tile.key).append(',')
                    .append(tile.mods).append(',').append(tile.hold ? 1 : 0).append(',').append(tile.label);
        }
        store.edit().putString(name, out.toString()).apply();
    }
}
