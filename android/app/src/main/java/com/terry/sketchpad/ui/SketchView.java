package com.terry.sketchpad.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import com.terry.sketchpad.engine.CutShape;
import com.terry.sketchpad.engine.Document;
import com.terry.sketchpad.engine.DrawingEngine;
import com.terry.sketchpad.engine.Layer;
import com.terry.sketchpad.engine.Effects;
import com.terry.sketchpad.input.Calibration;
import com.terry.sketchpad.input.StrokePointer;
import com.terry.sketchpad.input.TouchGuard;

/**
 * The page. One finger draws; two fingers move and zoom.
 *
 * Drawn in software on purpose: only the few pixels a stroke changed are
 * repainted, where the graphics chip would reload the whole page every time.
 */
public final class SketchView extends View implements StrokePointer.Listener {
    public interface Listener {
        /** Whether another finger is pressing a button now, so that a touch on the page is not meant. */
        boolean isUsingControls(long time);
        /** Returns true if this closed a panel; then a mere tap is not meant to draw. */
        boolean onTouchStarted();
        void onStrokeStarted();
        /** A stroke ended or was taken back. */
        void onDrawingChanged();
        /** The user tried to draw on a hidden or locked layer. */
        void onLayerClosed();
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
    private final Paint gridLine = new Paint();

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

    private Bitmap placed;                  // an imported picture being put into place
    private final Matrix place = new Matrix();
    private int placeFingers;
    private boolean tracing;                // it goes faintly behind the drawing
    private Layer moving;                   // the layer that is being moved, instead of an imported picture
    private final RectF content = new RectF();      // the part of it that shows
    private float lastAngle, twist;
    private boolean turning;
    private boolean watching;               // only looking: touches move the page but do not draw

    private final TouchGuard guard;
    private boolean ignoring;               // this touch, until every finger is lifted
    private Layer cutting;                  // the layer a figure is being cut out of
    private Bitmap mask;                    // what has been outlined so far, ALPHA_8
    private boolean cutAdds, anyCut;
    private CutShape cutShape = CutShape.FREE;
    private float middleX, middleY;         // of the shape being pulled up
    private final Path loop = new Path();
    private final RectF loopBounds = new RectF();
    private final Paint cutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public SketchView(Context context, DrawingEngine engine, Listener listener) {
        super(context);
        this.engine = engine;
        guard = new TouchGuard(Theme.dp(context, 100) / 100f);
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
        if (placed != null) {
            drawPlacing(c);
        } else if (cutting != null) {
            drawCutting(c);
        } else if (flat != null) {
            picture.setFilterBitmap(smooth);
            c.drawBitmap(flat, 0, 0, picture);
        } else {
            engine.drawPage(c, smooth);
        }
        c.restore();
        if (engine.shapes.grid && cutting == null) {
            drawGrid(c);
        }
    }

    /** On the screen and not on the page, so that the lines stay thin however far one zooms in. */
    private void drawGrid(Canvas c) {
        Document d = engine.document();
        int step = engine.shapes.gridSize();
        while (step * zoom < 7) {
            step *= 2;                  // closer together they would only be a grey haze
        }
        float right = left + d.width * zoom, bottom = top + d.height * zoom;
        gridLine.setColor(0x703F86D6);
        for (int x = step; x < d.width; x += step) {
            float at = Math.round(left + x * zoom);
            c.drawLine(at, top, at, bottom, gridLine);
        }
        for (int y = step; y < d.height; y += step) {
            float at = Math.round(top + y * zoom);
            c.drawLine(left, at, right, at, gridLine);
        }
    }

    /** Repaints a part of the page, plus where the loose end of the line is and was. */
    public void redraw(Rect pageArea) {
        rect.set(pageArea);
        engine.tailBounds(tail);
        rect.union(tail);
        rect.union(oldTail);
        oldTail.set(tail);
        if (!rect.isEmpty()) {
            repaint(rect);
        }
    }

    private void repaint(Rect pageArea) {
        mapped.set(pageArea);
        toScreen.mapRect(mapped);
        invalidate((int) Math.floor(mapped.left) - 1, (int) Math.floor(mapped.top) - 1,
                (int) Math.ceil(mapped.right) + 1, (int) Math.ceil(mapped.bottom) + 1);
    }

    // ----- touch -----

