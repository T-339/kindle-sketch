package com.terry.sketchpad.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.terry.sketchpad.engine.Document;
import com.terry.sketchpad.engine.DrawingEngine;
import com.terry.sketchpad.engine.Layer;

/** The list of layers, front one at the top, and what can be done with them. */
public final class LayerPanel {
    public interface Listener {
        /** The page looks different now. */
        void onLayersChanged();
        void onRenameLayer();
        /** Save the chosen layer alone as a picture. */
        void onSaveLayer();
        void onCutOut();
        void onMoveLayer();
        void onMessage(String message);
    }

    private final Context context;
    private final DrawingEngine engine;
    private final Listener listener;
    private final LinearLayout root;
    private int scrolled;

    public LayerPanel(Context c, DrawingEngine engine, Listener listener) {
        context = c;
        this.engine = engine;
        this.listener = listener;
        root = Panels.panel(c, null);
        rebuild();
    }

    public View view() {
        return root;
    }

    private void done() {
        rebuild();
        listener.onLayersChanged();
    }

    public void rebuild() {
        root.removeAllViews();
        final Document d = engine.document();
        root.addView(Panels.heading(context, "Layers:  " + d.layers.size() + " of " + engine.maxLayers()));
        LinearLayout list = Panels.column(context);
        for (int i = d.layers.size() - 1; i >= 0; i--) {
            list.addView(row(d, i), new LinearLayout.LayoutParams(Theme.dp(context, 340), Theme.dp(context, 58)));
        }
        final ScrollView scroll = new ScrollView(context) {
            @Override protected void onScrollChanged(int l, int t, int oldL, int oldT) {
                super.onScrollChanged(l, t, oldL, oldT);
                scrolled = t;
            }
        };
        scroll.addView(list);
        final int keep = scrolled;
        scroll.post(new Runnable() {
            @Override public void run() {
                scroll.scrollTo(0, keep);
            }
        });
        // Always the same height, so that the buttons stay put when layers come and go.
        root.addView(scroll, new LinearLayout.LayoutParams(-2, Theme.dp(context, 58) * 4));
        View gap = new View(context);
        root.addView(gap, new LinearLayout.LayoutParams(1, Theme.dp(context, 10)));

        final Layer active = d.activeLayer();
        Panels.slider(root, "Opacity of " + active.name, active.opacity, 340, new Panels.OnSlide() {
            @Override public void onSlide(float p) {
                engine.setLayerOpacity(p);
                listener.onLayersChanged();
            }

            @Override public String describe(float p) {
                return Panels.percent(p);
            }
        });
        boolean room = d.layers.size() < engine.maxLayers();
        buttons(new String[]{"Add", "Duplicate", "Delete"}, new boolean[]{room, room, d.layers.size() > 1},
                new Runnable[]{new Runnable() {
                    @Override public void run() {
                        check(engine.addLayer());
                    }
                }, new Runnable() {
                    @Override public void run() {
                        check(engine.duplicateLayer());
                    }
                }, new Runnable() {
                    @Override public void run() {
                        engine.deleteLayer();
                        listener.onMessage("Layer deleted. Undo brings it back.");
                    }
                }});
        buttons(new String[]{"Merge down", "Merge all", "Clear", "Rename"},
                new boolean[]{engine.canMergeDown(), visible(d) > 1, !active.locked, true}, new Runnable[]{new Runnable() {
                    @Override public void run() {
                        check(engine.mergeDown());
                    }
                }, new Runnable() {
                    @Override public void run() {
                        check(engine.mergeVisible());
                    }
                }, new Runnable() {
                    @Override public void run() {
                        engine.clear();
                    }
                }, new Runnable() {
                    @Override public void run() {
                        listener.onRenameLayer();
                    }
                }});
        buttons(new String[]{active.locked ? "Unlock" : "Lock", "Save", "Cut out"},
                new boolean[]{true, true, active.visible && room}, new Runnable[]{new Runnable() {
                    @Override public void run() {
                        engine.setLayerLocked(!active.locked);
                    }
                }, new Runnable() {
                    @Override public void run() {
                        listener.onSaveLayer();
                    }
                }, new Runnable() {
                    @Override public void run() {
                        listener.onCutOut();
                    }
                }});
        TextView move = Theme.smallButton(context, "Move, turn or resize", new View.OnClickListener() {
            @Override public void onClick(View v) {
                listener.onMoveLayer();
            }
        });
        move.setTextSize(14);
        Theme.setUsable(move, active.visible);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Theme.dp(context, 5);
        root.addView(move, lp);
    }

