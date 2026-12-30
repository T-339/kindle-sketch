package com.terry.sketchpad.engine;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;

import java.util.Random;

/**
 * Knows what each brush looks like. Paints one stroke at full strength; the
 * caller applies the opacity to the finished stroke as a whole.
 */
public final class StrokePainter {
    private static final int GRAIN = 128;
    private static final float NIB_X = 0.29f, NIB_Y = -0.29f;   // marker tip, times the size
    private static final float NIB_THICKNESS = 0.18f;

    private final Paint paint = new Paint();
    private final Path path = new Path();
    private Canvas canvas;
    private Brush brush;
    private int color;
    private float spacing, travelled;

    private Bitmap dab;                 // soft tip, kept while size, edge and colour stay the same
    private float dabSize, dabSoftness;
    private int dabColor;
    private BitmapShader grain;
    private int grainColor;

    /** Starts a stroke and paints the first dot. */
    public void begin(Canvas canvas, Brush brush, int color, float x, float y) {
        this.canvas = canvas;
        this.brush = brush;
        this.color = brush.tool == Brush.Tool.ERASER ? 0xFF000000 : color;
        travelled = 0;
        paint.reset();
        paint.setAntiAlias(true);
        paint.setColor(this.color);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        float size = brush.size();
        if (brush.tool == Brush.Tool.PENCIL) {
            spacing = Math.max(0.6f, size * 0.2f);
            paint.setShader(grain());
            dot(x, y);
        } else if (isSoft()) {
            spacing = Math.max(0.7f, size * (brush.softness() > 0.5f ? 0.08f : 0.06f));
            paint.setFilterBitmap(true);
            prepareDab();
            dot(x, y);
        } else if (brush.tool == Brush.Tool.MARKER) {
            paint.setStyle(Paint.Style.FILL_AND_STROKE);
            paint.setStrokeWidth(Math.max(1f, size * NIB_THICKNESS));
            sweep(x, y, x + 0.01f, y);
        } else {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(size);
            path.rewind();
            path.moveTo(x, y);
            path.lineTo(x + 0.01f, y);
            canvas.drawPath(path, paint);
        }
    }

    /** Completes a stroke that never moved: one soft dab alone would be faint. */
    public void tap(float x, float y) {
        for (int i = 0; isSoft() && i < 5; i++) {
            dot(x, y);
        }
    }

    private boolean isSoft() {
        return brush.tool.hasSoftness() && brush.softness() > 0.01f;
    }

    /** True if the brush is a plain line, which can be extended to the finger cheaply. */
    public boolean isPlainLine() {
        return brush.tool == Brush.Tool.PEN;
    }

    public void line(Canvas screen, float x0, float y0, float x1, float y1) {
        screen.drawLine(x0, y0, x1, y1, paint);
    }

    /** Everything the brush touches along the curve lies inside this. */
    public void bounds(float x0, float y0, float cx, float cy, float x1, float y1, Rect out) {
        bounds(brush, x0, y0, cx, cy, x1, y1, out);
    }

    static void bounds(Brush brush, float x0, float y0, float cx, float cy, float x1, float y1, Rect out) {
        float m = brush.size() * 0.55f + 2;
        out.set((int) Math.floor(Math.min(x0, Math.min(cx, x1)) - m),
                (int) Math.floor(Math.min(y0, Math.min(cy, y1)) - m),
                (int) Math.ceil(Math.max(x0, Math.max(cx, x1)) + m),
                (int) Math.ceil(Math.max(y0, Math.max(cy, y1)) + m));
    }

    public void curve(float x0, float y0, float cx, float cy, float x1, float y1) {
        boolean dabs = brush.tool == Brush.Tool.PENCIL || isSoft();
        if (!dabs && brush.tool != Brush.Tool.MARKER) {
            path.rewind();
            path.moveTo(x0, y0);
            path.quadTo(cx, cy, x1, y1);
            canvas.drawPath(path, paint);
            return;
        }
        double length = Math.hypot(cx - x0, cy - y0) + Math.hypot(x1 - cx, y1 - cy);
        int steps = Math.max(1, (int) Math.ceil(length / (dabs ? Math.max(0.5f, spacing / 2) : 3f)));
        float px = x0, py = y0;
        for (int i = 1; i <= steps; i++) {
            float t = i / (float) steps, u = 1 - t;
            float x = u * u * x0 + 2 * u * t * cx + t * t * x1;
            float y = u * u * y0 + 2 * u * t * cy + t * t * y1;
            if (dabs) {
                walk(px, py, x, y);
            } else {
                sweep(px, py, x, y);
            }
            px = x;
            py = y;
        }
    }