    @Override public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (picking) {
            if (action == MotionEvent.ACTION_DOWN) {
                Calibration.prepare(pointer, this);
            }
            pickAt(e, action);
            return true;
        }
        if (placed != null) {
            movePlaced(e, action);
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            ignoring = listener.isUsingControls(e.getEventTime());
        }
        if (ignoring) {
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            Calibration.prepare(pointer, this);
            guard.down(e.getEventTime(), e.getX(), e.getY(), getWidth(), getHeight());
            zooming = false;
            downX = e.getX();
            downY = e.getY();
            downTime = e.getEventTime();
            closing = listener.onTouchStarted();
        } else if (action == MotionEvent.ACTION_POINTER_DOWN && !zooming && wantsZoom(e)) {
            zooming = true;
            dropStroke();
        }
        if (zooming) {
            moveAndZoom(e, action);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                dropFlat();
            }
        } else if (!watching) {
            if (pointer.isDown() && action == MotionEvent.ACTION_MOVE) {
                int i = e.findPointerIndex(pointer.id());
                if (i >= 0) {
                    guard.move(e.getEventTime(), e.getX(i), e.getY(i));
                }
            } else if (pointer.isDown() && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)
                    && e.getPointerId(e.getActionIndex()) == pointer.id()
                    && guard.endsAsAccident(e.getEventTime(), e.getX(e.getActionIndex()), e.getY(e.getActionIndex()))) {
                dropStroke();
                ignoring = true;
                return true;
            }
            pointer.onTouchEvent(e);
        }
        return true;
    }

    private void dropStroke() {
        if (pointer.isDown()) {
            redraw(engine.discard());       // before cancel(), which would keep it
            pointer.cancel(SystemClock.uptimeMillis());
        }
    }

    /** A button is being pressed. A touch on the page that has not moved is then only a resting hand. */
    public void onControlTouched() {
        if (pointer.isDown() && guard.isDot()) {
            dropStroke();
            ignoring = true;
        }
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
        if (flat == null && cutting == null
                && (engine.document().layers.size() > 1 || engine.hasGhost())) {
            try {
                Bitmap b = engine.document().sheet();
                engine.drawPage(new Canvas(b), false);
                flat = b;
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

    /** For when the engine has been given another drawing. */
    public void documentChanged() {
        dropFlat();
        oldTail.setEmpty();
        fit();
    }

    // ----- putting an imported picture into place -----

    /** @param behind faintly behind the drawing, for tracing; otherwise in front of everything */
    public void startPlacing(Bitmap b, boolean behind) {
        endTouch();
        placed = b;
        tracing = behind;
        content.set(0, 0, b.getWidth(), b.getHeight());
        Document d = engine.document();
        float scale = Math.min(d.width / (float) b.getWidth(), d.height / (float) b.getHeight())
                * (behind ? 1 : 0.6f);
        place.setScale(scale, scale);
        place.postTranslate((d.width - b.getWidth() * scale) / 2, (d.height - b.getHeight() * scale) / 2);
        placeFingers = 0;
        fit();
    }

    /** Takes hold of what is already on a layer. Returns false if there is nothing on it. */
    public boolean startMoving(Layer layer) {
        endTouch();
        Rect used = Effects.used(layer.bitmap);
        if (used.isEmpty()) {
            return false;
        }
        placed = layer.bitmap;
        moving = layer;
        tracing = false;
        content.set(used);
        place.reset();
        placeFingers = 0;
        fit();
        return true;
    }

    /** A quarter turn to the right, still showing the whole picture. */
    public void turnPlaced() {
        findMiddle();
        place.postRotate(90, point[0], point[1]);
        invalidate();
    }

    public void mirrorPlaced() {
        findMiddle();
        place.postScale(-1, 1, point[0], point[1]);
        invalidate();
    }

    private void findMiddle() {
        Document d = engine.document();
        point[0] = tracing ? d.width / 2f : content.centerX();
        point[1] = tracing ? d.height / 2f : content.centerY();
        if (!tracing) {
            place.mapPoints(point);
        }
    }

    /** Whether touches only move and zoom the page. */
    public void setWatching(boolean on) {
        endTouch();
        watching = on;
    }

    public void setPlacement(Matrix m) {
        place.set(m);
        invalidate();
    }

    /** Where the picture is on the page. */
    public Matrix placement() {
        return new Matrix(place);
    }

    public void stopPlacing() {
        if (moving != null) {
            engine.setPreview(null, null, place, false);
        }
        placed = null;
        moving = null;
        invalidate();
    }

    private void drawPlacing(Canvas c) {
        Document d = engine.document();
        if (!tracing) {
            boolean still = placeFingers == 0;
            if (moving != null) {
                engine.setPreview(moving, placed, place, still);
            }
            engine.drawPage(c, smooth);
            if (moving == null) {
                picture.setFilterBitmap(still);
                picture.setAntiAlias(still);
                c.save();
                c.clipRect(0, 0, d.width, d.height);
                c.drawBitmap(placed, place, picture);
                c.restore();
                picture.setAntiAlias(false);
            }
            drawFrame(c);
            return;
        }
        c.clipRect(0, 0, d.width, d.height);
        c.drawColor(d.paper);
        picture.setFilterBitmap(placeFingers == 0);     // quick while moving, fine when still
        picture.setAlpha(170);
        c.drawBitmap(placed, place, picture);
        picture.setAlpha(255);
        engine.drawLayers(c, smooth);
    }

    private void drawFrame(Canvas c) {
        float[] p = {content.left, content.top, content.right, content.top,
                content.right, content.bottom, content.left, content.bottom};
        place.mapPoints(p);
        Path frame = new Path();
        frame.moveTo(p[0], p[1]);
        frame.lineTo(p[2], p[3]);
        frame.lineTo(p[4], p[5]);
        frame.lineTo(p[6], p[7]);
        frame.close();
        cutPaint.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < 2; i++) {               // two colours, to be seen on anything
            cutPaint.setStrokeWidth(Theme.dp(getContext(), i == 0 ? 4 : 2) / zoom);
            cutPaint.setColor(i == 0 ? 0xA0FFFFFF : Theme.ACCENT);
            c.drawPath(frame, cutPaint);
        }
    }

    /** Fingers always tremble a little, so a piece only turns once they clearly mean it. */
    private void twistPlaced(float angle, float px, float py) {
        float by = angle - lastAngle;
        by = by > 180 ? by - 360 : by < -180 ? by + 360 : by;
        twist += by;
        if (turning) {
            place.postRotate(by, px, py);
        } else if (Math.abs(twist) > 8) {
            turning = true;
        }
    }

    /** Nearly upright is meant to be upright. */
    private void straightenPlaced() {
        float[] v = new float[9];
        place.getValues(v);
        double angle = Math.toDegrees(Math.atan2(v[Matrix.MSKEW_Y], v[Matrix.MSCALE_X]));
        double off = angle - 90 * Math.round(angle / 90);
        if (turning && Math.abs(off) < 4) {
            findMiddle();
            place.postRotate((float) -off, point[0], point[1]);
        }
    }

    private void movePlaced(MotionEvent e, int action) {
        boolean over = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
        int fingers = over || action == MotionEvent.ACTION_POINTER_UP ? 0 : Math.min(2, e.getPointerCount());
        float x = e.getX(0), y = e.getY(0), spread = 1, angle = 0;
        if (fingers == 2) {
            spread = Math.max(10f, (float) Math.hypot(e.getX(1) - x, e.getY(1) - y));
            angle = (float) Math.toDegrees(Math.atan2(e.getY(1) - y, e.getX(1) - x));
            x = (x + e.getX(1)) / 2;
            y = (y + e.getY(1)) / 2;
        }
        if (fingers != placeFingers) {
            if (placeFingers == 2 && !tracing) {
                straightenPlaced();
            }
            turning = false;
            twist = 0;
        }
        if (action == MotionEvent.ACTION_MOVE && fingers == placeFingers) {
            Matrix before = new Matrix(place);
            toPage(lastMidX, lastMidY);
            float px = point[0], py = point[1];
            place.postScale(spread / lastSpread, spread / lastSpread, px, py);
            if (fingers == 2 && !tracing) {
                twistPlaced(angle, px, py);
            }
            place.postTranslate((x - lastMidX) / zoom, (y - lastMidY) / zoom);
            if (!placeIsUseful()) {
                place.set(before);
            }
        }
        placeFingers = fingers;
        lastSpread = spread;
        lastAngle = angle;
        lastMidX = x;
        lastMidY = y;
        invalidate();
    }

    /** Neither lost beyond the edge of the page nor absurdly small or large. */
    private boolean placeIsUseful() {
        Document d = engine.document();
        place.mapRect(mapped, content);
        float side = Math.max(mapped.width(), mapped.height());
        return side > Math.min(60, Math.max(content.width(), content.height()) / 2) && side < 12 * d.width
                && mapped.left < d.width - 40 && mapped.right > 40
                && mapped.top < d.height - 40 && mapped.bottom > 40;
    }

    // ----- cutting out a figure -----

    public void startCutting(Layer layer) {
        endTouch();
        Document d = engine.document();
        mask = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ALPHA_8);
        cutting = layer;
        cutAdds = true;
        cutShape = CutShape.FREE;
        anyCut = false;
        invalidate();
    }

    /** Whether the next loops add to the figure or take away from it. */
    public void setCutAdds(boolean adds) {
        cutAdds = adds;
    }

    public void setCutShape(CutShape shape) {
        endTouch();
        cutShape = shape;
    }

    public void clearCut() {
        mask.eraseColor(0);
        anyCut = false;
        invalidate();
    }

    public boolean hasCut() {
        return anyCut;
    }

    public Bitmap cutMask() {
        return mask;
    }

    public void stopCutting() {
        endTouch();
        cutting = null;
        mask = null;
        invalidate();
    }

    /** Only the layer in question, at full strength, so that its edges are easy to follow. */
    private void drawCutting(Canvas c) {
        Document d = engine.document();
        c.clipRect(0, 0, d.width, d.height);
        c.drawColor(d.paper);
        picture.setFilterBitmap(smooth);
        c.drawBitmap(cutting.bitmap, 0, 0, picture);
        cutPaint.setStyle(Paint.Style.FILL);
        cutPaint.setColor(0x90E53935);
        c.drawBitmap(mask, 0, 0, cutPaint);
        if (!loop.isEmpty()) {
            cutPaint.setStyle(Paint.Style.STROKE);
            cutPaint.setStrokeWidth(Theme.dp(getContext(), 4) / zoom);
            cutPaint.setColor(Color.BLACK);
            c.drawPath(loop, cutPaint);
            cutPaint.setStrokeWidth(Theme.dp(getContext(), 2) / zoom);
            cutPaint.setColor(cutAdds ? Color.WHITE : 0xFFFFC107);
            c.drawPath(loop, cutPaint);
        }
    }

    private void loopTo(float x, float y, boolean first) {
        toPage(x, y);
        float px = point[0], py = point[1];
        int around = 2 + (int) Math.ceil(Theme.dp(getContext(), 4) / zoom);
        if (cutShape != CutShape.FREE) {
            pullShape(px, py, around, first);
            return;
        }
        if (first) {
            loop.rewind();
            loop.moveTo(px, py);
            loopBounds.set(px, py, px, py);
        } else {
            loop.lineTo(px, py);
            loopBounds.union(px, py);
        }
        rect.set((int) Math.min(px, loopX) - around, (int) Math.min(py, loopY) - around,
                (int) Math.max(px, loopX) + around, (int) Math.max(py, loopY) + around);
        loopX = px;
        loopY = py;
        repaint(rect);
    }

    private float loopX, loopY;

    private void pullShape(float px, float py, int around, boolean first) {
        if (first) {
            middleX = px;
            middleY = py;
            loopBounds.set(px, py, px, py);
        }
        mapped.set(loopBounds);                     // what showed until now
        cutShape.outline(middleX, middleY, px, py, loop);
        loop.computeBounds(loopBounds, true);
        mapped.union(loopBounds);
        mapped.roundOut(rect);
        rect.inset(-around, -around);
        repaint(rect);
    }

    private void endLoop(boolean keep) {
        if (keep && Math.max(loopBounds.width(), loopBounds.height()) > 6) {     // not a mere tap
            loop.close();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            if (!cutAdds) {
                p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            }
            new Canvas(mask).drawPath(loop, p);
            anyCut |= cutAdds;
        }
        loop.rewind();
        invalidate();
    }

    /** The next touch picks a colour from the page instead of drawing. */
    public void startPicking() {
        endTouch();
        picking = true;
    }

    private void pickAt(MotionEvent e, int action) {
        toPage(pointer.correctX(e.getX(), e.getY()), pointer.correctY(e.getX(), e.getY()));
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
        if (cutting != null) {
            loopTo(x, y, true);
            return;
        }
        toPage(x, y);
        redraw(engine.begin(point[0], point[1]));
        if (engine.isDrawing()) {
            listener.onStrokeStarted();
        } else {
            listener.onLayerClosed();
        }
    }

    @Override public void onStrokeMove(long time, float x, float y, float pressure) {
        if (cutting != null) {
            loopTo(x, y, false);
            return;
        }
        closing &= Math.hypot(x - startX, y - startY) < Theme.dp(getContext(), 12);
        toPage(x, y);
        redraw(engine.move(point[0], point[1]));
    }

    @Override public void onStrokeUp(long time, float x, float y, float pressure) {
        if (cutting != null) {
            loopTo(x, y, false);
            endLoop(true);
            return;
        }
        toPage(x, y);
        redraw(closing ? engine.discard() : engine.finish(point[0], point[1]));
        listener.onDrawingChanged();
    }

    @Override public void onStrokeCancel(long time) {
        if (cutting != null) {
            endLoop(false);
            return;
        }
        redraw(engine.finishEarly());
        listener.onDrawingChanged();
    }
}
