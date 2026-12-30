package com.terry.sketchpad.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.terry.sketchpad.engine.Effect;
import com.terry.sketchpad.engine.Effects;
import com.terry.sketchpad.engine.Layer;

/** All effects, each shown on a small copy of the layer. */
public final class EffectPanel {
    public interface Listener {
        void onEffect(Effect effect);
    }

    private static final int COLUMNS = 4, WIDTH = 104, HEIGHT = 65;
    private final LinearLayout root;

    public EffectPanel(Context c, Layer layer, int color, final Listener listener) {
        root = Panels.panel(c, "Effects on \"" + layer.name + "\"");
        Bitmap small = null;
        try {
            small = Effects.shrink(layer.bitmap, WIDTH, HEIGHT);
        } catch (OutOfMemoryError e) {
            // The names alone will do.
        }
        LinearLayout row = null;
        for (final Effect effect : Effect.values()) {
            if (effect.ordinal() % COLUMNS == 0) {
                row = new LinearLayout(c);
                root.addView(row);
            }
            LinearLayout cell = Panels.column(c);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            int pad = Theme.dp(c, 4);
            cell.setPadding(pad, pad, pad, pad);
            cell.setBackground(Theme.pressable(c, Theme.PANEL, Theme.PRESSED));
            cell.setContentDescription(effect.label + " effect");
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    listener.onEffect(effect);
                }
            });
            if (small != null) {
                ImageView sample = new ImageView(c);
                sample.setBackgroundColor(Color.WHITE);
                sample.setScaleType(ImageView.ScaleType.FIT_XY);
                // Stronger than its true size would be, or it could not be seen this small.
                sample.setImageBitmap(Effects.apply(small, effect, Math.max(0, effect.start), color, 0.2f));
                cell.addView(sample, new LinearLayout.LayoutParams(Theme.dp(c, WIDTH), Theme.dp(c, HEIGHT)));
            }
            TextView name = Theme.text(c, effect.label, 13, Theme.TEXT);
            name.setGravity(Gravity.CENTER);
            cell.addView(name);
            row.addView(cell);
        }
        TextView hint = Theme.text(c, "Choose another layer in Layers. Undo takes an effect back.", 13, Theme.SOFT);
        hint.setPadding(0, Theme.dp(c, 8), 0, 0);
        root.addView(hint);
        if (small != null) {
            small.recycle();
        }
    }

    public View view() {
        return root;
    }
}
