package com.terry.sketchpad.engine;

import android.graphics.Color;

/** What the finger draws with. Sizes are in canvas pixels. */
public final class Brush {
    public static final float MIN_SIZE = 1f;
    public static final float MAX_SIZE = 120f;

    public int color = Color.rgb(0x20, 0x24, 0x2a);
    public boolean eraser;
    private float penSize = 5f;
    private float eraserSize = 40f;

    public float size() {
        return eraser ? eraserSize : penSize;
    }

    public void setSize(float size) {
        setSize(eraser, size);
    }

    public void setSize(boolean forEraser, float size) {
        float s = Math.max(MIN_SIZE, Math.min(MAX_SIZE, size));
        if (forEraser) {
            eraserSize = s;
        } else {
            penSize = s;
        }
    }

    public float size(boolean ofEraser) {
        return ofEraser ? eraserSize : penSize;
    }
}
