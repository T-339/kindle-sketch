package com.terry.sketchpad.engine;

import android.graphics.Path;
import android.graphics.RectF;

/** What scissors can cut. All but the free line are pulled outwards from their middle. */
public enum CutShape {
    FREE("Free line"),
    CIRCLE("Circle"),
    OVAL("Oval"),
    RECTANGLE("Rectangle"),
    ROUNDED("Rounded corners"),
    TRIANGLE("Triangle"),
    HEART("Heart"),
    STAR("Star");

    public final String label;

    CutShape(String label) {
        this.label = label;
    }

    public static String[] labels() {
        String[] all = new String[values().length];
        for (int i = 0; i < all.length; i++) {
            all[i] = values()[i].label;
        }
        return all;
    }

    /** @param x where the finger is now, having started at the middle (mx, my) */
    public void outline(float mx, float my, float x, float y, Path out) {
        float r = (float) Math.hypot(x - mx, y - my), w = Math.abs(x - mx), h = Math.abs(y - my);
        RectF box = new RectF(mx - w, my - h, mx + w, my + h);
        out.rewind();
        switch (this) {
            case CIRCLE:
                out.addCircle(mx, my, r, Path.Direction.CW);
                break;
            case OVAL:
                out.addOval(box, Path.Direction.CW);
                break;
            case RECTANGLE:
                out.addRect(box, Path.Direction.CW);
                break;
            case ROUNDED:
                float corner = Math.min(w, h) * 0.35f;
                out.addRoundRect(box, corner, corner, Path.Direction.CW);
                break;
            case TRIANGLE:
                corners(out, mx, my, r, r, 3);
                break;
            case STAR:
                corners(out, mx, my, r, r * 0.5f, 5);
                break;
            case HEART:
                out.moveTo(mx, my - 0.5f * r);
                out.cubicTo(mx - 0.35f * r, my - 1.15f * r, mx - 1.25f * r, my - 0.85f * r, mx - r, my - 0.1f * r);
                out.cubicTo(mx - 0.85f * r, my + 0.35f * r, mx - 0.35f * r, my + 0.65f * r, mx, my + r);
                out.cubicTo(mx + 0.35f * r, my + 0.65f * r, mx + 0.85f * r, my + 0.35f * r, mx + r, my - 0.1f * r);
                out.cubicTo(mx + 1.25f * r, my - 0.85f * r, mx + 0.35f * r, my - 1.15f * r, mx, my - 0.5f * r);
                out.close();
                break;
            default:
                throw new IllegalStateException(name());
        }
    }

    /** Points on a circle, the first one on top; between them others nearer to the middle, if inner is smaller. */
    private static void corners(Path out, float mx, float my, float outer, float inner, int n) {
        boolean dents = inner < outer;
        int steps = dents ? 2 * n : n;
        for (int i = 0; i < steps; i++) {
            double a = 2 * Math.PI * i / steps - Math.PI / 2;
            float r = dents && i % 2 == 1 ? inner : outer;
            float x = mx + (float) (r * Math.cos(a)), y = my + (float) (r * Math.sin(a));
            if (i == 0) {
                out.moveTo(x, y);
            } else {
                out.lineTo(x, y);
            }
        }
        out.close();
    }
}
