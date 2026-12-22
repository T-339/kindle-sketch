package com.terry.sketchpad.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.terry.sketchpad.engine.Brush;
import com.terry.sketchpad.engine.BrushBox;

/** Tools, their settings and presets. */
public final class BrushPanel {
    public interface Listener {
        void onBrushChanged();
        void onSavePreset();
        void onDeletePreset(BrushBox.Preset preset);
    }

    private final Context context;
    private final BrushBox box;
    private final Listener listener;
    private final LinearLayout root;
    private float zoom;
    private BrushPreview preview;
    private int presetScroll;

    public BrushPanel(Context c, BrushBox box, float zoom, Listener listener) {
        context = c;
        this.box = box;
        this.zoom = zoom;
        this.listener = listener;
        root = Panels.panel(c, null);
        root.setOrientation(LinearLayout.HORIZONTAL);
        rebuild();
    }

    public View view() {
        return root;
    }

    static IconButton.Icon icon(Brush.Tool tool) {
        switch (tool) {
            case PENCIL: return IconButton.Icon.PENCIL;
            case MARKER: return IconButton.Icon.MARKER;
            case SOFT: return IconButton.Icon.SOFT;
            case ERASER: return IconButton.Icon.ERASER;
            default: return IconButton.Icon.PEN;
        }
    }

    private void changed() {
        preview.show(box.current(), box.color(), zoom);
        listener.onBrushChanged();
    }

    public void rebuild() {
        root.removeAllViews();
        final Brush b = box.current();
        LinearLayout left = Panels.column(context);
        left.addView(Panels.heading(context, b.tool.label));
        if (!box.erasing()) {
            LinearLayout tools = new LinearLayout(context);
            for (final Brush.Tool t : Brush.Tool.values()) {
                if (t == Brush.Tool.ERASER) {
                    continue;
                }
                IconButton button = new IconButton(context, icon(t), t.label + " tool", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        box.choose(t);
                        rebuild();
                        listener.onBrushChanged();
                    }
                });
                button.setChosen(t == b.tool);
                tools.addView(button, new LinearLayout.LayoutParams(Theme.dp(context, 62), Theme.dp(context, 56)));
            }
            left.addView(tools);
        }
        preview = new BrushPreview(context);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Theme.dp(context, 300), Theme.dp(context, 96));
        lp.topMargin = Theme.dp(context, 6);
        lp.bottomMargin = Theme.dp(context, 10);
        left.addView(preview, lp);
        preview.show(b, box.color(), zoom);

        Panels.slider(left, "Size", toPosition(b.size()), 300, new Panels.OnSlide() {
            @Override public void onSlide(float p) {
                b.setSize(toSize(p));
                changed();
            }

            @Override public String describe(float p) {
                return Math.round(toSize(p)) + " px";
            }
        });
        Panels.slider(left, "Opacity", (b.opacity() - Brush.MIN_OPACITY) / (1 - Brush.MIN_OPACITY), 300,
                new Panels.OnSlide() {
            @Override public void onSlide(float p) {
                b.setOpacity(Brush.MIN_OPACITY + (1 - Brush.MIN_OPACITY) * p);
                changed();
            }

            @Override public String describe(float p) {
                return Panels.percent(Brush.MIN_OPACITY + (1 - Brush.MIN_OPACITY) * p);
            }
        });
        if (b.tool.hasSoftness()) {
            Panels.slider(left, "Soft edge", b.softness(), 300, new Panels.OnSlide() {
                @Override public void onSlide(float p) {
                    b.setSoftness(p);
                    changed();
                }

                @Override public String describe(float p) {
                    return Panels.percent(p);
                }
            });
        }
        Panels.slider(left, "Steady line", b.steadiness(), 300, new Panels.OnSlide() {
            @Override public void onSlide(float p) {
                b.setSteadiness(p);
                changed();
            }

            @Override public String describe(float p) {
                return Panels.percent(p);
            }
        });
        root.addView(left);
        if (!box.erasing()) {
            root.addView(presets());
        }
    }

    private View presets() {
        LinearLayout right = Panels.column(context);
        right.setPadding(Theme.dp(context, 18), 0, 0, 0);
        right.addView(Panels.heading(context, "Presets"));
        LinearLayout list = Panels.column(context);
        for (final BrushBox.Preset p : box.presets()) {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Theme.dp(context, 6), Theme.dp(context, 4), Theme.dp(context, 6), Theme.dp(context, 4));
            row.setBackground(Theme.pressable(context, Theme.PANEL, Theme.PRESSED));
            BrushPreview sample = new BrushPreview(context);
            row.addView(sample, new LinearLayout.LayoutParams(Theme.dp(context, 84), Theme.dp(context, 40)));
            sample.show(p.brush, box.color(), 0.6f);
            TextView name = Theme.text(context, p.name, 15, Theme.TEXT);
            name.setPadding(Theme.dp(context, 10), 0, 0, 0);
            name.setMaxLines(2);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            row.setContentDescription("Preset " + p.name);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    box.use(p);
                    rebuild();
                    listener.onBrushChanged();
                }
            });
            if (p.own) {
                row.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        listener.onDeletePreset(p);
                        return true;
                    }
                });
            }
            list.addView(row, new LinearLayout.LayoutParams(Theme.dp(context, 220), Theme.dp(context, 50)));
        }
        final ScrollView scroll = new ScrollView(context) {
            @Override protected void onScrollChanged(int l, int t, int oldL, int oldT) {
                super.onScrollChanged(l, t, oldL, oldT);
                presetScroll = t;
            }
        };
        scroll.addView(list);
        final int keep = presetScroll;
        scroll.post(new Runnable() {
            @Override public void run() {
                scroll.scrollTo(0, keep);
            }
        });
        right.addView(scroll, new LinearLayout.LayoutParams(-2, Theme.dp(context, 306)));
        TextView save = Theme.smallButton(context, "Save this brush...", new View.OnClickListener() {
            @Override public void onClick(View v) {
                listener.onSavePreset();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Theme.dp(context, 8);
        right.addView(save, lp);
        TextView hint = Theme.text(context, "Hold one of your own to delete it", 12, Theme.SOFT);
        hint.setPadding(0, Theme.dp(context, 4), 0, 0);
        right.addView(hint);
        return right;
    }

    /** Squared, for fine control over thin lines. */
    static float toSize(float position) {
        return Brush.MIN_SIZE + (Brush.MAX_SIZE - Brush.MIN_SIZE) * position * position;
    }

    public static float toPosition(float size) {
        return (float) Math.sqrt((size - Brush.MIN_SIZE) / (Brush.MAX_SIZE - Brush.MIN_SIZE));
    }
}
