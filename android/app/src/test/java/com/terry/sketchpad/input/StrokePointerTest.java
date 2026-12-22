package com.terry.sketchpad.input;

import static org.junit.Assert.assertEquals;

import android.view.MotionEvent;
import android.view.MotionEvent.PointerCoords;
import android.view.MotionEvent.PointerProperties;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** Real Android 4.4 MotionEvents through the finger tracker. */
@RunWith(RobolectricTestRunner.class)
public class StrokePointerTest implements StrokePointer.Listener {
    private final StringBuilder log = new StringBuilder();
    private final StrokePointer pointer = new StrokePointer(this);
    private long time = 100;

    @Override public void onStrokeDown(long t, float x, float y, float p) { log.append("D").append((int) x).append(' '); }
    @Override public void onStrokeMove(long t, float x, float y, float p) { log.append("M").append((int) x).append(' '); }
    @Override public void onStrokeUp(long t, float x, float y, float p) { log.append("U").append((int) x).append(' '); }
    @Override public void onStrokeCancel(long t) { log.append("C "); }

    /** @param idsAndX pairs of pointer ID and x */
    static MotionEvent event(long time, int action, int index, int... idsAndX) {
        int n = idsAndX.length / 2;
        PointerProperties[] properties = new PointerProperties[n];
        PointerCoords[] coords = new PointerCoords[n];
        for (int i = 0; i < n; i++) {
            properties[i] = new PointerProperties();
            properties[i].id = idsAndX[i * 2];
            coords[i] = new PointerCoords();
            coords[i].x = idsAndX[i * 2 + 1];
            coords[i].y = 50;
            coords[i].pressure = 1;
        }
        return MotionEvent.obtain(100, time, action | index << MotionEvent.ACTION_POINTER_INDEX_SHIFT,
                n, properties, coords, 0, 0, 1, 1, 0, 0, 0, 0);
    }

    private void send(int action, int index, int... idsAndX) {
        pointer.onTouchEvent(event(time += 10, action, index, idsAndX));
    }

    private void expect(String expected) {
        assertEquals(expected, log.toString().trim());
    }

    @Test public void twoStrokes() {
        send(MotionEvent.ACTION_DOWN, 0, 0, 10);
        send(MotionEvent.ACTION_MOVE, 0, 0, 20);
        send(MotionEvent.ACTION_UP, 0, 0, 30);
        send(MotionEvent.ACTION_DOWN, 0, 0, 200);
        send(MotionEvent.ACTION_UP, 0, 0, 210);
        expect("D10 M20 U30 D200 U210");
    }

    @Test public void bundledSamplesAreAllUsed() {
        send(MotionEvent.ACTION_DOWN, 0, 0, 10);
        MotionEvent e = event(120, MotionEvent.ACTION_MOVE, 0, 0, 20);
        e.addBatch(130, 30, 50, 1, 1, 0);
        e.addBatch(140, 40, 50, 1, 1, 0);
        pointer.onTouchEvent(e);
        expect("D10 M20 M30 M40");
    }

    @Test public void secondFingerCannotDisturbTheStroke() {
        send(MotionEvent.ACTION_DOWN, 0, 3, 10);
        send(MotionEvent.ACTION_POINTER_DOWN, 1, 3, 11, 5, 900);
        send(MotionEvent.ACTION_MOVE, 0, 3, 12, 5, 901);
        send(MotionEvent.ACTION_POINTER_UP, 1, 3, 13, 5, 902);
        send(MotionEvent.ACTION_MOVE, 0, 3, 14);
        send(MotionEvent.ACTION_UP, 0, 3, 15);
        expect("D10 M12 M14 U15");
    }

    @Test public void drawingFingerLiftedFirst() {
        send(MotionEvent.ACTION_DOWN, 0, 0, 10);
        send(MotionEvent.ACTION_POINTER_DOWN, 1, 0, 11, 1, 900);
        send(MotionEvent.ACTION_POINTER_UP, 0, 0, 12, 1, 900);
        send(MotionEvent.ACTION_MOVE, 0, 1, 905);       // the other finger must not carry on
        send(MotionEvent.ACTION_UP, 0, 1, 906);
        send(MotionEvent.ACTION_DOWN, 0, 0, 50);
        expect("D10 U12 D50");
    }

    @Test public void lowerPointerIdArrivingLaterChangesTheIndex() {
        send(MotionEvent.ACTION_DOWN, 0, 1, 10);
        send(MotionEvent.ACTION_POINTER_DOWN, 0, 0, 900, 1, 11);
        send(MotionEvent.ACTION_MOVE, 0, 0, 901, 1, 12);
        send(MotionEvent.ACTION_POINTER_UP, 1, 0, 902, 1, 13);
        expect("D10 M12 U13");
    }

    @Test public void cancelAndLostLift() {
        send(MotionEvent.ACTION_DOWN, 0, 0, 10);
        send(MotionEvent.ACTION_CANCEL, 0, 0, 10);
        send(MotionEvent.ACTION_DOWN, 0, 0, 20);
        send(MotionEvent.ACTION_DOWN, 0, 0, 30);        // Android never said "up"
        pointer.cancel(500);                            // focus lost
        pointer.cancel(501);
        send(MotionEvent.ACTION_MOVE, 0, 0, 40);
        send(MotionEvent.ACTION_UP, 0, 0, 40);
        expect("D10 C D20 C D30 C");
    }
}
