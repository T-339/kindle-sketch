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

    /** Frees the memory at once, for a drawing nobody else uses. */
    public void recycle() {
        for (Layer layer : layers) {
            layer.bitmap.recycle();
        }
    }

    public Layer activeLayer() {
        return layers.get(active);
    }

    /** What to join into one picture. Hidden layers never count. */
    public enum Look {
        /** Everything as it is on the screen. */
        AS_SHOWN,
        /** Imported pictures at full strength instead of faint. */
        STRONG_PICTURE,
        /** Only what was drawn, on paper. */
        DRAWING,
        /** Only what was drawn, with nothing behind it. */
        DRAWING_CLEAR
    }

    /** Whether an imported picture can be seen, so that the looks differ. */
    public boolean showsPicture() {
        for (Layer layer : layers) {
            if (layer.picture && layer.visible) {
                return true;
            }
        }
        return false;
    }

    /** One picture with paper and all visible layers. */
    public Bitmap flatten() {
        return flatten(Look.AS_SHOWN);
    }

    public Bitmap flatten(Look look) {
        Bitmap result = sheet();
        Canvas canvas = new Canvas(result);
        if (look != Look.DRAWING_CLEAR) {
            canvas.drawColor(paper);
        }
        Paint paint = new Paint();
        boolean pictures = look == Look.AS_SHOWN || look == Look.STRONG_PICTURE;
        for (Layer layer : layers) {
            if (layer.visible && (pictures || !layer.picture)) {
                boolean strong = layer.picture && look == Look.STRONG_PICTURE;
                paint.setAlpha(strong ? 255 : Math.round(layer.opacity * 255));
                canvas.drawBitmap(layer.bitmap, 0, 0, paint);
            }
        }
        return result;
    }

    /** A small version of the page; halving in steps keeps thin lines visible. */
    public Bitmap thumbnail() {
        Bitmap small = Bitmap.createBitmap(Math.max(1, width / 2), Math.max(1, height / 2), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(small);
        canvas.drawColor(paper);
        canvas.scale(small.getWidth() / (float) width, small.getHeight() / (float) height);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        for (Layer layer : layers) {
            if (layer.visible) {
                paint.setAlpha(Math.round(layer.opacity * 255));
                canvas.drawBitmap(layer.bitmap, 0, 0, paint);
            }
        }
        Bitmap result = Bitmap.createScaledBitmap(small, Math.max(1, width / 4), Math.max(1, height / 4), true);
        if (result != small) {
            small.recycle();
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
