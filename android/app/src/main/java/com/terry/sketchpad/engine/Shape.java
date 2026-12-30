package com.terry.sketchpad.engine;

/** What dragging a finger can draw instead of its own path. Knows the outlines. */
public enum Shape {
    LINE("Line", false),
    ARROW("Arrow", false),
    RECTANGLE("Rectangle", true),
    ELLIPSE("Ellipse", true),
    TRIANGLE("Triangle", true);

    public final String label;
    /** Goes back to where it began, so it can be filled. */
    public final boolean closed;

    Shape(String label, boolean closed) {
        this.label = label;
        this.closed = closed;
    }

    /**
     * Where the finger's end point has to be for a circle, a square, or a line
     * at a tidy angle. The corner where the drag began stays.
     *
     * @param step the angles a line may have, in degrees
     */
    public void straighten(float x0, float y0, float[] end, int step) {
        float dx = end[0] - x0, dy = end[1] - y0;
        float side = Math.max(Math.abs(dx), Math.abs(dy));
        if (closed) {
            end[0] = x0 + (dx < 0 ? -side : side);
            end[1] = y0 + (dy < 0 ? -side : side);
            return;
        }
        long turn = Math.round(Math.toDegrees(Math.atan2(dy, dx)) / step) * step;
        if (turn % 45 == 0) {           // exact, and the ends stay on the grid
            end[0] = x0 + (turn % 180 == 90 || turn % 180 == -90 ? 0 : dx < 0 ? -side : side);
            end[1] = y0 + (turn % 180 == 0 ? 0 : dy < 0 ? -side : side);
        } else {
            double a = Math.toRadians(turn), length = dx * Math.cos(a) + dy * Math.sin(a);
            end[0] = x0 + (float) (length * Math.cos(a));
            end[1] = y0 + (float) (length * Math.sin(a));
        }
    }

    /**
     * The outline as x, y, x, y..., drawn in one go. Closed shapes end where they begin.
     *
     * @param size of the brush, which decides how large the head of an arrow is
     */
    public float[] outline(float x0, float y0, float x1, float y1, float size) {
        switch (this) {
            case ARROW:
                double length = Math.hypot(x1 - x0, y1 - y0);
                double head = Math.min(length * 0.6, 14 + size * 3), angle = Math.atan2(y1 - y0, x1 - x0);
                float ax = x1 - (float) (head * Math.cos(angle - 0.5)), ay = y1 - (float) (head * Math.sin(angle - 0.5));
                float bx = x1 - (float) (head * Math.cos(angle + 0.5)), by = y1 - (float) (head * Math.sin(angle + 0.5));
                return new float[]{x0, y0, x1, y1, ax, ay, x1, y1, bx, by};
            case RECTANGLE:
                return new float[]{x0, y0, x1, y0, x1, y1, x0, y1, x0, y0};
            case TRIANGLE:
                return new float[]{(x0 + x1) / 2, y0, x1, y1, x0, y1, (x0 + x1) / 2, y0};
            case ELLIPSE:
                float rx = (x1 - x0) / 2, ry = (y1 - y0) / 2;
                int n = Math.max(24, Math.min(240, (int) (Math.abs(rx) + Math.abs(ry)) / 2));
                float[] p = new float[2 * n + 2];
                for (int i = 0; i < n; i++) {
                    double a = 2 * Math.PI * i / n;
                    p[2 * i] = x0 + rx + (float) (rx * Math.cos(a));
                    p[2 * i + 1] = y0 + ry + (float) (ry * Math.sin(a));
                }
                p[2 * n] = p[0];
                p[2 * n + 1] = p[1];
                return p;
            default:
                return new float[]{x0, y0, x1, y1};
        }
    }
}
