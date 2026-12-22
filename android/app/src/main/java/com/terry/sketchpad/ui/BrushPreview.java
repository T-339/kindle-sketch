package com.terry.sketchpad.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.view.View;

import com.terry.sketchpad.engine.Brush;
import com.terry.sketchpad.engine.StrokePainter;

/** Shows a sample stroke, painted by the same code that paints on the page. */
final class BrushPreview extends View {
    private final StrokePainter painter = new StrokePainter();
    private final Paint paint = new Paint();
    private Bitmap sheet;
    private Brush brush;
    private int color;
    private float zoom = 1;

    BrushPreview(Context c) {
        super(c);
    }

    void show(Brush brush, int color, float zoom) {
        this.brush = brush;
        this.color = color;
        this.zoom = zoom;
        repaint();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        sheet = null;
        repaint();
    }

    private void repaint() {
        int w = getWidth(), h = getHeight();
        if (brush == null || w == 0 || h == 0) {
            return;
        }
        if (sheet == null) {
            sheet = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        }
        sheet.eraseColor(0);
        // The size as it will look on the page at the current zoom, as far as it fits.
        Brush b = brush.copy();
        b.setSize(Math.min(brush.size() * zoom, h * 0.8f));
        float edge = Math.min(w / 4f, b.size() / 2 + 6), rise = Math.max(0, (h - b.size()) / 2 - 4);
        float x0 = edge, mid = h / 2f, x1 = w - edge;
        Canvas c = new Canvas(sheet);
        painter.begin(c, b, color, x0, mid + rise * 0.6f);
        painter.curve(x0, mid + rise * 0.6f, x0 + (x1 - x0) * 0.25f, mid - rise * 1.6f, w / 2f, mid);
        painter.curve(w / 2f, mid, x0 + (x1 - x0) * 0.75f, mid + rise * 1.6f, x1, mid - rise * 0.6f);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        boolean erase = brush != null && brush.tool == Brush.Tool.ERASER;
        c.saveLayer(0, 0, getWidth(), getHeight(), null, Canvas.ALL_SAVE_FLAG);
        c.drawColor(erase ? 0xFF7C8894 : 0xFFFFFFFF);
        if (sheet != null && brush != null) {
            paint.setAlpha(Math.round(brush.opacity() * 255));
            paint.setXfermode(erase ? new PorterDuffXfermode(PorterDuff.Mode.DST_OUT) : null);
            c.drawBitmap(sheet, 0, 0, paint);
        }
        c.restore();
    }
}
