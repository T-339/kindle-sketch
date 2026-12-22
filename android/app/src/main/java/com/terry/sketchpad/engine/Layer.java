package com.terry.sketchpad.engine;

import android.graphics.Bitmap;

/** One transparent sheet of the drawing. */
public final class Layer {
    public final Bitmap bitmap;     // ARGB_8888, mutable
    public String name;
    public float opacity = 1f;
    public boolean visible = true;

    public Layer(Bitmap bitmap, String name) {
        this.bitmap = bitmap;
        this.name = name;
    }
}
