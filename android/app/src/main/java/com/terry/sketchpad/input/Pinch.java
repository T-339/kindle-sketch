package com.terry.sketchpad.input;

import android.view.MotionEvent;

/**
 * Recognises two fingers that move apart, together, or side by side.
 *
 * The first centimetre or so decides which: a pinch zooms, moving side by side
 * takes the page along. It stays that until a finger is lifted, so the page does
 * not slide while zooming or change size while moving.
 *
 * Once two fingers are down they own all touches until every finger is lifted, so
 * the finger that is lifted last never draws. A second finger that is put down
 * again begins the next movement.
 */
public final class Pinch {
    public interface Listener {
        /** Asked when a second finger lands. False if the first one is really drawing. */
        boolean mayPinch();
        /** Two fingers are down. Whatever the first one was doing is over. */
        void onTwoFingers(long time);
        /** @param x middle between the fingers when they came down */
        void onPinchStart(long time, float x, float y);
        /** @param scale how much the distance grew since the last call; 1.05 is five percent */
        void onPinch(long time, float scale);
        void onDragStart(long time, float x, float y);
        void onDrag(long time, float x, float y);
        void onDragEnd(long time);
    }

    private static final float STEP = 0.02f;    // smaller changes are only trembling
    private static final int NONE = -1;
    private final Listener listener;
    private final float shortest;               // closer together than this counts as this
    private final float slack;                  // movement before it is clear what is meant
    private boolean active, pinching, dragging;
    private float startX, startY, startDistance;
    private int first = NONE, second = NONE;
    private float distance;

    public Pinch(Listener listener, float shortest, float slack) {
        this.listener = listener;
        this.slack = slack;
        this.shortest = shortest;
    }

    public boolean isActive() {
        return active;
    }

    /** Lets go of the page, for example because the screen lost focus. */
    public void cancel(long time) {
        first = second = NONE;
        pinching = false;
        if (dragging) {
            dragging = false;
            listener.onDragEnd(time);
        }
    }

    /** Returns true if this touch belongs to a pinch and must not do anything else. */
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancel(e.getEventTime());
                active = false;
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (first == NONE && e.getPointerCount() == 2 && (active || listener.mayPinch())) {
                    active = true;
                    first = e.getPointerId(0);
                    second = e.getPointerId(1);
                    distance = startDistance = distance(e);
                    startX = (e.getX(0) + e.getX(1)) / 2;
                    startY = (e.getY(0) + e.getY(1)) / 2;
                    listener.onTwoFingers(e.getEventTime());
                }
                return active;
            case MotionEvent.ACTION_MOVE:
                int a = e.findPointerIndex(first), b = e.findPointerIndex(second);
                if (first != NONE && a >= 0 && b >= 0) {
                    float now = distance(e);
                    float x = (e.getX(a) + e.getX(b)) / 2, y = (e.getY(a) + e.getY(b)) / 2;
                    if (!pinching && !dragging) {
                        decide(e.getEventTime(), Math.abs(now - startDistance),
                                (float) Math.hypot(x - startX, y - startY));
                    }
                    if (dragging) {
                        listener.onDrag(e.getEventTime(), x, y);
                    } else if (pinching && Math.abs(now / distance - 1) >= STEP) {
                        listener.onPinch(e.getEventTime(), now / distance);
                        distance = now;
                    }
                }
                return active;
            case MotionEvent.ACTION_POINTER_UP:
                int id = e.getPointerId(e.getActionIndex());
                if (id == first || id == second) {
                    cancel(e.getEventTime());
                }
                return active;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean was = active;
                cancel(e.getEventTime());
                active = false;
                return was;
            default:
                return active;
        }
    }

    private void decide(long time, float apart, float along) {
        // With one finger still and one moving, "apart" is twice "along": that is a pinch.
        if (apart >= slack && apart > along) {
            pinching = true;
            listener.onPinchStart(time, startX, startY);
        } else if (along >= slack) {
            dragging = true;
            listener.onDragStart(time, startX, startY);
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
