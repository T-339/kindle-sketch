package com.terry.sketchpad.input;

import android.view.MotionEvent;

/**
 * Recognises two fingers and reports how their distance changes.
 *
 * Once a pinch has begun it owns all touches until every finger is lifted, so
 * the finger that is lifted last never draws. A second finger that is put down
 * again begins the next pinch.
 */
public final class Pinch {
    public interface Listener {
        /** Asked when a second finger lands. False if the first one is really drawing. */
        boolean mayPinch();
        void onPinchStart(long time, float x, float y);
        /** @param scale how much the distance grew since the last call; 1.05 is five percent */
        void onPinch(long time, float scale);
    }

    private static final float STEP = 0.02f;    // smaller changes are only trembling
    private static final int NONE = -1;
    private final Listener listener;
    private final float shortest;               // closer together than this counts as this
    private boolean active;
    private int first = NONE, second = NONE;
    private float distance;

    public Pinch(Listener listener, float shortest) {
        this.listener = listener;
        this.shortest = shortest;
    }

    public boolean isActive() {
        return active;
    }

    /** Returns true if this touch belongs to a pinch and must not do anything else. */
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                active = false;
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (first == NONE && e.getPointerCount() == 2 && (active || listener.mayPinch())) {
                    active = true;
                    first = e.getPointerId(0);
                    second = e.getPointerId(1);
                    distance = distance(e);
                    listener.onPinchStart(e.getEventTime(), (e.getX(0) + e.getX(1)) / 2,
                            (e.getY(0) + e.getY(1)) / 2);
                }
                return active;
            case MotionEvent.ACTION_MOVE:
                if (first != NONE) {
                    float now = distance(e);
                    if (Math.abs(now / distance - 1) >= STEP) {
                        listener.onPinch(e.getEventTime(), now / distance);
                        distance = now;
                    }
                }
                return active;
            case MotionEvent.ACTION_POINTER_UP:
                int id = e.getPointerId(e.getActionIndex());
                if (id == first || id == second) {
                    first = second = NONE;
                }
                return active;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean was = active;
                active = false;
                first = second = NONE;
                return was;
            default:
                return active;
        }
    }

    private float distance(MotionEvent e) {
        int a = e.findPointerIndex(first), b = e.findPointerIndex(second);
        if (a < 0 || b < 0) {
            return distance;
        }
        return Math.max(shortest, (float) Math.hypot(e.getX(a) - e.getX(b), e.getY(a) - e.getY(b)));
    }
}
