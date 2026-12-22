package com.terry.sketchpad.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class InkTrailTest {
    private final InkTrail ink = new InkTrail();

    private void stroke(int from, int to) {
        for (int i = from; i <= to; i++) {
            ink.add(i, 2 * i, i, i == from);
        }
    }

    @Test public void disappearsUpToWhereThePictureIs() {
        stroke(1, 10);
        assertFalse(ink.removeUntil(0));
        assertTrue(ink.removeUntil(4));
        assertEquals("keeps the joint, so there is no hole", 4f, ink.x(0), 0f);
        assertEquals(7, ink.size());
        assertTrue(ink.startsStroke(0));
        ink.removeUntil(10);
        assertEquals(0, ink.size());
    }

    @Test public void strokesAreNotJoined() {
        stroke(1, 5);
        stroke(6, 9);
        ink.removeUntil(5);
        assertEquals(6f, ink.x(0), 0f);
        assertEquals(4, ink.size());
        stroke(10, 12);
        assertTrue(ink.startsStroke(4));
        assertFalse(ink.startsStroke(5));
    }

    @Test public void lastStrokeCanBeDropped() {
        stroke(1, 5);
        stroke(6, 9);
        ink.dropLastStroke();
        assertEquals(5, ink.size());
        ink.dropLastStroke();
        ink.dropLastStroke();
        assertEquals(0, ink.size());
    }

    @Test public void longUseStaysCorrectAndSmall() {
        for (int i = 0; i < 100000; i++) {
            ink.add(i, -i, i, i % 100 == 0);
            if (i % 7 == 0) {
                ink.removeUntil(i - 900);
            }
        }
        assertTrue(ink.size() < 1000);
        for (int i = 0; i < ink.size(); i++) {
            assertEquals(99999 - (ink.size() - 1 - i), ink.x(i), 0f);
            assertEquals(-ink.x(i), ink.y(i), 0f);
        }
    }
}