    private static int visible(Document d) {
        int n = 0;
        for (Layer l : d.layers) {
            n += l.visible ? 1 : 0;
        }
        return n;
    }

    private void check(boolean worked) {
        if (!worked) {
            listener.onMessage("There is not enough memory for that. Merge or delete a layer first.");
        }
    }

    private void buttons(String[] names, boolean[] usable, final Runnable[] actions) {
        LinearLayout row = new LinearLayout(context);
        for (int i = 0; i < names.length; i++) {
            final Runnable action = actions[i];
            TextView b = Theme.smallButton(context, names[i], new View.OnClickListener() {
                @Override public void onClick(View v) {
                    action.run();
                    done();
                }
            });
            b.setTextSize(14);
            b.setContentDescription(names[i] + " layer");
            Theme.setUsable(b, usable[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, names[i].length() + 4);
            lp.setMargins(i == 0 ? 0 : Theme.dp(context, 5), Theme.dp(context, 5), 0, 0);
            row.addView(b, lp);
        }
        root.addView(row, new LinearLayout.LayoutParams(Theme.dp(context, 340), -2));
    }

    private View row(final Document d, final int index) {
        final Layer layer = d.layers.get(index);
        boolean active = index == d.active;
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Theme.dp(context, 4), 0, Theme.dp(context, 4), 0);
        row.setBackground(Theme.pressable(context, active ? Theme.ACCENT : Theme.PANEL, Theme.PRESSED));
        row.setContentDescription("Choose " + layer.name);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                engine.selectLayer(index);
                done();
            }
        });
        int side = Theme.dp(context, 46);
        row.addView(new IconButton(context, layer.visible ? IconButton.Icon.EYE : IconButton.Icon.EYE_OFF,
                (layer.visible ? "Hide " : "Show ") + layer.name, new View.OnClickListener() {
            @Override public void onClick(View v) {
                engine.setLayerVisible(index, !layer.visible);
                done();
            }
        }), new LinearLayout.LayoutParams(side, side));
        row.addView(new Thumbnail(context, d, layer),
                new LinearLayout.LayoutParams(Theme.dp(context, 76), Theme.dp(context, 48)));
        String note = (layer.opacity < 0.995f ? "  " + Panels.percent(layer.opacity) : "")
                + (layer.locked ? "  locked" : "");
        TextView name = Theme.text(context, layer.name + (note.isEmpty() ? "" : "\n" + note.trim()),
                15, Theme.TEXT);
        name.setPadding(Theme.dp(context, 10), 0, 0, 0);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        if (active && d.layers.size() > 1) {
            row.addView(mover(IconButton.Icon.UP, "Move layer up", 1, index < d.layers.size() - 1),
                    new LinearLayout.LayoutParams(side, side));
            row.addView(mover(IconButton.Icon.DOWN, "Move layer down", -1, index > 0),
                    new LinearLayout.LayoutParams(side, side));
        }
        return row;
    }

    private View mover(IconButton.Icon icon, String description, final int by, boolean usable) {
        IconButton b = new IconButton(context, icon, description, new View.OnClickListener() {
            @Override public void onClick(View v) {
                engine.moveLayer(by);
                done();
            }
        });
        b.setEnabled(usable);
        return b;
    }

    private static final class Thumbnail extends View {
        private final Document document;
        private final Layer layer;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF box = new RectF();

        Thumbnail(Context c, Document document, Layer layer) {
            super(c);
            this.document = document;
            this.layer = layer;
        }

        @Override protected void onDraw(Canvas c) {
            float scale = Math.min(getWidth() / (float) document.width, getHeight() / (float) document.height);
            box.set(0, 0, document.width * scale, document.height * scale);
            box.offset((getWidth() - box.width()) / 2, (getHeight() - box.height()) / 2);
            paint.setColor(document.paper);
            c.drawRect(box, paint);
            c.drawBitmap(layer.bitmap, null, box, paint);
        }
    }
}
