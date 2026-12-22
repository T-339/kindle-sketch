package com.terry.sketchpad.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.terry.sketchpad.engine.Brush;

/** The small panels that open beside the toolbar. */
public final class Panels {
    public interface OnSize {
        void onSize(float size);
    }

    public interface OnColor {
        void onColor(int color);
    }

    static final int[] COLORS = {
        0xFF20242A, 0xFF5B6570, 0xFFA3ADB8, 0xFFFFFFFF, 0xFFB3261E, 0xFFE8590C, 0xFFF2B705, 0xFF7A4A21,
        0xFF1E7B34, 0xFF7CB518, 0xFF0B7285, 0xFF22A6D6, 0xFF1C4FC4, 0xFF5F3DC4, 0xFFC2255C, 0xFFF2B8A0,
    };

    private Panels() {
    }

    private static LinearLayout panel(Context c, String title) {
        LinearLayout p = new LinearLayout(c);
        p.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(c, 16);
        p.setPadding(pad, pad, pad, pad);
        p.setBackground(Theme.rounded(c, Theme.PANEL, 12));
        p.setClickable(true);       // touches on the panel must not draw underneath
        TextView t = Theme.text(c, title, 18, Theme.TEXT);
        t.setPadding(0, 0, 0, Theme.dp(c, 10));
        p.addView(t);
        return p;
    }

    /** Slider position 0..1 to size. Squared, for fine control over thin lines. */
    static float toSize(float position) {
        return Brush.MIN_SIZE + (Brush.MAX_SIZE - Brush.MIN_SIZE) * position * position;
    }

    public static float toPosition(float size) {
        return (float) Math.sqrt((size - Brush.MIN_SIZE) / (Brush.MAX_SIZE - Brush.MIN_SIZE));
    }

    private static final class Preview extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        float diameter;

        Preview(Context c) {
            super(c);
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, diameter / 2, paint);
        }
    }

    public static View size(Context c, final Brush brush, final float zoom, final OnSize chosen) {
        LinearLayout p = panel(c, brush.eraser ? "Eraser size" : "Pen size");
        final Preview preview = new Preview(c);
        preview.setBackground(Theme.rounded(c, brush.eraser ? Theme.DESK : Color.WHITE, 8));
        preview.paint.setColor(brush.eraser ? Color.WHITE : brush.color);
        preview.diameter = brush.size() * zoom;
        p.addView(preview, new LinearLayout.LayoutParams(Theme.dp(c, 320), Theme.dp(c, 140)));
        final TextView label = Theme.text(c, Math.round(brush.size()) + " pixels", 16, Theme.SOFT);
        label.setPadding(0, Theme.dp(c, 10), 0, 0);
        SeekBar bar = new SeekBar(c);
        bar.setMax(1000);
        bar.setProgress(Math.round(toPosition(brush.size()) * 1000));
        bar.setPadding(Theme.dp(c, 16), Theme.dp(c, 16), Theme.dp(c, 16), Theme.dp(c, 16));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (fromUser) {
                    float size = toSize(progress / 1000f);
                    preview.diameter = size * zoom;
                    preview.invalidate();
                    label.setText(Math.round(size) + " pixels");
                    chosen.onSize(size);
                }
            }

            @Override public void onStartTrackingTouch(SeekBar s) {
            }

            @Override public void onStopTrackingTouch(SeekBar s) {
            }
        });
        p.addView(label);
        p.addView(bar, new LinearLayout.LayoutParams(Theme.dp(c, 320), Theme.dp(c, 56)));
        return p;
    }

    private static final class Swatch extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int color;
        final boolean chosen;

        Swatch(Context c, int color, boolean chosen) {
            super(c);
            this.color = color;
            this.chosen = chosen;
        }

        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f, r = Math.min(x, y) * 0.74f;
            if (chosen) {
                paint.setColor(Theme.ACCENT);
                canvas.drawCircle(x, y, r * 1.28f, paint);
                paint.setColor(Theme.PANEL);
                canvas.drawCircle(x, y, r * 1.12f, paint);
            }
            paint.setColor(color);
            canvas.drawCircle(x, y, r, paint);
        }
    }

    public static View colors(Context c, int current, final OnColor chosen) {
        LinearLayout p = panel(c, "Colour");
        GridLayout grid = new GridLayout(c);
        grid.setColumnCount(4);
        for (final int color : COLORS) {
            Swatch s = new Swatch(c, color, color == current);
            s.setContentDescription(String.format("Colour %06X", color & 0xFFFFFF));
            s.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    chosen.onColor(color);
                }
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = lp.height = Theme.dp(c, 64);
            grid.addView(s, lp);
        }
        p.addView(grid);
        return p;
    }

    public static LinearLayout menu(Context c) {
        return panel(c, "Sketchbook");
    }

    public static void addAction(LinearLayout menu, String title, String note, View.OnClickListener action) {
        Context c = menu.getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.VERTICAL);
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
