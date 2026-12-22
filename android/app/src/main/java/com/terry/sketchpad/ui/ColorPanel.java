package com.terry.sketchpad.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/** Colour square and hue bar, red-green-blue sliders, palette and recent colours. */
public final class ColorPanel {
    public interface Listener {
        void onColor(int color);
        void onPickFromPage();
    }

    static final int[] PALETTE = {
        0xFF000000, 0xFF20242A, 0xFF5B6570, 0xFFA3ADB8, 0xFFDDE2E7, 0xFFFFFFFF, 0xFFF2B8A0, 0xFFC68642,
        0xFF7A4A21, 0xFFB3261E, 0xFFE8590C, 0xFFF2B705, 0xFFFFE066, 0xFF7CB518, 0xFF1E7B34, 0xFF0B7285,
        0xFF22A6D6, 0xFF1C4FC4, 0xFF1B2A6B, 0xFF5F3DC4, 0xFFB197FC, 0xFFC2255C, 0xFFF783AC, 0xFF6B1430,
    };

    private final Context context;
    private final Listener listener;
    private final LinearLayout root;
    private final Picker picker;
    private final View swatch;
    private final TextView code;
    private final SeekBar[] rgb = new SeekBar[3];
    private final float[] hsv = new float[3];

    public ColorPanel(Context c, int color, List<Integer> recent, Listener listener) {
        context = c;
        this.listener = listener;
        Color.colorToHSV(color, hsv);
        root = Panels.panel(c, null);
        root.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout left = Panels.column(c);
        left.addView(Panels.heading(c, "Colour"));
        picker = new Picker(c);
        picker.setContentDescription("Colour square");
        left.addView(picker, new LinearLayout.LayoutParams(Theme.dp(c, 316), Theme.dp(c, 260)));
        LinearLayout row = new LinearLayout(c);
        row.setPadding(0, Theme.dp(c, 12), 0, 0);
        swatch = new View(c);
        row.addView(swatch, new LinearLayout.LayoutParams(Theme.dp(c, 60), Theme.dp(c, 44)));
        code = Theme.text(c, "", 16, Theme.TEXT);
        code.setPadding(Theme.dp(c, 12), Theme.dp(c, 10), 0, 0);
        row.addView(code, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(Theme.smallButton(c, "Pick from page", new View.OnClickListener() {
            @Override public void onClick(View v) {
                ColorPanel.this.listener.onPickFromPage();
            }
        }));
        left.addView(row, new LinearLayout.LayoutParams(Theme.dp(c, 316), -2));
        root.addView(left);

        LinearLayout right = Panels.column(c);
        right.setPadding(Theme.dp(c, 20), 0, 0, 0);
        String[] names = {"Red", "Green", "Blue"};
        for (int i = 0; i < 3; i++) {
            final int shift = 16 - 8 * i;
            rgb[i] = Panels.slider(right, names[i], (color >> shift & 255) / 255f, 280, new Panels.OnSlide() {
                @Override public void onSlide(float p) {
                    int now = Color.HSVToColor(hsv);
                    choose(now & ~(255 << shift) | Math.round(p * 255) << shift);
                }

                @Override public String describe(float p) {
                    return String.valueOf(Math.round(p * 255));
                }
            });
        }
        right.addView(Panels.heading(c, "Palette"));
        right.addView(swatches(PALETTE));
        if (!recent.isEmpty()) {
            TextView h = Panels.heading(c, "Recent");
            h.setPadding(0, Theme.dp(c, 8), 0, Theme.dp(c, 8));
            right.addView(h);
            int[] colors = new int[recent.size()];
            for (int i = 0; i < colors.length; i++) {
                colors[i] = recent.get(i);
            }
            right.addView(swatches(colors));
        }
        root.addView(right);
        show(color);
    }

    public View view() {
        return root;
    }

    /** Takes over a colour without telling the listener. */
    public void show(int color) {
        // Black, white and grey have no hue of their own; keep the one on the bar.
        float hue = hsv[0], saturation = hsv[1];
        if (Color.HSVToColor(hsv) != (color | 0xFF000000)) {
            Color.colorToHSV(color, hsv);
            if (hsv[1] == 0) {
                hsv[0] = hue;
            }
            if (hsv[2] == 0) {
                hsv[0] = hue;
                hsv[1] = saturation;
            }
        }
        swatch.setBackground(outlined(color | 0xFF000000, 8));
        code.setText(String.format(Locale.US, "#%06X", color & 0xFFFFFF));
        for (int i = 0; i < 3; i++) {
            int progress = Math.round((color >> 16 - 8 * i & 255) / 255f * 1000);
            // Setting a slider the finger is on would make it jump.
            if (!rgb[i].isPressed()) {
                rgb[i].setProgress(progress);
            }
        }
        picker.invalidate();
    }

    private void choose(int color) {
        show(color);
        listener.onColor(color | 0xFF000000);
    }

    /** The thin line keeps dark colours visible on the dark panel. */
    private GradientDrawable outlined(int color, float radius) {
        GradientDrawable d = Theme.rounded(context, color, radius);
        d.setStroke(Theme.dp(context, 1), 0x60FFFFFF);
        return d;
    }

    private View swatches(int[] colors) {
        GridLayout grid = new GridLayout(context);
        grid.setColumnCount(8);
        for (final int color : colors) {
            View s = new View(context);
            s.setBackground(outlined(color, 5));
            s.setContentDescription(String.format(Locale.US, "Colour %06X", color & 0xFFFFFF));
            s.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    choose(color);
                }
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = lp.height = Theme.dp(context, 31);
            int m = Theme.dp(context, 2);
            lp.setMargins(m, m, m, m);
            grid.addView(s, lp);
        }
        return grid;
    }

