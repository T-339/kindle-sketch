package com.terry.sketchpad.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.SparseArray;
import android.view.MotionEvent;
import android.view.View;

import com.terry.sketchpad.input.Calibration;
import com.terry.sketchpad.input.InkTrail;
import com.terry.sketchpad.input.Pinch;
import com.terry.sketchpad.input.StrokePointer;
import com.terry.sketchpad.net.BridgeClient;
import com.terry.sketchpad.net.PictureSink;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * The surface of tablet mode. Shows the live picture of the PC and sends what
 * the finger does: strokes when the pen is down, cursor moves and clicks when not.
 * Two fingers zoom and move the page.
 */
public final class TabletSurface extends View implements StrokePointer.Listener, Pinch.Listener, PictureSink {
    public static final int BACK = Color.rgb(0x12, 0x16, 0x1b);
    private static final long TAP_MS = 350, DOUBLE_TAP_MS = 450, STALE_INK_MS = 2000;
    private static final long SECOND_FINGER_MS = 150;

    private final BridgeClient client;
    private final StrokePointer pointer = new StrokePointer(this);
    private final Pinch pinch;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scaled = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Path path = new Path();
    private final RectF area = new RectF(0, 0, 1, 1), place = new RectF();
    private final InkTrail ink = new InkTrail();
    private boolean active;                 // the PC acts on touches

    // The finger. Only used on the UI thread.
    private boolean pen = true;             // touching draws; otherwise it moves the cursor
    private boolean stroking;               // a stroke is being sent
    private boolean mayBeTap;
    // The first moment of a stroke is kept back: it may turn out to be the first finger of a
    // pinch, and that must not leave a dot on the PC. The line on the tablet does show at once.
    private final List<float[]> heldBack = new ArrayList<float[]>();
    private final List<Long> heldBackAt = new ArrayList<Long>();
    private final Runnable sendHeldBack = new Runnable() {
        @Override public void run() {
            sendHeldBack();
        }
    };
    private float pinchX, pinchY;
    private float x, y, downX, downY;
    private long downAt, clickAt;
    private float clickX, clickY;
    private boolean wantWindow, showsWindow;

    // The picture. Written by the network thread, so guarded by this lock.
    private final Object pictureLock = new Object();
    private final SparseArray<Bitmap> scratch = new SparseArray<Bitmap>();
    private final float[] part = {0, 0, 1, 1};
    private Bitmap picture;
    private boolean complete;               // the first picture of this size has arrived
    private int cursorX = -1, cursorY = -1;
    private int dirtyLeft, dirtyTop, dirtyRight, dirtyBottom;