    /** Straight pieces through all points (x, y, x, y...), after begin() at the first one. */
    public void outline(float[] p) {
        if (brush.tool == Brush.Tool.PENCIL || isSoft() || brush.tool == Brush.Tool.MARKER) {
            for (int i = 2; i < p.length; i += 2) {
                if (brush.tool == Brush.Tool.MARKER) {
                    sweep(p[i - 2], p[i - 1], p[i], p[i + 1]);
                } else {
                    walk(p[i - 2], p[i - 1], p[i], p[i + 1]);
                }
            }
            return;
        }
        path.rewind();
        path.moveTo(p[0], p[1]);
        for (int i = 2; i < p.length; i += 2) {
            path.lineTo(p[i], p[i + 1]);
        }
        canvas.drawPath(path, paint);
    }

    /** Sets down dabs at even distances, carrying the remainder to the next piece. */
    private void walk(float x0, float y0, float x1, float y1) {
        float distance = (float) Math.hypot(x1 - x0, y1 - y0);
        if (distance == 0) {
            return;
        }
        float at = spacing - travelled;
        while (at <= distance) {
            dot(x0 + (x1 - x0) * at / distance, y0 + (y1 - y0) * at / distance);
            at += spacing;
        }
        travelled = distance - (at - spacing);
    }

    private void dot(float x, float y) {
        if (brush.tool == Brush.Tool.PENCIL) {
            canvas.drawCircle(x, y, Math.max(0.6f, brush.size() / 2), paint);
        } else {
            canvas.drawBitmap(dab, x - dab.getWidth() / 2f, y - dab.getHeight() / 2f, paint);
        }
    }

    /** The marker's flat tip, dragged from one point to the next. */
    private void sweep(float x0, float y0, float x1, float y1) {
        float nx = brush.size() * NIB_X, ny = brush.size() * NIB_Y;
        path.rewind();
        path.moveTo(x0 - nx, y0 - ny);
        path.lineTo(x0 + nx, y0 + ny);
        path.lineTo(x1 + nx, y1 + ny);
        path.lineTo(x1 - nx, y1 - ny);
        path.close();
        canvas.drawPath(path, paint);
    }

    private void prepareDab() {
        if (dab != null && dabSize == brush.size() && dabSoftness == brush.softness() && dabColor == color) {
            return;
        }
        dabSize = brush.size();
        dabSoftness = brush.softness();
        dabColor = color;
        int side = (int) Math.ceil(dabSize) + 2;
        dab = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888);
        int rgb = color & 0xFFFFFF;
        int full = Math.round(255 * (0.55f - 0.1f * dabSoftness)) << 24 | rgb;
        int half = Math.round(255 * (0.55f - 0.1f * dabSoftness) * 0.42f) << 24 | rgb;
        float core = Math.min(0.96f, 1 - dabSoftness);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new RadialGradient(side / 2f, side / 2f, Math.max(0.5f, dabSize / 2),
                new int[]{full, full, half, rgb}, new float[]{0, core, core + (1 - core) * 0.45f, 1},
                Shader.TileMode.CLAMP));
        new Canvas(dab).drawCircle(side / 2f, side / 2f, Math.max(0.5f, dabSize / 2), p);
    }

    /** Paper grain that stays in place on the page, so shading over it builds up naturally. */
    private BitmapShader grain() {
        if (grain != null && grainColor == color) {
            return grain;
        }
        grainColor = color;
        Random random = new Random(42);
        float[] rough = new float[GRAIN * GRAIN];
        for (int i = 0; i < rough.length; i++) {
            rough[i] = random.nextFloat();
        }
        int[] pixels = new int[GRAIN * GRAIN];
        for (int y = 0; y < GRAIN; y++) {
            for (int x = 0; x < GRAIN; x++) {
                float v = rough[y * GRAIN + x] * 0.6f + rough[y * GRAIN + (x + 1) % GRAIN] * 0.2f
                        + rough[(y + 1) % GRAIN * GRAIN + x] * 0.2f;
                // About five dots overlap on a line; this is what one must add to end up right.
                float covered = Math.max(0.2f, Math.min(0.95f, 0.68f + (v - 0.5f) * 1.5f));
                double alpha = 1 - Math.pow(1 - covered, 1 / 5.0);
                pixels[y * GRAIN + x] = (int) Math.round(alpha * 255) << 24 | color & 0xFFFFFF;
            }
        }
        Bitmap b = Bitmap.createBitmap(pixels, GRAIN, GRAIN, Bitmap.Config.ARGB_8888);
        grain = new BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        return grain;
    }
}
