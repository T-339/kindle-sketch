package com.terry.sketchpad.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/** Building blocks for the panels that open beside the toolbar, and the menu. */
public final class Panels {
    public interface OnSlide {
        /** @param position 0..1 */
        void onSlide(float position);

        /** The value to show for this position. */
        String describe(float position);
    }

    private Panels() {
    }

    static LinearLayout panel(Context c, String title) {
        LinearLayout p = new LinearLayout(c);
        p.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(c, 14);
        p.setPadding(pad, pad, pad, pad);
        p.setBackground(Theme.rounded(c, Theme.PANEL, 12));
        p.setClickable(true);       // touches on the panel must not draw underneath
        if (title != null) {
            p.addView(heading(c, title));
        }
        return p;
    }

    static TextView heading(Context c, String text) {
        TextView t = Theme.text(c, text, 18, Theme.TEXT);
        t.setPadding(0, 0, 0, Theme.dp(c, 8));
        return t;
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    /** A named slider with its value on the right. */
    static SeekBar slider(LinearLayout parent, String name, float position, int width, final OnSlide action) {
        Context c = parent.getContext();
        LinearLayout words = new LinearLayout(c);
        words.addView(Theme.text(c, name, 15, Theme.SOFT), new LinearLayout.LayoutParams(0, -2, 1));
        final TextView value = Theme.text(c, action.describe(position), 15, Theme.TEXT);
        words.addView(value);
        parent.addView(words, new LinearLayout.LayoutParams(Theme.dp(c, width), -2));
        SeekBar bar = new SeekBar(c);
        bar.setContentDescription(name);
        bar.setMax(1000);
        bar.setProgress(Math.round(position * 1000));
        bar.setPadding(Theme.dp(c, 16), Theme.dp(c, 8), Theme.dp(c, 16), Theme.dp(c, 8));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                value.setText(action.describe(progress / 1000f));
                if (fromUser) {
                    action.onSlide(progress / 1000f);
                }
            }

            @Override public void onStartTrackingTouch(SeekBar s) {
            }

            @Override public void onStopTrackingTouch(SeekBar s) {
            }
        });
        parent.addView(bar, new LinearLayout.LayoutParams(Theme.dp(c, width), Theme.dp(c, 44)));
        return bar;
    }

    /** Lets a long menu scroll on a screen that is not tall enough for it. */
    public static View scrolling(View menu) {
        ScrollView s = new ScrollView(menu.getContext());
        s.addView(menu);
        return s;
    }

    static String percent(float v) {
        return Math.round(v * 100) + "%";
    }

    public static LinearLayout menu(Context c, String title) {
        return panel(c, title);
    }

    /** A row that is switched on or off by tapping anywhere on it. */
    static void addSwitch(LinearLayout parent, String title, String note, boolean on, int width,
                          View.OnClickListener action) {
        Context c = parent.getContext();
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Theme.dp(c, 6), Theme.dp(c, 5), Theme.dp(c, 6), Theme.dp(c, 5));
        row.setMinimumHeight(Theme.dp(c, 54));
        row.setBackground(Theme.pressable(c, Theme.PANEL, Theme.PRESSED));
        LinearLayout words = column(c);
        words.addView(Theme.text(c, title, 16, Theme.TEXT));
        words.addView(Theme.text(c, note, 13, Theme.SOFT));
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        TextView state = Theme.text(c, on ? "On" : "Off", 15, on ? Theme.TEXT : Theme.SOFT);
        state.setGravity(Gravity.CENTER);
        state.setBackground(Theme.rounded(c, on ? Theme.ACCENT : Theme.PRESSED, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Theme.dp(c, 52), Theme.dp(c, 32));
        lp.leftMargin = Theme.dp(c, 10);
        row.addView(state, lp);
        row.setContentDescription(title + (on ? ", on" : ", off"));
        row.setOnClickListener(action);
        parent.addView(row, new LinearLayout.LayoutParams(Theme.dp(c, width), -2));
    }

    public static void addAction(LinearLayout menu, String title, String note, View.OnClickListener action) {
        Context c = menu.getContext();
        LinearLayout row = column(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Theme.dp(c, 12), Theme.dp(c, 8), Theme.dp(c, 12), Theme.dp(c, 8));
        row.setMinimumHeight(Theme.dp(c, 60));
        row.setBackground(Theme.pressable(c, Theme.PANEL, Theme.PRESSED));
        row.addView(Theme.text(c, title, 17, Theme.TEXT));
        row.addView(Theme.text(c, note, 13, Theme.SOFT));
        row.setOnClickListener(action);
        menu.addView(row, new LinearLayout.LayoutParams(Theme.dp(c, 320),
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }
}
