package com.limelight.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import static com.limelight.R.string.*;

/** One edition for the Android library, independent of APK rebuilds. */
public final class WhatsNew {
    static final String EDITION = "0.5";
    static final int CLOSED = -2, INDEX = -1;

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("release_guides", Context.MODE_PRIVATE);
    }

    public static boolean unread(Context context) {
        return !preferences(context).getBoolean(EDITION, false);
    }

    public static void acknowledge(Context context) {
        if (unread(context)) preferences(context).edit().putBoolean(EDITION, true).apply();
    }

    public static String title(Context context) {
        return context.getString(news_title) + "  ·  " + EDITION;
    }

    enum Topic {
        LIBRARY(news_library), PROFILE(profile_title), DESKTOP(xr_desktop),
        CALIBRATION(cal_title), AIM(motion_mode), PAD(pad_title),
        DECK(deck_title), DIAGNOSTICS(diag_title), RECOVERY(recovery_auto),
        USB(usb_title), COMFORT(vr_panel_comfort), DEPTH(title_vr_depth_source);

        final int title;
        Topic(int title) { this.title = title; }
    }

    static final Topic[] TOPICS = Topic.values();

    static int restore(int saved) {
        return saved >= INDEX && saved < TOPICS.length ? saved : CLOSED;
    }

    static int next(int page) {
        return page >= 0 && page < TOPICS.length - 1 ? page + 1 : CLOSED;
    }

    static int back(int page) {
        return page >= 0 ? INDEX : CLOSED;
    }

    static final class Step {
        final String path, body;

        Step(String path, String body) {
            this.path = path;
            this.body = body;
        }
    }

    interface Labels {
        String get(int id);
    }

    private final Labels labels;

    WhatsNew(Labels labels) {
        this.labels = labels;
    }

    private String text(int id) {
        return labels.get(id);
    }

    private String path(int... labels) {
        StringBuilder result = new StringBuilder();
        for (int label : labels) {
            if (result.length() > 0) result.append("  →  ");
            result.append(text(label));
        }
        return result.toString();
    }

    // Use the actual menu labels, including the device's language and fallback strings.
    Step[] steps(Topic topic) {
        String android = "Android  ·  ";
        String xr = "XR  ·  ";
        String play = text(news_cog) + "  →  ";
        String vr = android + "⚙  →  " + path(category_vr_settings) + "  →  ";
        switch (topic) {
            case LIBRARY:
                return new Step[]{
                        new Step(android + path(news_pcs, xrl_all), text(news_pair)),
                        new Step(text(xrl_recent) + "  ·  ☆  →  " + text(xrl_favs), text(xrl_star) + "\n" + text(profile_hint))};
            case PROFILE:
                return new Step[]{
                        new Step(android + "⚙  →  " + path(profile_templates, xrl_save),
                                text(profile_hint) + " " + text(news_override)),
                        new Step(android + path(news_game, profile_title, xr_game_profile), text(news_snapshot))};
            case DESKTOP:
                return new Step[]{
                        new Step(play + path(xr_desktop, xr_work) + "  /  " + text(xr_gaming),
                                text(news_split) + "\n" + android + path(xrl_settings, xr_desktop)),
                        new Step(path(xr_desktop, xr_edit) + "  →  1 / 2 / 3",
                                text(xr_room) + " " + text(xr_packed) + " " + text(xr_autosave))};
            case CALIBRATION:
                return new Step[]{
                        new Step(android + path(news_pc, cal_title), text(news_test) + " " + text(cal_desktop)),
                        new Step(path(cal_start, cal_apply), text(cal_guide))};
            case AIM:
                return new Step[]{
                        new Step(play + path(vr_panel_tab_display, vr_panel_controllers, motion_mode),
                                text(news_aim) + " " + text(motion_hint)),
                        new Step(android + path(news_game, profile_title, motion_mode),
                                path(profile_input, motion_mode))};
            case PAD:
                return new Step[]{
                        new Step(android + path(news_game, profile_title, pad_title),
                                text(news_pad)),
                        new Step(path(profile_input, vr_toast_gamepad_mode),
                                text(news_switch) + "\n" + text(vr_gamepad_toggle_menu_grip))};
            case DECK:
                return new Step[]{
                        new Step(play + path(vr_panel_tab_display, vr_panel_controllers, deck_title),
                                text(news_deck) + "\n" + text(vr_toast_gamepad_mode) + "  →  " + text(vr_panel_pointer)),
                        new Step(path(deck_edit, deck_key, xrl_save, deck_done), text(news_keys))};
            case DIAGNOSTICS:
                return new Step[]{
                        new Step(play + path(vr_panel_tab_display, vr_panel_stats, diag_title),
                                text(news_graph) + "\n" + text(motion_mode) + "  ·  " + text(news_menu)),
                        new Step(path(diag_history, diag_copy), text(diag_private))};
            case RECOVERY:
                return new Step[]{
                        new Step(android + "⚙  →  " + path(category_basic_settings, recovery_auto),
                                text(recovery_summary) + " " + text(news_retry)),
                        new Step(xr + text(recovery_cancel_vr), text(news_lower))};
            case USB:
                return new Step[]{
                        new Step(android + path(xrl_all, xrl_settings, usb_title),
                                text(news_usb) + " " + text(usb_cable)),
                        new Step(android + path(news_pc, usb_title), text(usb_guide) + " " + text(usb_host))};
            case COMFORT:
                return new Step[]{
                        new Step(vr + path(xr_options, xr_wrist), text(xr_wrist_hint)),
                        new Step(path(xr_options, xr_layout), text(xr_layout_hint))};
            case DEPTH:
                return new Step[]{
                        new Step(vr + path(title_vr_depth_source) + "  →  EdgePad", text(news_depth)),
                        new Step(vr + path(xr_options, xr_stability), text(xr_stability_hint))};
            default: throw new AssertionError(topic);
        }
    }
}
