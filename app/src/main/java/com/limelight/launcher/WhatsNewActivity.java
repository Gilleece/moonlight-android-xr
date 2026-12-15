package com.limelight.launcher;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.binding.video.MoonMark;
import com.limelight.utils.UiHelper;

import static android.view.ViewGroup.LayoutParams.*;
import static com.limelight.launcher.WhatsNew.*;
import static com.limelight.ui.MoonColors.*;

/** The flat guide uses ordinary views so font scaling, touch and remote focus work. */
public final class WhatsNewActivity extends Activity {
    private int page = INDEX, lastTopic = INDEX;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        UiHelper.setLocale(this);
        if (state != null) {
            page = restore(state.getInt("page", INDEX));
            lastTopic = state.getInt("topic");
        }
        show(page == CLOSED ? INDEX : page);
        UiHelper.notifyNewRootView(this);
        acknowledge(this);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page", page);
        out.putInt("topic", lastTopic);
    }

    @Override public void onBackPressed() {
        show(back(page));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private TextView label(String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(0, 1.09f);
        view.setPadding(dp(6), dp(6), dp(6), dp(6));
        return view;
    }

    private Button button(String title, int destination) {
        Button button = new Button(this);
        button.setBackgroundResource(R.drawable.moon_button);
        button.setAllCaps(false);
        button.setTextSize(17);
        button.setText(title);
        button.setTextColor(WHITE);
        button.setMinHeight(dp(60));
        button.setPadding(dp(8), dp(6), dp(8), dp(6));
        button.setOnClickListener(v -> show(destination));
        return button;
    }

    private void cell(LinearLayout row, View child) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
        params.setMargins(dp(4), dp(4), dp(4), dp(4));
        row.addView(child, params);
    }

    private void icon(TextView text, Topic topic, int size) {
        GuideIcon icon = new GuideIcon(topic);
        icon.setBounds(0, 0, dp(size), dp(size));
        text.setCompoundDrawablesRelative(icon, null, null, null);
        text.setCompoundDrawablePadding(dp(12));
        text.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    }

    private void show(int destination) {
        if (destination == CLOSED) {
            finish();
            return;
        }
        page = destination;
        int width = getResources().getConfiguration().screenWidthDp;
        int margin = dp(Math.max(width < 600 ? 8 : 24, (width - 960) / 2));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(margin, dp(6), margin, dp(6));
        LinearLayout header = row();
        header.addView(new MoonMark(this, null), dp(45), dp(45));
        cell(header, label(title(this), width < 400 ? 18 : 22, WHITE));
        Button close = button(getString(R.string.moon_close), CLOSED);
        close.setContentDescription(getString(R.string.vr_kofi_close));
        close.setTextSize(28);
        header.addView(close, dp(60), dp(60));
        root.addView(header);
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
        View focus = null;
        if (page == INDEX) {
            body.addView(label(getString(R.string.news_intro), 18, MUTED));
            float scale = Math.max(1, getResources().getConfiguration().fontScale);
            int cols = width / scale >= 860 ? 3 : width / scale >= 570 ? 2 : 1;
            LinearLayout line = null;
            for (Topic t : TOPICS) {
                if (t.ordinal() % cols == 0) {
                    line = row();
                    body.addView(line);
                }
                Button item = button(getString(t.title), t.ordinal());
                item.setMinHeight(dp(cols == 1 ? 72 : 88));
                item.setPadding(dp(14), dp(8), dp(10), dp(8));
                item.setTextSize(18);
                icon(item, t, 40);
                cell(line, item);
                if (t.ordinal() == Math.max(0, lastTopic)) focus = item;
            }
        } else {
            lastTopic = page;
            Topic topic = TOPICS[page];
            LinearLayout heading = row();
            TextView title = label(getString(topic.title), 24, WHITE);
            icon(title, topic, 46);
            cell(heading, title);
            heading.addView(label((page + 1) + " / " + TOPICS.length, 17, MUTED));
            body.addView(heading);
            for (Step step : new WhatsNew(this::getString).steps(topic)) {
                TextView path = label(step.path, 18, LAVENDER);
                path.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                body.addView(path);
                TextView description = label(step.body, 19, WHITE);
                description.setPadding(dp(6), 0, dp(6), dp(16));
                body.addView(description);
            }

            LinearLayout nav = row();
            Button prev = button("‹", page - 1);
            prev.setTextSize(30);
            prev.setContentDescription(getString(R.string.news_prev));
            prev.setEnabled(page > 0);
            prev.setAlpha(page > 0 ? 1 : .35f);
            nav.addView(prev, dp(60), dp(60));
            cell(nav, button(getString(R.string.news_topics), INDEX));
            boolean last = page + 1 == TOPICS.length;
            Button next = button(getString(last ? R.string.deck_done : R.string.news_next),
                    WhatsNew.next(page));
            next.setTextColor(WHITE);
            next.setBackgroundResource(R.drawable.moon_primary);
            cell(nav, next);
            root.addView(nav);
            focus = next;
        }
        setContentView(root);
        // The gesture handle can overlap the navigation row even when tappable insets are zero.
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                int bottom = Math.max(insets.getTappableElementInsets().bottom,
                        insets.getMandatorySystemGestureInsets().bottom);
                v.setPadding(margin, dp(6), margin, bottom + dp(6));
                return insets;
            });
            root.requestApplyInsets();
        }
        if (focus != null) {
            View target = focus;
            if (!root.isInTouchMode()) target.requestFocus();
            if (page == INDEX && lastTopic > 0) {
                scroll.post(() -> {
                    View line = (View)target.getParent();
                    if (line != null) scroll.scrollTo(0, Math.max(0, line.getTop() - scroll.getHeight() / 3));
                });
            }
        }
        root.announceForAccessibility(page == INDEX ? title(this) : getString(TOPICS[page].title));
    }
}
