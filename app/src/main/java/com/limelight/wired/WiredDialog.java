package com.limelight.wired;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.nvstream.http.ComputerDetails;

/** USB setup shared by the PC menu and game library. */
public final class WiredDialog {
    private WiredDialog() {}

    public static void show(Activity activity, ComputerDetails pc) {
        show(activity, pc, null, null);
    }

    public static void show(Activity activity, ComputerDetails pc, Runnable calibrate, Runnable library) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad / 2, pad, 0);
        TextView guide = new TextView(activity);
        guide.setText(String.format(java.util.Locale.getDefault(), "1   %s\n2   %s\n3   %s",
                activity.getString(R.string.usb_cable), activity.getString(R.string.usb_guide),
                activity.getString(R.string.usb_host)));
        body.addView(guide);
        TextView status = new TextView(activity);
        status.setTextSize(17);
        status.setPadding(0, pad, 0, pad / 2);
        body.addView(status);
        CheckBox automatic = new CheckBox(activity);
        automatic.setText(R.string.usb_auto);
        automatic.setChecked(WiredLink.automatic(activity, pc.uuid));
        body.addView(automatic);
        CheckBox fallback = new CheckBox(activity);
        fallback.setText(R.string.usb_wifi);
        body.addView(fallback);
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.usb_title) + " · " + pc.name)
                .setView(scroll).setPositiveButton(R.string.usb_connect, null)
                .setNeutralButton(R.string.vr_panel_off, null)
                .setNegativeButton(R.string.title_settings_back, null).create();
        Button test = new Button(activity);
        Button games = new Button(activity);
        if (calibrate != null && library != null) {
            test.setText(R.string.cal_title);
            games.setText(R.string.xrl_all);
            test.setOnClickListener(v -> {
                dialog.dismiss();
                calibrate.run();
            });
            games.setOnClickListener(v -> {
                dialog.dismiss();
                library.run();
            });
            body.addView(test);
            body.addView(games);
        }
        dialog.show();
        Runnable update = new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing() || activity.isDestroyed() || activity.isFinishing()) return;
                WiredLink link = WiredLink.requestFor(pc.uuid);
                status.setText(link == null ? activity.getString(R.string.vr_panel_off)
                        : link.description() + "\n" + link.status());
                boolean ready = link != null && link.usb() != null;
                test.setEnabled(ready && WiredLink.current(pc));
                games.setEnabled(ready);
                fallback.setEnabled(link != null);
                fallback.setChecked(link != null && link.fallback());
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(link == null || link.canRetry());
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(link != null || automatic.isChecked());
                body.postDelayed(this, 750);
            }
        };
        automatic.setOnClickListener(v -> {
            WiredLink.setAutomatic(activity, pc, automatic.isChecked());
            body.removeCallbacks(update);
            update.run();
        });
        fallback.setOnClickListener(v -> {
            WiredLink link = WiredLink.requestFor(pc.uuid);
            if (link != null) link.toggleFallback();
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            WiredLink.connect(activity, pc, false);
            body.removeCallbacks(update);
            update.run();
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            WiredLink.forget(activity, pc.uuid);
            dialog.dismiss();
        });
        dialog.setOnDismissListener(d -> body.removeCallbacks(update));
        update.run();
    }
}
