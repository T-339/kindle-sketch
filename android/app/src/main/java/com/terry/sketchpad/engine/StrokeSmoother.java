package com.terry.sketchpad.engine;

/**
 * Turns finger positions into smooth curves. Each curve runs between the
 * midpoints of neighbouring samples and bends towards the sample between them,
 * so the line has no corners however fast the finger moves.
 */
public final class StrokeSmoother {
    public interface Sink {
        void curve(float x0, float y0, float cx, float cy, float x1, float y1);
    }

    private final float minDistance;
    private float lastX, lastY;     // newest sample
    private float midX, midY;       // where the drawn line ends so far
    private boolean moved;

    /** @param minDistance samples closer together than this are finger jitter */
    public StrokeSmoother(float minDistance) {
        this.minDistance = minDistance;
    }

    public void begin(float x, float y) {
        lastX = midX = x;
        lastY = midY = y;
        moved = false;
    }

    public void add(float x, float y, Sink sink) {
        float dx = x - lastX, dy = y - lastY;
        if (dx * dx + dy * dy < minDistance * minDistance) {
            return;
        }
        emit(lastX, lastY, (lastX + x) / 2, (lastY + y) / 2, sink);
        lastX = x;
        lastY = y;
    }

    /** Draws the rest of the line, up to where the finger was lifted. */
    public void end(float x, float y, Sink sink) {
        if (moved || x != midX || y != midY) {
            emit(lastX, lastY, x, y, sink);
        }
        lastX = x;
        lastY = y;
    }

    private void emit(float cx, float cy, float x, float y, Sink sink) {
        sink.curve(midX, midY, cx, cy, x, y);
        midX = x;
        midY = y;
        moved = true;
    }

    /** The part not drawn yet runs from here to lastX, lastY. */
    public float midX() { return midX; }
    public float midY() { return midY; }
    public float lastX() { return lastX; }
    public float lastY() { return lastY; }
}
