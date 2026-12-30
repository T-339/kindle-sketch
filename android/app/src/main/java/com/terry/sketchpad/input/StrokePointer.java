package com.terry.sketchpad.input;

import android.view.MotionEvent;

/**
 * Follows one finger through Android's touch events and reports it as strokes.
 *
 * The finger that starts a stroke is tracked by its pointer ID until it is
 * lifted. Other fingers cannot move, end or continue that stroke, and a finger
 * that stays behind after it does not start a new one.
 */
public final class StrokePointer {
    public interface Listener {
        void onStrokeDown(long time, float x, float y, float pressure);
        void onStrokeMove(long time, float x, float y, float pressure);
        void onStrokeUp(long time, float x, float y, float pressure);
        void onStrokeCancel(long time);
    }

    private static final int NONE = -1;
    private final Listener listener;
    private int id = NONE;
    private Calibration calibration;            // null if the screen is believed as it is
    private float screenX, screenY;             // where the view is on the screen

    public StrokePointer(Listener listener) {
        this.listener = listener;
    }

    public boolean isDown() {
        return id != NONE;
    }

    /** The pointer ID of the finger that draws, or a negative number. */
    public int id() {
        return id;
    }

    public void setCorrection(Calibration c, float viewX, float viewY) {
        calibration = c;
        screenX = viewX;
        screenY = viewY;
    }

    public float correctX(float x, float y) {
        return calibration == null ? x : calibration.x(x + screenX, y + screenY) - screenX;
    }

    public float correctY(float x, float y) {
        return calibration == null ? y : calibration.y(x + screenX, y + screenY) - screenY;
    }

    private void move(long time, float x, float y, float pressure) {
        listener.onStrokeMove(time, correctX(x, y), correctY(x, y), pressure);
    }

    public void onTouchEvent(MotionEvent e) {
        int index = e.getActionIndex();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancel(e.getEventTime());       // only if Android lost the last lift
                id = e.getPointerId(0);
                listener.onStrokeDown(e.getEventTime(), correctX(e.getX(), e.getY()),
                        correctY(e.getX(), e.getY()), e.getPressure());
                break;
            case MotionEvent.ACTION_MOVE:
                index = id == NONE ? -1 : e.findPointerIndex(id);
                if (index >= 0) {
                    // Android bundles several samples into one event; use them all.
                    for (int h = 0; h < e.getHistorySize(); h++) {
                        move(e.getHistoricalEventTime(h), e.getHistoricalX(index, h),
                                e.getHistoricalY(index, h), e.getHistoricalPressure(index, h));
                    }
                    move(e.getEventTime(), e.getX(index), e.getY(index), e.getPressure(index));
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
            case MotionEvent.ACTION_UP:
                if (id != NONE && e.getPointerId(index) == id) {
                    id = NONE;
                    listener.onStrokeUp(e.getEventTime(), correctX(e.getX(index), e.getY(index)),
                            correctY(e.getX(index), e.getY(index)), e.getPressure(index));
                } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                    cancel(e.getEventTime());   // no finger is left, so nothing can be down
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                cancel(e.getEventTime());
                break;
            default:
                break;
        }
    }

    /** Ends the stroke if there is one. Also called when the screen loses focus. */
    public void cancel(long time) {
        if (id != NONE) {
            id = NONE;
            listener.onStrokeCancel(time);
        }
    }
}
