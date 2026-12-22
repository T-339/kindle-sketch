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
    private float follow = 1f;      // share of the way to the finger covered per sample
    private float penX, penY;       // follows the finger, steadied
    private float lastX, lastY;     // newest point used
    private float midX, midY;       // where the drawn line ends so far
    private boolean moved;

    /** @param minDistance points closer together than this are finger jitter */
    public StrokeSmoother(float minDistance) {
        this.minDistance = minDistance;
    }

    /** @param steadiness 0 follows the finger exactly; 1 irons out the most wobble */
    public void begin(float x, float y, float steadiness) {
        follow = 1f - 0.88f * steadiness;
        penX = lastX = midX = x;
        penY = lastY = midY = y;
        moved = false;
    }

    public void add(float x, float y, Sink sink) {
        penX += (x - penX) * follow;
        penY += (y - penY) * follow;
        float dx = penX - lastX, dy = penY - lastY;
        if (dx * dx + dy * dy < minDistance * minDistance) {
            return;
        }
        emit(lastX, lastY, (lastX + penX) / 2, (lastY + penY) / 2, sink);
        lastX = penX;
        lastY = penY;
    }

    /** Draws the rest of the line, up to where the finger was lifted. */
    public void end(float x, float y, Sink sink) {
        if (moved || x != midX || y != midY) {
            emit(lastX, lastY, x, y, sink);
        }
        lastX = penX = x;
        lastY = penY = y;
    }

    private void emit(float cx, float cy, float x, float y, Sink sink) {
        sink.curve(midX, midY, cx, cy, x, y);
        midX = x;
        midY = y;
        moved = true;
    }

    public boolean moved() { return moved; }

    /** The part not drawn yet runs from here to lastX, lastY. */
    public float midX() { return midX; }
    public float midY() { return midY; }
    public float lastX() { return lastX; }
    public float lastY() { return lastY; }
}
