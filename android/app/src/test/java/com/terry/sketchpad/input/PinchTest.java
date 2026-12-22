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
    private final Pinch pinch = new Pinch(this, 20, 10);
    private boolean may = true;
    private int landed, starts, reports;
    private float total = 1, centre;
    private final StringBuilder drags = new StringBuilder();

    @Override public boolean mayPinch() { return may; }
    @Override public void onPinchStart(long time, float x, float y) { starts++; centre = x; total = 1; }
    @Override public void onTwoFingers(long time) { landed++; }
    @Override public void onDragStart(long time, float x, float y) { drags.append("[").append((int) x).append(' '); }
    @Override public void onDrag(long time, float x, float y) { drags.append((int) x).append(' '); }
    @Override public void onDragEnd(long time) { drags.append("]"); }
    @Override public void onPinch(long time, float scale) { reports++; total *= scale; }

    private boolean send(int action, int index, int... idsAndX) {
        return pinch.onTouchEvent(StrokePointerTest.event(100, action, index, idsAndX));
    }

    @Test public void apartAndTogether() {
        assertFalse(send(MotionEvent.ACTION_DOWN, 0, 0, 100));
        assertFalse(send(MotionEvent.ACTION_MOVE, 0, 0, 101));
        assertTrue(send(MotionEvent.ACTION_POINTER_DOWN, 1, 0, 100, 1, 300));
        for (int d = 1; d <= 100; d++) {
            assertTrue(send(MotionEvent.ACTION_MOVE, 0, 0, 100 - d, 1, 300 + d));
        }
        assertEquals(200, centre, 0.01f);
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
        assertEquals(2, landed);
        send(MotionEvent.ACTION_MOVE, 0, 1, 700, 2, 900);
        assertEquals("one finger may stay where it is", 1, starts);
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
        assertEquals(0, landed + starts);
    }

    @Test public void sideBySideMovesThePage() {
        send(MotionEvent.ACTION_DOWN, 0, 0, 100);
        send(MotionEvent.ACTION_POINTER_DOWN, 1, 0, 100, 1, 300);
        send(MotionEvent.ACTION_MOVE, 0, 0, 104, 1, 303);
        assertEquals("not clear yet", "", drags.toString());
        send(MotionEvent.ACTION_MOVE, 0, 0, 120, 1, 322);
        send(MotionEvent.ACTION_MOVE, 0, 0, 200, 1, 440);   // fingers never keep their distance
        send(MotionEvent.ACTION_POINTER_UP, 1, 0, 200, 1, 440);
        assertTrue(send(MotionEvent.ACTION_MOVE, 0, 0, 900));
        send(MotionEvent.ACTION_UP, 0, 0, 900);
        assertEquals("begins where the fingers came down", "[200 221 320 ]", drags.toString());
        assertEquals("the size stays", 0, starts + reports);
    }

    @Test public void pageIsLetGoWhenTheTouchIsTakenAway() {
        for (int i = 0; i < 2; i++) {
            send(MotionEvent.ACTION_DOWN, 0, 0, 100);
            send(MotionEvent.ACTION_POINTER_DOWN, 1, 0, 100, 1, 300);
            send(MotionEvent.ACTION_MOVE, 0, 0, 150, 1, 350);
            if (i == 0) {
                send(MotionEvent.ACTION_CANCEL, 0, 0, 150, 1, 350);
            } else {
                pinch.cancel(0);
                assertTrue(send(MotionEvent.ACTION_MOVE, 0, 0, 170, 1, 370));
            }
        }
        assertEquals("[200 250 ][200 250 ]", drags.toString());
    }
}
