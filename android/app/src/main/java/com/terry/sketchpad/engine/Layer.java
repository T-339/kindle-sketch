package com.terry.sketchpad.engine;

import android.graphics.Bitmap;

/** One transparent sheet of the drawing. */
public final class Layer {
    public final Bitmap bitmap;     // ARGB_8888, mutable
    public String name;
    public float opacity = 1f;
    public boolean visible = true;
    public boolean locked;          // cannot be drawn on
    public boolean picture;         // imported, to trace or draw over; not part of the user's own drawing

    private int version;            // rises whenever the pixels change
    private int savedVersion = -1;
    private byte[] savedPng;        // the pixels of savedVersion, ready for the file

    public Layer(Bitmap bitmap, String name) {
        this.bitmap = bitmap;
        this.name = name;
    }

    public synchronized void pixelsChanged() {
        version++;
        savedPng = null;
    }

    public synchronized int version() {
        return version;
    }

    /** The pixels as PNG if they have not changed since they were last saved, else null. */
    public synchronized byte[] savedPng() {
        return savedVersion == version ? savedPng : null;
    }

    /** Called by the saving thread, which may finish after the pixels changed again. */
    public synchronized void setSavedPng(int ofVersion, byte[] png) {
        if (ofVersion == version) {
            savedVersion = ofVersion;
            savedPng = png;
        }
    }
}
