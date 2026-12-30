package com.terry.sketchpad.input;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TouchGuardTest {
    private final TouchGuard guard = new TouchGuard(1);
    private long now = 100000;

    /** A straight touch on a screen of 1280 x 800, a while after the last one. */
    private boolean accident(long pause, long lasts, float x0, float y0, float x1, float y1) {
        now += pause;
        guard.down(now, x0, y0, 1280, 800);
        for (int i = 1; i < 10; i++) {
            guard.move(now + lasts * i / 10, x0 + (x1 - x0) * i / 10, y0 + (y1 - y0) * i / 10);
        }
        now += lasts;
        return guard.endsAsAccident(now, x1, y1);
    }

    @Test public void dotsAtTheEdgeOnly() {
        assertTrue(accident(5000, 80, 5, 390, 6, 391));
        assertTrue(accident(5000, 80, 410, 14, 410, 14));
        assertTrue(accident(5000, 80, 1275, 300, 1275, 300));
        assertFalse(accident(5000, 80, 300, 300, 300, 300));
        assertFalse("a line at the edge", accident(5000, 300, 5, 300, 5, 400));
    }

    @Test public void theSwipeForTheSystemsButtonsAndTheTapsAfterIt() {
        assertTrue(accident(5000, 300, 231, 25, 280, 77));
        assertTrue("a tap after it", accident(600, 80, 303, 86, 303, 86));
        assertFalse("a line after it", accident(600, 300, 303, 86, 500, 200));
        assertTrue("from below", accident(5000, 250, 600, 795, 610, 650));
        assertFalse("long after it", accident(4000, 80, 303, 186, 303, 186));
    }

    @Test public void linesFromTheEdgeAreKept() {
        assertFalse("long", accident(5000, 600, 300, 5, 320, 500));
        assertFalse("slow", accident(5000, 2000, 300, 5, 320, 100));
        assertFalse("along the edge", accident(5000, 400, 300, 5, 500, 40));
        assertFalse("not from the edge", accident(5000, 200, 300, 60, 320, 150));
    }

    @Test public void nothingIsAnAccidentInTheMiddleOfDrawing() {
        assertFalse(accident(5000, 300, 300, 300, 500, 300));
        assertFalse("hatching in from the edge", accident(300, 200, 300, 5, 320, 100));
        assertFalse(accident(300, 200, 310, 5, 330, 100));
        assertFalse(accident(300, 60, 310, 5, 310, 5));
        assertTrue(accident(5000, 60, 310, 5, 310, 5));
    }
}
