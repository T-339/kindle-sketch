package com.terry.sketchpad.engine;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;

/** Draws strokes into the active layer. Knows nothing about views or touch. */
public final class DrawingEngine implements StrokeSmoother.Sink {
    private static final int UNDO_BYTES = 16 * 1024 * 1024;

    public final Brush brush = new Brush();
    private Document document;
    private UndoHistory history;
    private final StrokeSmoother smoother = new StrokeSmoother(0.8f);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Canvas canvas = new Canvas();
    private final Path path = new Path();
    private final RectF bounds = new RectF();
    private final Rect dirty = new Rect();      // changed by the current call
    private boolean drawing;
    private int changes;

    public DrawingEngine(Document document) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setDocument(document);
    }

    public void setDocument(Document document) {
        this.document = document;
        history = new UndoHistory(UNDO_BYTES);
        drawing = false;
    }

    public Document document() { return document; }
    public boolean isDrawing() { return drawing; }
    public boolean canUndo() { return history.canUndo(); }
    public boolean canRedo() { return history.canRedo(); }
    /** Rises with every change; used to know whether saving is needed. */
    public int changes() { return changes; }

    /** All drawing methods return the canvas area that needs to be redrawn. */
    public Rect begin(float x, float y) {
        if (drawing) {
            finish(smoother.lastX(), smoother.lastY());
        }
        Layer layer = document.activeLayer();
        canvas.setBitmap(layer.bitmap);
        history.begin(layer);
        paint.setStrokeWidth(brush.size());
        paint.setColor(brush.color);
        paint.setXfermode(brush.eraser ? new PorterDuffXfermode(PorterDuff.Mode.CLEAR) : null);
        drawing = true;
        smoother.begin(x, y);
        dirty.setEmpty();
        curve(x, y, x, y, x + 0.01f, y);        // a dot, in case the finger does not move
        return dirty;
    }

    public Rect move(float x, float y) {
        dirty.setEmpty();
        if (drawing) {
            smoother.add(x, y, this);
        }
        return dirty;
    }

    public Rect finish(float x, float y) {
        dirty.setEmpty();
        if (drawing) {
            smoother.end(x, y, this);
            history.commit();
            drawing = false;
            changes++;
        }
        return dirty;
    }

    /** Ends the stroke where the last sample was, for when the touch is taken away. */
    public Rect finishEarly() {
        return finish(smoother.lastX(), smoother.lastY());
    }

    /** Takes back the unfinished stroke. */
    public Rect discard() {
        dirty.setEmpty();
        if (drawing) {
            drawing = false;
            dirty.set(history.rollBack());
        }
        return dirty;
    }

    @Override public void curve(float x0, float y0, float cx, float cy, float x1, float y1) {
        path.rewind();
        path.moveTo(x0, y0);
        path.quadTo(cx, cy, x1, y1);
        path.computeBounds(bounds, true);
        float margin = paint.getStrokeWidth() / 2 + 2;
        Rect area = new Rect((int) Math.floor(bounds.left - margin), (int) Math.floor(bounds.top - margin),
                (int) Math.ceil(bounds.right + margin), (int) Math.ceil(bounds.bottom + margin));
        history.willChange(area);
        canvas.drawPath(path, paint);
        dirty.union(area);
    }

    /**
     * Draws the last bit of line up to the finger, straight to the screen. The
     * smooth curve replaces it when the next sample arrives.
     */
    public void drawTail(Canvas screen) {
        if (drawing && !brush.eraser) {
            screen.drawLine(smoother.midX(), smoother.midY(), smoother.lastX(), smoother.lastY(), paint);
        }
    }

    /** Area covered by drawTail. */
    public void tailBounds(Rect out) {
        float m = paint.getStrokeWidth() / 2 + 2;
        out.set((int) Math.floor(Math.min(smoother.midX(), smoother.lastX()) - m),
                (int) Math.floor(Math.min(smoother.midY(), smoother.lastY()) - m),
                (int) Math.ceil(Math.max(smoother.midX(), smoother.lastX()) + m),
                (int) Math.ceil(Math.max(smoother.midY(), smoother.lastY()) + m));
    }

    public Rect undo() {
        return changed(history.undo());
    }

    public Rect redo() {
        return changed(history.redo());
    }

    /** Empties the active layer. Can be undone. */
    public Rect clear() {
        finishEarly();
        Layer layer = document.activeLayer();
        Rect all = new Rect(0, 0, document.width, document.height);
        history.begin(layer);
        history.willChange(all);
        layer.bitmap.eraseColor(0);
        history.commit();
        return changed(all);
    }

    private Rect changed(Rect area) {
        if (!area.isEmpty()) {
            changes++;
        }
        return area;
    }
}
