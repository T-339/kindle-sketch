package com.terry.sketchpad.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import com.terry.sketchpad.input.StrokePointer;
import com.terry.sketchpad.net.BridgeClient;

/** The drawing surface of tablet mode. Sends strokes and shows a faint trail of the last one. */
public final class TabletSurface extends View implements StrokePointer.Listener {
    private static final int BACK = Color.rgb(0x12, 0x16, 0x1b);

    private final BridgeClient client;
    private final StrokePointer pointer = new StrokePointer(this);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path trail = new Path();
    private final RectF area = new RectF(0, 0, 1, 1);
    private float lastX, lastY;
    private boolean drawing;

    public TabletSurface(Context context, BridgeClient client) {
        super(context);
        this.client = client;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setStatus(boolean drawing, float[] part) {
        this.drawing = drawing;
        area.set(part[0], part[1], part[2], part[3]);
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        client.setSurfaceSize(w, h);
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(BACK);
        float w = getWidth(), h = getHeight(), half = Theme.dp(getContext(), 1);
        line.setStrokeWidth(half * 2);
        line.setColor(drawing ? Theme.ACCENT : Theme.PRESSED);
        c.drawRect(area.left * w + half, area.top * h + half, area.right * w - half,
                area.bottom * h - half, line);
        line.setStrokeWidth(half * 3);
        line.setColor(drawing ? 0xFF6E8093 : 0xFF3A4450);
        c.drawPath(trail, line);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        pointer.onTouchEvent(e);
        return true;
    }

    public void endTouch() {
        pointer.cancel(SystemClock.uptimeMillis());
    }

    private float unitX(float x) {
        return Math.max(0f, Math.min(1f, x / getWidth()));
    }

    private float unitY(float y) {
        return Math.max(0f, Math.min(1f, y / getHeight()));
    }

    private void extend(float x, float y) {
        trail.lineTo(x, y);
        int m = Theme.dp(getContext(), 4);
        invalidate((int) Math.min(x, lastX) - m, (int) Math.min(y, lastY) - m,
                (int) Math.max(x, lastX) + m, (int) Math.max(y, lastY) + m);
        lastX = x;
        lastY = y;
    }

    @Override public void onStrokeDown(long time, float x, float y, float pressure) {
        client.down(time, unitX(x), unitY(y), pressure);
        trail.rewind();
        trail.moveTo(x, y);
        lastX = x;
        lastY = y;
        invalidate();
    }

    @Override public void onStrokeMove(long time, float x, float y, float pressure) {
        client.move(time, unitX(x), unitY(y), pressure);
        extend(x, y);
    }

    @Override public void onStrokeUp(long time, float x, float y, float pressure) {
        client.up(time, unitX(x), unitY(y), pressure);
        extend(x, y);
    }

    @Override public void onStrokeCancel(long time) {
        client.cancel(time);
    }
}
