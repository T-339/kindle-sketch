package com.terry.sketchpad.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import com.terry.sketchpad.engine.Document;
import com.terry.sketchpad.engine.DrawingEngine;
import com.terry.sketchpad.input.StrokePointer;

/**
 * The page. One finger draws; two fingers move and zoom.
 *
 * Drawn in software on purpose: only the few pixels a stroke changed are
 * repainted, where the graphics chip would reload the whole page every time.
 */
public final class SketchView extends View implements StrokePointer.Listener {
    public interface Listener {
        /** Returns true if this closed a panel; then a mere tap is not meant to draw. */
        boolean onTouchStarted();
        void onStrokeStarted();
        /** A stroke ended or was taken back. */
        void onDrawingChanged();
        /** The user tried to draw on a hidden layer. */
        void onLayerHidden();
        /** While picking a colour; last is true when the finger is lifted. */
        void onColorPicked(int color, boolean last);
    }

    private static final float MIN_ZOOM = 0.5f, MAX_ZOOM = 8f;
    /** A second finger this soon after the first means "zoom", not "palm". */
    private static final int ZOOM_START_MS = 250;

    private final DrawingEngine engine;
    private final Listener listener;
    private final StrokePointer pointer = new StrokePointer(this);
    private final Matrix toScreen = new Matrix();
    private final Matrix toPage = new Matrix();
    private final Paint picture = new Paint();
    private final float[] point = new float[2];
    private final RectF mapped = new RectF();
    private final Rect rect = new Rect();
    private final Rect tail = new Rect();
    private final Rect oldTail = new Rect();

    private float zoom = 1f, left, top;     // page position on the screen
    private boolean fitted;
    private boolean zooming;                // two fingers are, or were, down
    private float downX, downY;
    private long downTime;
    private float lastSpread, lastMidX, lastMidY;
    private Bitmap flat;                    // all layers in one, only while moving the page
    private boolean smooth;                 // soften pixels at the current zoom
    private boolean picking;
    private boolean closing;                // this touch closed a panel and has not moved far yet
    private float startX, startY;

    public SketchView(Context context, DrawingEngine engine, Listener listener) {
        super(context);
        this.engine = engine;
        this.listener = listener;
    }

    public float zoom() {
        return zoom;
    }

    /** Shows the whole page, centred. */
    public void fit() {
        Document d = engine.document();
        if (getWidth() == 0 || getHeight() == 0) {
            return;
        }
        zoom = Math.min(getWidth() / (float) d.width, getHeight() / (float) d.height);
        left = Math.round((getWidth() - d.width * zoom) / 2);
        top = Math.round((getHeight() - d.height * zoom) / 2);
        fitted = true;
        applyPosition();
    }

    private void applyPosition() {
        toScreen.setScale(zoom, zoom);
        toScreen.postTranslate(left, top);
        toScreen.invert(toPage);
        smooth = zoom != 1f && zoom < 4f;       // from 4x on, show clean pixels
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        if (fitted || oldW == 0) {
            fit();
        }
    }

    // ----- painting -----

    @Override protected void onDraw(Canvas c) {
        c.drawColor(Theme.DESK);
        c.save();
        c.concat(toScreen);
        if (flat != null) {
            picture.setFilterBitmap(smooth);
            c.drawBitmap(flat, 0, 0, picture);
        } else {
            engine.drawPage(c, smooth);
        }
        c.restore();
    }

    /** Repaints a part of the page, plus where the loose end of the line is and was. */
    public void redraw(Rect pageArea) {
        rect.set(pageArea);
        engine.tailBounds(tail);
        rect.union(tail);
        rect.union(oldTail);
        oldTail.set(tail);
        if (rect.isEmpty()) {
            return;
        }
        mapped.set(rect);
        toScreen.mapRect(mapped);
        invalidate((int) Math.floor(mapped.left) - 1, (int) Math.floor(mapped.top) - 1,
                (int) Math.ceil(mapped.right) + 1, (int) Math.ceil(mapped.bottom) + 1);
    }

    // ----- touch -----

