package com.terry.sketchpad.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.terry.sketchpad.engine.Shape;
import com.terry.sketchpad.engine.ShapeBox;

/** Lines, shapes and the grid. */
public final class ShapePanel {
    public interface Listener {
        void onShapesChanged();
    }

    private static final int WIDTH = 372;       // six buttons of 62

    private final Context context;
    private final ShapeBox box;
    private final Listener listener;
    private final LinearLayout root;

    public ShapePanel(Context c, ShapeBox box, Listener listener) {
        context = c;
        this.box = box;
        this.listener = listener;
        root = Panels.panel(c, null);
        rebuild();
    }

    public View view() {
        return root;
    }

    public static IconButton.Icon icon(Shape s) {
        switch (s) {
            case ARROW: return IconButton.Icon.ARROW_LINE;
            case RECTANGLE: return IconButton.Icon.RECTANGLE;
            case ELLIPSE: return IconButton.Icon.ELLIPSE;
            case TRIANGLE: return IconButton.Icon.TRIANGLE;
            default: return IconButton.Icon.LINE;
        }
    }

    private void changed() {
        rebuild();
        listener.onShapesChanged();
    }

    private void rebuild() {
        root.removeAllViews();
        root.addView(Panels.heading(context, box.active() ? box.shape().label : "Free drawing"));
        LinearLayout kinds = new LinearLayout(context);
        kind(kinds, IconButton.Icon.PEN, "Free drawing", null);
        for (Shape s : Shape.values()) {
            kind(kinds, icon(s), s.label, s);
        }
        root.addView(kinds);
        Panels.addSwitch(root, "Filled", "For rectangles, ellipses and triangles", box.filled, WIDTH,
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                box.filled = !box.filled;
                changed();
            }
        });
        Panels.addSwitch(root, "Perfect shapes", "Circles, squares, and lines at tidy angles", box.regular, WIDTH,
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                box.regular = !box.regular;
                changed();
            }
        });
        TextView grid = Panels.heading(context, "Grid");
        grid.setPadding(0, Theme.dp(context, 14), 0, Theme.dp(context, 4));
        root.addView(grid);
        Panels.addSwitch(root, "Show grid lines", "Only a guide, never in the saved picture", box.grid, WIDTH,
                new View.OnClickListener() {
            @Override public void onClick(View v) {
                box.grid = !box.grid;
                changed();
            }
        });
        if (box.grid) {
            sizes();
            Panels.addSwitch(root, "Snap to the grid", "Lines and shapes begin and end on it", box.snap, WIDTH,
                    new View.OnClickListener() {
                @Override public void onClick(View v) {
                    box.snap = !box.snap;
                    changed();
                }
            });
        }
    }

    private void kind(LinearLayout row, IconButton.Icon icon, String name, final Shape s) {
        IconButton b = new IconButton(context, icon, name, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (s == null) {
                    box.setActive(false);
                } else {
                    box.choose(s);
                }
                changed();
            }
        });
        b.setChosen(s == null ? !box.active() : box.active() && box.shape() == s);
        row.addView(b, new LinearLayout.LayoutParams(Theme.dp(context, WIDTH / 6), Theme.dp(context, 56)));
    }

    private void sizes() {
        LinearLayout row = new LinearLayout(context);
        for (final int size : ShapeBox.GRID_SIZES) {
            TextView b = Theme.smallButton(context, String.valueOf(size), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    box.setGridSize(size);
                    changed();
                }
            });
            b.setContentDescription("Squares of " + size);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, 0, 0, 0);
            if (size == box.gridSize()) {
                b.setBackground(Theme.pressable(context, Theme.ACCENT, Theme.PRESSED));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Theme.dp(context, 44), 1);
            lp.setMargins(Theme.dp(context, 3), Theme.dp(context, 4), Theme.dp(context, 3), Theme.dp(context, 4));
            row.addView(b, lp);
        }
        root.addView(row, new LinearLayout.LayoutParams(Theme.dp(context, WIDTH), -2));
    }
}
