package com.terry.sketchpad.engine;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import java.util.ArrayList;
import java.util.List;

/** A drawing: paper with layers on top. */
public final class Document {
    public static final int DEFAULT_WIDTH = 1280;
    public static final int DEFAULT_HEIGHT = 800;

    public final int width;
    public final int height;
    public final List<Layer> layers = new ArrayList<Layer>();   // bottom first
    public int active;
    public int paper = Color.WHITE;
    public long created = System.currentTimeMillis();

    public Document(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public static Document blank() {
        Document d = new Document(DEFAULT_WIDTH, DEFAULT_HEIGHT);
        d.layers.add(new Layer(Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888),
                "Layer 1"));
        return d;
    }

    public Layer activeLayer() {
        return layers.get(active);
    }

    /** Copies everything, so that saving can go on while drawing continues. */
    public Document snapshot() {
        Document d = new Document(width, height);
        d.active = active;
        d.paper = paper;
        d.created = created;
        for (Layer layer : layers) {
            Layer copy = new Layer(layer.bitmap.copy(Bitmap.Config.ARGB_8888, false), layer.name);
            copy.opacity = layer.opacity;
            copy.visible = layer.visible;
            d.layers.add(copy);
        }
        return d;
    }

    /** One picture with paper and all visible layers. */
    public Bitmap flatten() {
        Bitmap result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        canvas.drawColor(paper);
        Paint paint = new Paint();
        for (Layer layer : layers) {
            if (layer.visible) {
                paint.setAlpha(Math.round(layer.opacity * 255));
                canvas.drawBitmap(layer.bitmap, 0, 0, paint);
            }
        }
        return result;
    }
}
