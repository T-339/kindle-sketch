package com.terry.sketchpad.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.view.MotionEvent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.Random;

@RunWith(RobolectricTestRunner.class)
public class CalibrationTest {
    private static final float[] WANTED = new float[18];

    static {
        for (int i = 0; i < 9; i++) {
            WANTED[2 * i] = new float[]{154, 640, 1126}[i % 3];
            WANTED[2 * i + 1] = new float[]{104, 400, 696}[i / 3];
        }
    }

    /** @param trembling how badly the user hits the crosses */
    private static float[] felt(float a, float b, float c, float d, float e, float f, double trembling, long seed) {
        Random r = new Random(seed);
        float[] felt = new float[18];
        for (int i = 0; i < 18; i += 2) {
            felt[i] = a * WANTED[i] + b * WANTED[i + 1] + c + (float) (r.nextGaussian() * trembling);
            felt[i + 1] = d * WANTED[i] + e * WANTED[i + 1] + f + (float) (r.nextGaussian() * trembling);
        }
        return felt;
    }

    @Test public void aShiftIsTakenBackEverywhere() {
        Calibration c = Calibration.fit(felt(1, 0, 9, 0, 1, -14, 0, 1), WANTED);
        assertEquals(20, c.x(29, 86), 0.01);
        assertEquals(100, c.y(29, 86), 0.01);
        assertEquals(1270, c.x(1279, 776), 0.01);
    }

    @Test public void stretchingAndTurningAreFound() {
        Calibration c = Calibration.fit(felt(1.03f, 0.01f, -12, -0.01f, 0.97f, 20, 0, 1), WANTED);
        float x = 1.03f * 1200 + 0.01f * 750 - 12, y = -0.01f * 1200 + 0.97f * 750 + 20;
        assertEquals(1200, c.x(x, y), 0.05);
        assertEquals(750, c.y(x, y), 0.05);
    }

    @Test public void aTremblingHandDoesNotSpoilTheCorners() {
        for (long seed = 0; seed < 200; seed++) {
            Calibration c = Calibration.fit(felt(1, 0, 10, 0, 1, -12, 3, seed), WANTED);
            for (float x : new float[]{0, 1280}) {
                for (float y : new float[]{0, 800}) {
                    double off = Math.hypot(c.x(x + 10, y - 12) - x, c.y(x + 10, y - 12) - y);
                    assertTrue("seed " + seed + ": " + off, off < 9);
                }
            }
        }
    }

    @Test public void savedAndRestored() {
        Calibration c = Calibration.fit(felt(1.03f, 0.01f, -12, -0.01f, 0.97f, 20, 0, 1), WANTED);
        Calibration back = Calibration.restore(c.save());
        assertNotNull(back);
        assertEquals(c.x(500, 300), back.x(500, 300), 0);
        assertEquals(c.y(500, 300), back.y(500, 300), 0);
        for (String bad : new String[]{null, "", "1 2 3", "a b c d e f", "1 0 NaN 0 1 0", "9 0 0 0 1 0"}) {
            assertNull(bad, Calibration.restore(bad));
        }
    }

    @Test public void everySampleOfAStrokeIsCorrectedWhereverTheViewIs() {
        final StringBuilder log = new StringBuilder();
        StrokePointer p = new StrokePointer(new StrokePointer.Listener() {
            @Override public void onStrokeDown(long t, float x, float y, float q) { add("D", x, y); }
            @Override public void onStrokeMove(long t, float x, float y, float q) { add("M", x, y); }
            @Override public void onStrokeUp(long t, float x, float y, float q) { add("U", x, y); }
            @Override public void onStrokeCancel(long t) { }
            private void add(String what, float x, float y) {
                log.append(what).append(Math.round(x)).append(',').append(Math.round(y)).append(' ');
            }
        });
        // Twice as wide would not be believed by restore(), so this uses ten percent.
        p.setCorrection(Calibration.restore("1.1 0 0 0 1 5"), 100, 40);
        p.onTouchEvent(StrokePointerTest.event(100, MotionEvent.ACTION_DOWN, 0, 0, 100));
        MotionEvent e = StrokePointerTest.event(110, MotionEvent.ACTION_MOVE, 0, 0, 200);
        e.addBatch(120, 300, 50, 1, 1, 0);
        p.onTouchEvent(e);
        p.onTouchEvent(StrokePointerTest.event(130, MotionEvent.ACTION_UP, 0, 0, 400));
        assertEquals("D120,55 M230,55 M340,55 U450,55", log.toString().trim());
    }
}
