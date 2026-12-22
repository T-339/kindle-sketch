package com.terry.sketchpad.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

/** Colours, sizes and small helpers shared by all screens. */
public final class Theme {
    public static final int DESK = Color.rgb(0x2a, 0x30, 0x38);
    public static final int PANEL = Color.rgb(0x1b, 0x21, 0x29);
    public static final int PRESSED = Color.rgb(0x3a, 0x48, 0x58);
    public static final int ACCENT = Color.rgb(0x2f, 0x9e, 0x78);
    public static final int TEXT = Color.rgb(0xe8, 0xed, 0xf2);
    public static final int SOFT = Color.rgb(0x9f, 0xb0, 0xc0);
    public static final int WARN = Color.rgb(0xe0, 0xa0, 0x30);

    private Theme() {
    }

    public static int dp(Context c, float dp) {
        return Math.round(dp * c.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable rounded(Context c, int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        // In this order: Android 4.4 works out in setColor whether the shape is solid,
        // and then leaves the corners unpainted if it does not know they are round.
        d.setCornerRadius(dp(c, radius));
        d.setColor(color);
        return d;
    }

    public static StateListDrawable pressable(Context c, int normal, int pressed) {
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_pressed}, rounded(c, pressed, 8));
        d.addState(new int[0], rounded(c, normal, 8));
        return d;
    }

    public static TextView text(Context c, String text, float size, int color) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    public static TextView button(Context c, String text, int color, View.OnClickListener action) {
        TextView t = text(c, text, 17, Color.WHITE);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(c, 18), dp(c, 12), dp(c, 18), dp(c, 12));
        t.setMinimumHeight(dp(c, 48));
        t.setBackground(pressable(c, color, PRESSED));
        t.setOnClickListener(action);
        return t;
    }

    /** A small button for rows of actions inside a panel. */
    public static TextView smallButton(Context c, String text, View.OnClickListener action) {
        TextView t = button(c, text, PRESSED, action);
        t.setTextSize(15);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 8), dp(c, 6), dp(c, 8), dp(c, 6));
        t.setMinimumHeight(dp(c, 44));
        t.setSingleLine();
        t.setBackground(pressable(c, PRESSED, ACCENT));
        return t;
    }

    /** Greys out a button that would do nothing now. */
    public static void setUsable(View v, boolean usable) {
        v.setEnabled(usable);
        v.setAlpha(usable ? 1f : 0.35f);
    }

    /** Hides the status and navigation bars; a swipe from the edge shows them for a moment. */
    public static void goFullScreen(Activity a) {
        a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
}