    @Override public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (picking) {
            pickAt(e, action);
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            zooming = false;
            downX = e.getX();
            downY = e.getY();
            downTime = e.getEventTime();
            closing = listener.onTouchStarted();
        } else if (action == MotionEvent.ACTION_POINTER_DOWN && !zooming && wantsZoom(e)) {
            zooming = true;
            if (pointer.isDown()) {
                redraw(engine.discard());       // before cancel(), which would keep it
                pointer.cancel(e.getEventTime());
            }
        }
        if (zooming) {
            moveAndZoom(e, action);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                dropFlat();
            }
        } else {
            pointer.onTouchEvent(e);
        }
        return true;
    }

    private boolean wantsZoom(MotionEvent e) {
        if (!pointer.isDown()) {
            return true;
        }
        float dx = e.getX(0) - downX, dy = e.getY(0) - downY;
        float slop = Theme.dp(getContext(), 24);
        return e.getEventTime() - downTime < ZOOM_START_MS && dx * dx + dy * dy < slop * slop;
    }

    private void moveAndZoom(MotionEvent e, int action) {
        if (e.getPointerCount() < 2) {
            return;
        }
        float x0 = e.getX(0), y0 = e.getY(0), x1 = e.getX(1), y1 = e.getY(1);
        float midX = (x0 + x1) / 2, midY = (y0 + y1) / 2;
        float spread = Math.max(10f, (float) Math.hypot(x1 - x0, y1 - y0));
        if (action == MotionEvent.ACTION_MOVE && lastSpread > 0) {
            makeFlat();
            float z = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom * spread / lastSpread));
            left = midX - (lastMidX - left) * z / zoom;
            top = midY - (lastMidY - top) * z / zoom;
            zoom = z;
            keepInReach();
            fitted = false;
            applyPosition();
        }
        // When a finger joins or leaves, start measuring afresh so the page does not jump.
        lastSpread = action == MotionEvent.ACTION_POINTER_UP ? 0 : spread;
        lastMidX = midX;
        lastMidY = midY;
    }

    /** Joining the layers once is far quicker than on every step of a zoom. */
    private void makeFlat() {
        if (flat == null && engine.document().layers.size() > 1) {
            try {
                flat = engine.document().flatten();
            } catch (OutOfMemoryError e) {
                flat = null;        // slower, but it works
            }
        }
    }

    private void dropFlat() {
        if (flat != null) {
            flat.recycle();
            flat = null;
            invalidate();
        }
    }

    /** The next touch picks a colour from the page instead of drawing. */
    public void startPicking() {
        endTouch();
        picking = true;
    }

    private void pickAt(MotionEvent e, int action) {
        toPage(e.getX(), e.getY());
        int color = engine.document().colorAt((int) Math.floor(point[0]), (int) Math.floor(point[1]));
        if (action == MotionEvent.ACTION_CANCEL) {
            picking = false;
        } else {
            picking = action != MotionEvent.ACTION_UP;
            listener.onColorPicked(color, !picking);
        }
    }

    /** At least a quarter of the screen always shows the page. */
    private void keepInReach() {
        float w = engine.document().width * zoom, h = engine.document().height * zoom;
        float mx = Math.min(w, getWidth()) / 2, my = Math.min(h, getHeight()) / 2;
        left = Math.max(mx - w, Math.min(getWidth() - mx, left));
        top = Math.max(my - h, Math.min(getHeight() - my, top));
    }

    /** Called when the app is left or a dialog takes over. */
    public void endTouch() {
        pointer.cancel(SystemClock.uptimeMillis());
        dropFlat();
    }

    private void toPage(float x, float y) {
        point[0] = x;
        point[1] = y;
        toPage.mapPoints(point);
    }

    @Override public void onStrokeDown(long time, float x, float y, float pressure) {
        startX = x;
        startY = y;
        toPage(x, y);
        redraw(engine.begin(point[0], point[1]));
        if (engine.isDrawing()) {
            listener.onStrokeStarted();
        } else {
            listener.onLayerHidden();
        }
    }

    @Override public void onStrokeMove(long time, float x, float y, float pressure) {
        closing &= Math.hypot(x - startX, y - startY) < Theme.dp(getContext(), 12);
        toPage(x, y);
        redraw(engine.move(point[0], point[1]));
    }

    @Override public void onStrokeUp(long time, float x, float y, float pressure) {
        toPage(x, y);
        redraw(closing ? engine.discard() : engine.finish(point[0], point[1]));
        listener.onDrawingChanged();
    }

    @Override public void onStrokeCancel(long time) {
        redraw(engine.finishEarly());
        listener.onDrawingChanged();
    }
}
