package com.terry.sketchpad.input;

/**
 * Tells touches that were not meant to draw from strokes, once they end:
 * dots at the very edge of the screen, and the swipe from the top or bottom
 * edge that calls up Android's own buttons, with the taps that follow it.
 *
 * Someone in the middle of drawing means what they do, so right after a
 * stroke nothing is taken for an accident.
 */
public final class TouchGuard {
    private static final long DRAWING_MS = 700, SWIPE_START_MS = 500, SWIPE_MS = 1200, AFTER_SWIPE_MS = 3000;
    private static final int DOT = 12, EDGE = 16, SWIPE_EDGE = 32, SWIPE_IN = 24, SWIPE_LONGEST = 320;    // dp

    private final float dp;
    private long downAt, keptAt = Long.MIN_VALUE / 2, swipeAt = Long.MIN_VALUE / 2;
    private float downX, downY, far;
    private boolean drawing, atEdge, fromTop, fromBottom, swiped;

    public TouchGuard(float dp) {
        this.dp = dp;
    }

    /** @param width of the screen, as is the height */
    public void down(long time, float x, float y, float width, float height) {
        downAt = time;
        downX = x;
        downY = y;
        far = 0;
        swiped = false;
        drawing = time - keptAt < DRAWING_MS;
        fromTop = y < SWIPE_EDGE * dp;
        fromBottom = y > height - SWIPE_EDGE * dp;
        atEdge = Math.min(Math.min(x, width - x), Math.min(y, height - y)) < EDGE * dp;
    }

    public void move(long time, float x, float y) {
        float dx = Math.abs(x - downX), in = fromTop ? y - downY : fromBottom ? downY - y : 0;
        far = Math.max(far, (float) Math.hypot(x - downX, y - downY));
        swiped |= time - downAt < SWIPE_START_MS && in > SWIPE_IN * dp && in > 0.7f * dx;
    }

    /** Whether the touch has stayed where it began, like a tap or a resting hand. */
    public boolean isDot() {
        return far < DOT * dp;
    }

    /** @return true if the touch that ends now should leave no mark */
    public boolean endsAsAccident(long time, float x, float y) {
        move(time, x, y);
        boolean swipe = swiped && time - downAt < SWIPE_MS && far < SWIPE_LONGEST * dp;
        boolean accident = !drawing && (swipe || isDot() && (atEdge || time - swipeAt < AFTER_SWIPE_MS));
        if (accident && swipe) {
            swipeAt = time;
        } else if (!accident) {
            keptAt = time;
        }
        return accident;
    }
}
