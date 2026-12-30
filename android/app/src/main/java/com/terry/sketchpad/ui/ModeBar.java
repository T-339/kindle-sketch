package com.terry.sketchpad.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The strip at the top while something other than drawing is going on. */
public final class ModeBar {
    private final LinearLayout bar;
    private final TextView words;

    public ModeBar(Context c, String advice) {
        bar = new LinearLayout(c);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Theme.dp(c, 8);
        bar.setPadding(Theme.dp(c, 16), pad, pad, pad);
        bar.setBackground(Theme.rounded(c, 0xF01B2129, 12));
        bar.setClickable(true);
        words = Theme.text(c, advice, 16, Theme.TEXT);
        words.setMaxWidth(Theme.dp(c, 300));
        words.setPadding(0, 0, Theme.dp(c, 8), 0);
        bar.addView(words);
    }

    public void setAdvice(String advice) {
        words.setText(advice);
    }

    public TextView add(String name, boolean main, View.OnClickListener action) {
        Context c = bar.getContext();
        TextView b = Theme.smallButton(c, name, action);
        b.setPadding(Theme.dp(c, 16), 0, Theme.dp(c, 16), 0);
        if (main) {
            b.setBackground(Theme.pressable(c, Theme.ACCENT, Theme.PRESSED));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, Theme.dp(c, 48));
        lp.leftMargin = Theme.dp(c, 8);
        bar.addView(b, lp);
        return b;
    }

    /** A slider between the words and the buttons. */
    public void slider(String name, float position, Panels.OnSlide action) {
        Context c = bar.getContext();
        LinearLayout column = Panels.column(c);
        Panels.slider(column, name, position, 280, action);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = Theme.dp(c, 8);
        bar.addView(column, lp);
    }

    public View view() {
        return bar;
    }
}
