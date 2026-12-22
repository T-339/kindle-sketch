package com.terry.sketchpad.engine;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.util.SparseArray;

import java.util.ArrayDeque;

/**
 * Remembers what the picture looked like in the small squares each step
 * changed, instead of keeping whole copies of the picture.
 *
 * Use: begin(layer), willChange(area) before every change, then commit().
 */
public final class UndoHistory {
    private static final int TILE = 128;
    private static final int MAX_STEPS = 200;

    private static final class Step {
        final Layer layer;
        final SparseArray<int[]> tiles = new SparseArray<int[]>();
        int bytes;

        Step(Layer layer) {
            this.layer = layer;
        }
    }

    private final int maxBytes;
    private final ArrayDeque<Step> undo = new ArrayDeque<Step>();
    private final ArrayDeque<Step> redo = new ArrayDeque<Step>();
    private final int[] scratch = new int[TILE * TILE];
    private Step open;
    private int bytes;

    public UndoHistory(int maxBytes) {
        this.maxBytes = maxBytes;
    }

    public void begin(Layer layer) {
        if (open != null) {
            commit();
        }
        open = new Step(layer);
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
        Step step = open;
        open = null;
        if (step == null || step.tiles.size() == 0) {
            return;
        }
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

    /** Puts back everything since begin(). Returns the area to redraw. */
    public Rect rollBack() {
        Step step = open;
        open = null;
        return step == null ? new Rect() : swap(step);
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
        Rect area = swap(step);
        to.addLast(step);
        bytes += step.bytes;
        return area;
    }

    /** Exchanges the stored squares with those in the picture. */
    private Rect swap(Step step) {
        Bitmap b = step.layer.bitmap;
        Rect area = new Rect();
        step.bytes = 0;
        for (int i = 0; i < step.tiles.size(); i++) {
            int key = step.tiles.keyAt(i);
            int[] old = step.tiles.valueAt(i);
            int[] now = read(b, key);
            Rect r = place(b, key);
            int[] pixels = new int[r.width() * r.height()];
            PixelRuns.unpack(old, pixels);
            b.setPixels(pixels, 0, r.width(), r.left, r.top, r.width(), r.height());
            put(step, key, now);
            area.union(r);
        }
        return area;
    }

    private static void put(Step step, int key, int[] packed) {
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
