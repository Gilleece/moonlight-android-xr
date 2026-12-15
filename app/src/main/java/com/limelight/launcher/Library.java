package com.limelight.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import com.limelight.AppView;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.PairingManager.PairState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The host owns the catalogue. Keep only IDs locally, scoped by its UUID. */
public final class Library {
    public enum Tab { ALL, RECENT, FAVOURITES }
    private static final int HISTORY = 20;
    private final SharedPreferences store;
    private final Set<String> hidden;
    private final Set<String> favourites;
    private final List<Integer> recent;

    static boolean valid(String uuid) {
        return uuid != null && uuid.matches("[a-zA-Z0-9_-]{1,128}");
    }

    private static SharedPreferences data(Context context, String uuid) {
        return context.getSharedPreferences("xr_library_" + uuid, Context.MODE_PRIVATE);
    }

    public static void remove(Context context, String uuid) {
        if (valid(uuid)) data(context, uuid).edit().clear().apply();
    }

    public static void record(Context context, String uuid, int id) {
        if (!valid(uuid) || id == 0) return;
        SharedPreferences prefs = data(context, uuid);
        StringBuilder text = new StringBuilder();
        for (int entry : history(prefs.getString("recent", ""), id)) text.append(entry).append(',');
        prefs.edit().putString("recent", text.toString()).apply();
    }

    static List<Integer> history(String saved, int newest) {
        List<Integer> result = new ArrayList<>();
        if (newest != 0) result.add(newest);
        for (String item : saved.split(",")) {
            if (result.size() == HISTORY) break;
            try {
                int id = Integer.parseInt(item);
                if (id != 0 && !result.contains(id)) result.add(id);
            } catch (NumberFormatException ignored) {}
        }
        return result;
    }

    public Library(Context context, String uuid) {
        store = data(context, uuid);
        hidden = context.getSharedPreferences(AppView.HIDDEN_APPS_PREF_FILENAME, Context.MODE_PRIVATE)
                .getStringSet(uuid, Collections.emptySet());
        favourites = new HashSet<>(store.getStringSet("stars", Collections.emptySet()));
        recent = history(store.getString("recent", ""), 0);
    }

    public boolean starred(int id) {
        return favourites.contains(String.valueOf(id));
    }

    public void toggle(int id) {
        String key = String.valueOf(id);
        if (!favourites.remove(key)) favourites.add(key);
        store.edit().putStringSet("stars", new HashSet<>(favourites)).apply();
    }

    public List<NvApp> games(List<NvApp> apps, Tab tab, boolean showHidden) {
        return filter(apps, tab, showHidden ? Collections.emptySet() : hidden, favourites, recent);
    }

    static List<NvApp> filter(List<NvApp> apps, Tab tab, Set<String> hidden,
                              Set<String> favourites, List<Integer> recent) {
        List<NvApp> result = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (NvApp app : apps) {
            int id = app.getAppId();
            String key = String.valueOf(id);
            if (!app.isInitialized() || id == 0 || app.getAppName() == null || app.getAppName().trim().isEmpty()
                    || hidden.contains(key) || !seen.add(id)) continue;
            if (tab == Tab.RECENT && !recent.contains(id)) continue;
            if (tab == Tab.FAVOURITES && !favourites.contains(key)) continue;
            result.add(app);
        }
        Collections.sort(result, (a, b) -> tab == Tab.RECENT
                ? Integer.compare(recent.indexOf(a.getAppId()), recent.indexOf(b.getAppId()))
                : a.getAppName().compareToIgnoreCase(b.getAppName()));
        return result;
    }

    public static NvApp steam(List<NvApp> apps) {
        for (NvApp app : apps) {
            String title = app.getAppName().trim();
            if ("Steam Big Picture".equalsIgnoreCase(title) || "Steam Big Picture Mode".equalsIgnoreCase(title)
                    || "Steam (Big Picture)".equalsIgnoreCase(title)) return app;
        }
        return null;
    }

    public static boolean online(ComputerDetails pc) {
        return pc != null && pc.state == ComputerDetails.State.ONLINE && pc.activeAddress != null
                && pc.pairState == PairState.PAIRED && pc.serverCert != null;
    }

    public static boolean canWake(ComputerDetails pc) {
        return pc.state == ComputerDetails.State.OFFLINE && pc.serverCert != null
                && pc.macAddress != null && pc.macAddress.matches("(?i)[0-9a-f][02468ace](:[0-9a-f]{2}){5}")
                && !pc.macAddress.equals("00:00:00:00:00:00")
                && (pc.localAddress != null || pc.manualAddress != null
                || pc.remoteAddress != null || pc.ipv6Address != null);
    }
}