    /** Saturation left to right, brightness bottom to top, and the hue bar beside it. */
    private final class Picker extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Shader white, black, rainbow;
        private float side, barLeft;
        private boolean onBar;

        Picker(Context c) {
            super(c);
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            barLeft = w - Theme.dp(context, 40);
            side = barLeft - Theme.dp(context, 16);
            white = new LinearGradient(0, 0, side, 0, 0xFFFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
            black = new LinearGradient(0, 0, 0, h, 0x00000000, 0xFF000000, Shader.TileMode.CLAMP);
            int[] hues = new int[7];
            for (int i = 0; i < 7; i++) {
                hues[i] = Color.HSVToColor(new float[]{i * 60 % 360, 1, 1});
            }
            rainbow = new LinearGradient(0, 0, 0, h, hues, null, Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), d = Theme.dp(context, 1);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.HSVToColor(new float[]{hsv[0], 1, 1}));
            c.drawRect(0, 0, side, h, paint);
            paint.setColor(0xFF000000);
            for (Shader s : new Shader[]{white, black}) {
                paint.setShader(s);
                c.drawRect(0, 0, side, h, paint);
            }
            paint.setShader(rainbow);
            c.drawRect(barLeft, 0, getWidth(), h, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            float x = hsv[1] * side, y = (1 - hsv[2]) * h, hue = hsv[0] / 360 * h;
            for (int i = 0; i < 2; i++) {       // a dark ring in a light one shows on any colour
                paint.setColor(i == 0 ? 0xFF000000 : 0xFFFFFFFF);
                paint.setStrokeWidth((i == 0 ? 4 : 2) * d);
                c.drawCircle(x, y, 9 * d, paint);
                c.drawRect(barLeft - 2 * d, hue - 4 * d, getWidth(), hue + 4 * d, paint);
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                onBar = e.getX() > side + (barLeft - side) / 2;
            }
            float x = Math.max(0, Math.min(1, e.getX() / side));
            float y = Math.max(0, Math.min(1, e.getY() / getHeight()));
            if (onBar) {
                hsv[0] = Math.min(359.9f, y * 360);
            } else {
                hsv[1] = x;
                hsv[2] = 1 - y;
            }
            choose(Color.HSVToColor(hsv));
            return true;
        }
    }
}
