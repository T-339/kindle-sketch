package com.terry.sketchpad.engine;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.util.SparseArray;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Remembers what the picture looked like in the small squares each step
 * changed, instead of keeping whole copies of the picture.
 *
 * For pixels: begin(layer), willChange(area) before every change, then commit().
 * For adding, removing or moving layers: changeLayers().
 */
public final class UndoHistory {
    static final int TILE = 128;
    private static final int MAX_STEPS = 200;

    private abstract static class Step {
        int bytes;

        /** Exchanges what is stored with what is in the document. Returns the area to redraw. */
        abstract Rect swap();
    }

    private final class PixelStep extends Step {
        final Layer layer;
        final SparseArray<int[]> tiles = new SparseArray<int[]>();

        PixelStep(Layer layer) {
            this.layer = layer;
        }

        @Override Rect swap() {
            Bitmap b = layer.bitmap;
            Rect area = new Rect();
            bytes = 0;
            for (int i = 0; i < tiles.size(); i++) {
                int key = tiles.keyAt(i);
                int[] old = tiles.valueAt(i);
                int[] now = read(b, key);
                Rect r = place(b, key);
                int[] pixels = new int[r.width() * r.height()];
                PixelRuns.unpack(old, pixels);
                b.setPixels(pixels, 0, r.width(), r.left, r.top, r.width(), r.height());
                put(this, key, now);
                area.union(r);
            }
            layer.pixelsChanged();
            return area;
        }
    }

    /** Remembers which layers there were. A removed layer lives on in here. */
    private static final class LayersStep extends Step {
        final Document document;
        List<Layer> other;
        int otherActive;

        LayersStep(Document document, List<Layer> after, int active) {
            this.document = document;
            other = new ArrayList<Layer>(after);
            otherActive = active;
        }

        @Override Rect swap() {
            List<Layer> now = new ArrayList<Layer>(document.layers);
            int nowActive = document.active;
            document.layers.clear();
            document.layers.addAll(other);
            document.active = otherActive;
            other = now;
            otherActive = nowActive;
            bytes = 64;
            for (Layer l : other) {
                if (!document.layers.contains(l)) {
                    bytes += l.bitmap.getByteCount();
                }
            }
            return new Rect(0, 0, document.width, document.height);
        }
    }

    private final int maxBytes;
    private final ArrayDeque<Step> undo = new ArrayDeque<Step>();
    private final ArrayDeque<Step> redo = new ArrayDeque<Step>();
    private final int[] scratch = new int[TILE * TILE];
    private PixelStep open;
    private int bytes;

    public UndoHistory(int maxBytes) {
        this.maxBytes = maxBytes;
    }

    public void begin(Layer layer) {
        if (open != null) {
            commit();
        }
        open = new PixelStep(layer);
    }

    public void willChange(Rect area) {
        Bitmap b = open.layer.bitmap;
        int left = Math.max(0, area.left) / TILE, top = Math.max(0, area.top) / TILE;
        int right = Math.min(b.getWidth(), area.right), bottom = Math.min(b.getHeight(), area.bottom);
        for (int y = top; y * TILE < bottom; y++) {
            for (int x = left; x * TILE < right; x++) {
                int key = y << 16 | x;
                if (open.tiles.indexOfKey(key) < 0) {
                    put(open, key, read(b, key));
                }
            }
        }
    }

    public void commit() {
        PixelStep step = open;
        open = null;
        if (step == null || step.tiles.size() == 0) {
            return;
        }
        step.layer.pixelsChanged();
        remember(step);
    }

    /** Forgets the open step, for when nothing was changed after all. */
    public void abandon() {
        open = null;
    }

    /** Replaces the list of layers, as a step that can be undone. */
    public void changeLayers(Document document, List<Layer> after, int active) {
        commit();
        LayersStep step = new LayersStep(document, after, active);
        step.swap();
        remember(step);
    }

    /** Gives up the oldest step to free memory. Returns false if there is none. */
    public boolean dropOldest() {
        if (undo.isEmpty()) {
            return false;
        }
        bytes -= undo.removeFirst().bytes;
        return true;
    }

    private void remember(Step step) {
        for (Step gone : redo) {
            bytes -= gone.bytes;
        }
        redo.clear();
        undo.addLast(step);
        bytes += step.bytes;
        while (undo.size() > 1 && (bytes > maxBytes || undo.size() > MAX_STEPS)) {
            bytes -= undo.removeFirst().bytes;
        }
    }

    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }

    /** Returns the area to redraw, empty if there was nothing to undo. */
    public Rect undo() {
        return step(undo, redo);
    }

    public Rect redo() {
        return step(redo, undo);
    }

    private Rect step(ArrayDeque<Step> from, ArrayDeque<Step> to) {
        if (open != null) {
            commit();
        }
        if (from.isEmpty()) {
            return new Rect();
        }
        Step step = from.removeLast();
        bytes -= step.bytes;
        Rect area = step.swap();
        to.addLast(step);
        bytes += step.bytes;
        return area;
    }

    private static void put(PixelStep step, int key, int[] packed) {
        step.tiles.put(key, packed);
        step.bytes += packed.length * 4 + 32;
    }

    private int[] read(Bitmap b, int key) {
        Rect r = place(b, key);
        int[] pixels = new int[r.width() * r.height()];
        b.getPixels(pixels, 0, r.width(), r.left, r.top, r.width(), r.height());
        return PixelRuns.pack(pixels, scratch);
    }

    private static Rect place(Bitmap b, int key) {
        int left = (key & 0xffff) * TILE, top = (key >>> 16) * TILE;
        return new Rect(left, top, Math.min(b.getWidth(), left + TILE),
                Math.min(b.getHeight(), top + TILE));
    }
}
