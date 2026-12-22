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
        d.layers.add(new Layer(d.sheet(), "Layer 1"));
        return d;
    }

    /** A new empty bitmap of the page's size. */
    public Bitmap sheet() {
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
    }

    public Layer activeLayer() {
        return layers.get(active);
    }

    /** One picture with paper and all visible layers. */
    public Bitmap flatten() {
        Bitmap result = sheet();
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

    /** The colour seen at a point of the page. */
    public int colorAt(int x, int y) {
        if (x < 0 || y < 0 || x >= width || y >= height) {
            return paper;
        }
        float r = Color.red(paper), g = Color.green(paper), b = Color.blue(paper);
        for (Layer layer : layers) {
            if (layer.visible) {
                int c = layer.bitmap.getPixel(x, y);
                float a = Color.alpha(c) / 255f * layer.opacity;
                r += (Color.red(c) - r) * a;
                g += (Color.green(c) - g) * a;
                b += (Color.blue(c) - b) * a;
            }
        }
        return Color.rgb(Math.round(r), Math.round(g), Math.round(b));
    }
}
