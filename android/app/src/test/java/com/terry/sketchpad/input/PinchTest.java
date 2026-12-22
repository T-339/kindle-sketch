package com.terry.sketchpad.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.MotionEvent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class PinchTest implements Pinch.Listener {
    private final Pinch pinch = new Pinch(this, 20);
    private boolean may = true;
    private int starts, reports;
    private float total = 1, centre;

    @Override public boolean mayPinch() { return may; }
    @Override public void onPinchStart(long time, float x, float y) { starts++; centre = x; total = 1; }
    @Override public void onPinch(long time, float scale) { reports++; total *= scale; }

    private boolean send(int action, int index, int... idsAndX) {
        return pinch.onTouchEvent(StrokePointerTest.event(100, action, index, idsAndX));
    }

    @Test public void apartAndTogether() {
        assertFalse(send(MotionEvent.ACTION_DOWN, 0, 0, 100));
        assertFalse(send(MotionEvent.ACTION_MOVE, 0, 0, 101));
        assertTrue(send(MotionEvent.ACTION_POINTER_DOWN, 1, 0, 100, 1, 300));
        assertEquals(200, centre, 0.01f);
        for (int d = 1; d <= 100; d++) {
            assertTrue(send(MotionEvent.ACTION_MOVE, 0, 0, 100 - d, 1, 300 + d));
        }
        assertEquals("twice as far apart", 2f, total, 0.05f);
        for (int d = 100; d >= 0; d--) {
            send(MotionEvent.ACTION_MOVE, 0, 0, 100 - d, 1, 300 + d);
        }
        assertEquals(1f, total, 0.03f);
    }

    @Test public void lastFingerDoesNothingAndTheNextPinchWorks() {
        send(MotionEvent.ACTION_DOWN, 0, 0, 100);
        send(MotionEvent.ACTION_POINTER_DOWN, 1, 0, 100, 1, 300);
        assertTrue(send(MotionEvent.ACTION_POINTER_UP, 0, 0, 100, 1, 300));
        assertTrue(send(MotionEvent.ACTION_MOVE, 0, 1, 700));
        assertEquals(0, reports);
        assertTrue(send(MotionEvent.ACTION_POINTER_DOWN, 1, 1, 700, 2, 800));
        assertEquals(2, starts);
        send(MotionEvent.ACTION_MOVE, 0, 1, 700, 2, 900);
        assertEquals(2f, total, 0.01f);
        send(MotionEvent.ACTION_POINTER_UP, 1, 1, 700, 2, 900);
        assertTrue(send(MotionEvent.ACTION_UP, 0, 1, 700));
        assertFalse(send(MotionEvent.ACTION_DOWN, 0, 0, 100));
        assertFalse(pinch.isActive());
    }

    @Test public void tremblingThirdFingerAndTouchingFingersAreHarmless() {
        send(MotionEvent.ACTION_DOWN, 0, 0, 100);
        send(MotionEvent.ACTION_POINTER_DOWN, 1, 0, 100, 1, 300);
        for (int i = 0; i < 50; i++) {
            send(MotionEvent.ACTION_MOVE, 0, 0, 100, 1, 300 + i % 3);
        }
        send(MotionEvent.ACTION_POINTER_DOWN, 2, 0, 100, 1, 300, 2, 900);
        send(MotionEvent.ACTION_MOVE, 0, 0, 100, 1, 300, 2, 500);
        assertEquals(0, reports);
        send(MotionEvent.ACTION_MOVE, 0, 0, 200, 1, 200, 2, 500);
        assertEquals("never zero or endless", 0.1f, total, 0.001f);
    }

    @Test public void notWhileDrawing() {
        may = false;
        send(MotionEvent.ACTION_DOWN, 0, 0, 100);
        assertFalse(send(MotionEvent.ACTION_POINTER_DOWN, 1, 0, 100, 1, 300));
        may = true;
        assertFalse(send(MotionEvent.ACTION_MOVE, 0, 0, 50, 1, 400));
        assertEquals(0, starts);
    }
}
