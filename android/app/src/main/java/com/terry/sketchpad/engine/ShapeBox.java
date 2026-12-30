package com.terry.sketchpad.engine;

import org.json.JSONException;
import org.json.JSONObject;

/** The chosen shape and the grid. The grid is a guide: it is never part of a drawing. */
public final class ShapeBox {
    /** All of these fit the page of 1280 x 800 a whole number of times. */
    public static final int[] GRID_SIZES = {10, 20, 40, 80, 160};

    private Shape shape = Shape.LINE;
    private boolean active;             // otherwise the finger draws freely
    public boolean filled, regular;
    public boolean grid, snap = true;
    private int gridSize = 40;

    /** The last one used, also while drawing freely. */
    public Shape shape() { return shape; }
    public boolean active() { return active; }
    public int gridSize() { return gridSize; }

    public void choose(Shape s) {
        shape = s;
        active = true;
    }

    public void setActive(boolean on) {
        active = on;
    }

    public void setGridSize(int size) {
        for (int s : GRID_SIZES) {
            gridSize = s == size ? s : gridSize;
        }
    }

    /** Snapping to lines nobody can see would only be confusing. */
    public boolean snaps() {
        return grid && snap;
    }

    /** Moves a point to the nearest crossing of the grid, if that is wanted. */
    void toGrid(float[] p) {
        if (snaps()) {
            p[0] = Math.round(p[0] / gridSize) * gridSize;
            p[1] = Math.round(p[1] / gridSize) * gridSize;
        }
    }

    public String save() {
        try {
            return new JSONObject().put("shape", shape.name()).put("filled", filled).put("regular", regular)
                    .put("grid", grid).put("snap", snap).put("gridSize", gridSize).toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Takes over what save() wrote. The app always starts with free drawing. */
    public void restore(String saved) {
        try {
            JSONObject o = new JSONObject(saved);
            filled = o.optBoolean("filled");
            regular = o.optBoolean("regular");
            grid = o.optBoolean("grid");
            snap = o.optBoolean("snap", true);
            setGridSize(o.optInt("gridSize"));
            shape = Shape.valueOf(o.getString("shape"));
        } catch (JSONException | IllegalArgumentException damaged) {
            // Keep what was read so far.
        }
    }
}