    public TabletSurface(Context context, BridgeClient client) {
        super(context);
        this.client = client;
        pinch = new Pinch(this, Theme.dp(context, 24), Theme.dp(context, 10));
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setStatus(boolean active, float[] part) {
        this.active = active;
        area.set(part[0], part[1], part[2], part[3]);
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        client.setSurfaceSize(w, h);
    }

    // ----- the pen button -----

    /** May be called while the finger is on the glass: then drawing starts or ends right there. */
    public void setPen(boolean down) {
        if (pen == down) {
            return;
        }
        pen = down;
        mayBeTap = false;
        if (pointer.isDown()) {             // not so during a pinch
            long now = SystemClock.uptimeMillis();
            if (down) {
                startStroke(now);
            } else {
                endStroke(now);
            }
        }
        invalidate();
    }

    /** Shows the whole program or only the page. Waits until the finger is lifted. */
    public void showWindow(boolean window) {
        wantWindow = window;
        if (!pointer.isDown()) {
            switchView();
        }
    }

    private void switchView() {
        if (wantWindow != showsWindow) {
            showsWindow = wantWindow;
            ink.clear();
            client.showWindow(showsWindow);
        }
    }

    // ----- drawing -----

    @Override protected void onDraw(Canvas c) {
        c.drawColor(BACK);
        float w = getWidth(), h = getHeight(), dp = Theme.dp(getContext(), 1);
        float ringX = -1, ringY = -1;
        boolean shown;
        synchronized (pictureLock) {
            shown = picture != null;
            if (shown) {
                place(place);
                if (Math.abs(place.width() - picture.getWidth()) < 3
                        && Math.abs(place.height() - picture.getHeight()) < 3) {
                    c.drawBitmap(picture, Math.round(place.left), Math.round(place.top), null);
                } else {
                    c.drawBitmap(picture, null, place, scaled);
                }
                if (cursorX >= 0) {
                    ringX = place.left + (cursorX + 0.5f) * place.width() / picture.getWidth();
                    ringY = place.top + (cursorY + 0.5f) * place.height() / picture.getHeight();
                }
            }
        }
        if (!shown) {
            line.setStrokeWidth(dp * 2);
            line.setColor(active ? Theme.ACCENT : Theme.PRESSED);
            c.drawRect(area.left * w + dp, area.top * h + dp, area.right * w - dp, area.bottom * h - dp, line);
        }
        drawInk(c, dp, shown);
        if (!pen) {
            if (pointer.isDown()) {         // the finger is ahead of the PC's cursor
                ringX = x;
                ringY = y;
            }
            if (ringX >= 0) {
                drawCursor(c, ringX, ringY, dp);
            }
        }
    }

    private void drawInk(Canvas c, float dp, boolean over) {
        if (ink.size() == 0) {
            return;
        }
        path.rewind();
        for (int i = 0; i < ink.size(); i++) {
            if (ink.startsStroke(i)) {
                path.moveTo(ink.x(i), ink.y(i));
                path.lineTo(ink.x(i) + 0.01f, ink.y(i));
            } else {
                path.lineTo(ink.x(i), ink.y(i));
            }
        }
        line.setStrokeWidth(dp * 3);
        line.setColor(!active ? 0xFF3A4450 : over ? 0xC02F9E78 : 0xFF6E8093);
        c.drawPath(path, line);
    }

    /** Long arms, so that it can be seen around a fingertip. Two colours show on any page. */
    private void drawCursor(Canvas c, float cx, float cy, float dp) {
        for (int i = 0; i < 2; i++) {
            line.setColor(i == 0 ? 0xA0000000 : 0xFFFFFFFF);
            line.setStrokeWidth((i == 0 ? 4 : 1.8f) * dp);
            c.drawCircle(cx, cy, 9 * dp, line);
            c.drawLine(cx - 40 * dp, cy, cx - 14 * dp, cy, line);
            c.drawLine(cx + 14 * dp, cy, cx + 40 * dp, cy, line);
            c.drawLine(cx, cy - 40 * dp, cx, cy - 14 * dp, line);
            c.drawLine(cx, cy + 14 * dp, cx, cy + 40 * dp, line);
        }
    }

    private void repaintAround(float ax, float ay, float bx, float by, int margin) {
        int m = Theme.dp(getContext(), margin);
        invalidate((int) Math.min(ax, bx) - m, (int) Math.min(ay, by) - m,
                (int) Math.max(ax, bx) + m, (int) Math.max(ay, by) + m);
    }

    // ----- the finger -----

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            Calibration.prepare(pointer, this);
        }
        if (!pinch.onTouchEvent(e)) {
            pointer.onTouchEvent(e);
        }
        return true;
    }

    @Override public boolean mayPinch() {
        return client.canZoom() && (!stroking || !heldBack.isEmpty());
    }

    @Override public void onTwoFingers(long time) {
        if (stroking) {
            ink.dropLastStroke();
            forgetHeldBack();
        }
        pointer.cancel(time);
        if (hasPicture()) {
            ink.clear();                    // it would stay behind when the picture changes
        }
        invalidate();
    }

    @Override public void onDragStart(long time, float px, float py) {
        x = px;
        y = py;
        client.panStart(time, unitX(), unitY());
    }

    @Override public void onDrag(long time, float px, float py) {
        x = px;
        y = py;
        client.pan(time, unitX(), unitY());
    }

    @Override public void onDragEnd(long time) {
        client.panEnd(time, unitX(), unitY());
    }

    @Override public void onPinchStart(long time, float px, float py) {
        x = px;
        y = py;
        pinchX = unitX();
        pinchY = unitY();
        client.zoomStart(time, pinchX, pinchY);
    }

    @Override public void onPinch(long time, float scale) {
        client.zoom(time, pinchX, pinchY, scale);
    }

    private void forgetHeldBack() {
        removeCallbacks(sendHeldBack);
        heldBack.clear();
        heldBackAt.clear();
    }

    private void holdBack(long time, float pressure) {
        heldBack.add(new float[]{unitX(), unitY(), pressure});
        heldBackAt.add(time);
    }

    private void sendHeldBack() {
        for (int i = 0; i < heldBack.size(); i++) {
            float[] p = heldBack.get(i);
            if (i == 0) {
                client.down(heldBackAt.get(i), p[0], p[1], p[2]);
            } else {
                client.move(heldBackAt.get(i), p[0], p[1], p[2]);
            }
        }
        forgetHeldBack();
    }

    public void endTouch() {
        pinch.cancel(SystemClock.uptimeMillis());
        pointer.cancel(SystemClock.uptimeMillis());
    }

    private float unitX() {
        return Math.max(0f, Math.min(1f, x / getWidth()));
    }

    private float unitY() {
        return Math.max(0f, Math.min(1f, y / getHeight()));
    }

    private void startStroke(long time) {
        stroking = true;
        if (hasPicture()) {
            ink.removeUntil(time - STALE_INK_MS);
        } else {
            ink.clear();                    // without a picture the last stroke stays as a trace
        }
        forgetHeldBack();
        holdBack(time, 1f);
        if (client.canZoom()) {
            postDelayed(sendHeldBack, SECOND_FINGER_MS);
        } else {
            sendHeldBack();
        }
        ink.add(x, y, time, true);
        invalidate();
    }

    private void endStroke(long time) {
        if (stroking) {
            stroking = false;
            sendHeldBack();
            client.up(time, unitX(), unitY(), 1f);
        }
    }

    @Override public void onStrokeDown(long time, float px, float py, float pressure) {
        x = downX = px;
        y = downY = py;
        downAt = time;
        mayBeTap = !pen;
        if (pen) {
            startStroke(time);
        } else {
            client.hover(time, unitX(), unitY());
            invalidate();
        }
    }

    @Override public void onStrokeMove(long time, float px, float py, float pressure) {
        float oldX = x, oldY = y;
        x = px;
        y = py;
        if (stroking) {
            if (heldBack.isEmpty()) {
                client.move(time, unitX(), unitY(), pressure);
            } else {
                holdBack(time, pressure);
                float[] start = heldBack.get(0);
                if (Math.hypot(unitX() - start[0], (unitY() - start[1]) * getHeight() / getWidth())
                        * getWidth() > Theme.dp(getContext(), 6)) {
                    sendHeldBack();         // a line, not a finger waiting for the other one
                }
            }
            ink.add(x, y, time, false);
            repaintAround(oldX, oldY, x, y, 4);
        } else {
            mayBeTap &= Math.hypot(x - downX, y - downY) < Theme.dp(getContext(), 12);
            client.hover(time, unitX(), unitY());
            repaintAround(oldX, oldY, x, y, 44);
        }
    }

    @Override public void onStrokeUp(long time, float px, float py, float pressure) {
        onStrokeMove(time, px, py, pressure);
        if (stroking) {
            endStroke(time);
        } else if (mayBeTap && time - downAt < TAP_MS) {
            click(time);
        }
        switchView();
        invalidate();
    }

    private void click(long time) {
        x = downX;                          // a finger rolls a little when it is lifted
        y = downY;
        if (time - clickAt < DOUBLE_TAP_MS
                && Math.hypot(x - clickX, y - clickY) < Theme.dp(getContext(), 24)) {
            x = clickX;                     // Windows wants both halves of a double click together
            y = clickY;
        }
        clickAt = time;
        clickX = x;
        clickY = y;
        client.click(time, unitX(), unitY());
    }

    @Override public void onStrokeCancel(long time) {
        stroking = false;
        forgetHeldBack();
        client.cancel(time);
        switchView();
        invalidate();
    }

    // ----- the picture, on the network thread -----

    private boolean hasPicture() {
        synchronized (pictureLock) {
            return picture != null;
        }
    }

    private void place(RectF out) {
        out.set(part[0] * getWidth(), part[1] * getHeight(), part[2] * getWidth(), part[3] * getHeight());
    }

    @Override public void newPicture(int width, int height) {
        synchronized (pictureLock) {
            if (picture == null || picture.getWidth() != width || picture.getHeight() != height) {
                picture = null;             // let the old one go before asking for more
                scratch.clear();
                try {
                    // Not 565: Android 4.4 turns white into pale green when it enlarges that.
                    picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                } catch (OutOfMemoryError e) {
                    throw new IllegalStateException("no memory for the picture");
                }
            }
            picture.eraseColor(BACK);
            complete = false;
        }
    }

    @Override public void piece(int px, int py, int width, int height, byte[] pixels) {
        synchronized (pictureLock) {
            if (picture == null) {
                return;
            }
            // Bytes can only be put into a whole bitmap, so they go through a small one.
            int key = width << 12 | height;
            Bitmap small = scratch.get(key);
            if (small == null) {
                small = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565);
                scratch.put(key, small);
            }
            small.copyPixelsFromBuffer(ByteBuffer.wrap(pixels, 0, width * height * 2).slice());
            new Canvas(picture).drawBitmap(small, px, py, null);
            if (dirtyRight == 0) {
                dirtyLeft = px;
                dirtyTop = py;
            }
            dirtyLeft = Math.min(dirtyLeft, px);
            dirtyTop = Math.min(dirtyTop, py);
            dirtyRight = Math.max(dirtyRight, px + width);
            dirtyBottom = Math.max(dirtyBottom, py + height);
        }
    }

    @Override public void pictureDone(float[] newPart, int newCursorX, int newCursorY, long penMs) {
        final long drawn = client.penTime(penMs);
        synchronized (pictureLock) {
            if (picture == null) {
                return;
            }
            boolean moved = !java.util.Arrays.equals(part, newPart);
            System.arraycopy(newPart, 0, part, 0, 4);
            if (!complete || moved || newCursorX != cursorX || newCursorY != cursorY) {
                postInvalidate();
            } else if (dirtyRight > 0) {
                RectF r = new RectF();
                place(r);
                float sx = r.width() / picture.getWidth(), sy = r.height() / picture.getHeight();
                postInvalidate((int) (r.left + dirtyLeft * sx) - 2, (int) (r.top + dirtyTop * sy) - 2,
                        (int) (r.left + dirtyRight * sx) + 3, (int) (r.top + dirtyBottom * sy) + 3);
            }
            complete = true;
            cursorX = newCursorX;
            cursorY = newCursorY;
            dirtyLeft = dirtyTop = dirtyRight = dirtyBottom = 0;
        }
        post(new Runnable() {
            @Override public void run() {
                if (ink.removeUntil(drawn)) {
                    invalidate();
                }
            }
        });
    }

    @Override public void noPicture() {
        synchronized (pictureLock) {
            picture = null;
            scratch.clear();
        }
        postInvalidate();
    }
}
