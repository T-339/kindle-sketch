package com.terry.sketchpad.engine;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class PureEngineTest implements StrokeSmoother.Sink {
    private final List<float[]> curves = new ArrayList<float[]>();

    @Override public void curve(float x0, float y0, float cx, float cy, float x1, float y1) {
        curves.add(new float[]{x0, y0, cx, cy, x1, y1});
    }

    @Test public void lineIsUnbrokenAndReachesBothEnds() {
        StrokeSmoother s = new StrokeSmoother(0.8f);
        Random random = new Random(5);
        float x = 100, y = 100;
        s.begin(x, y, 0);
        for (int i = 0; i < 200; i++) {
            x += random.nextFloat() * 20 - 8;
            y += random.nextFloat() * 20 - 10;
            s.add(x, y, this);
        }
        s.end(x + 3, y + 1, this);
        assertEquals(100f, curves.get(0)[0], 0f);
        for (int i = 1; i < curves.size(); i++) {
            assertEquals(curves.get(i - 1)[4], curves.get(i)[0], 0f);
            assertEquals(curves.get(i - 1)[5], curves.get(i)[1], 0f);
        }
        assertEquals(x + 3, curves.get(curves.size() - 1)[4], 0f);
        assertEquals(y + 1, curves.get(curves.size() - 1)[5], 0f);
    }

    @Test public void jitterIsIgnoredAndStrokesDoNotShareState() {
        StrokeSmoother s = new StrokeSmoother(1f);
        s.begin(10, 10, 0);
        s.add(10.3f, 10.2f, this);
        assertTrue(curves.isEmpty());
        s.add(20, 10, this);
        s.end(30, 10, this);
        curves.clear();
        s.begin(500, 500, 0);
        s.add(510, 500, this);
        assertEquals(500f, curves.get(0)[0], 0f);
    }

    @Test public void steadinessIronsOutWobble() {
        float[] wobble = new float[2];
        for (int i = 0; i < 2; i++) {
            curves.clear();
            StrokeSmoother s = new StrokeSmoother(0.8f);
            s.begin(0, 100, i * 0.8f);
            for (int n = 1; n < 100; n++) {
                s.add(n * 5, n % 2 == 0 ? 96 : 104, this);
            }
            s.end(500, 100, this);
            for (float[] c : curves) {
                wobble[i] = Math.max(wobble[i], Math.abs(c[3] - 100));
            }
            assertEquals("still ends at the finger", 500f, curves.get(curves.size() - 1)[4], 0f);
        }
        assertTrue(wobble[0] + " " + wobble[1], wobble[1] < wobble[0] / 2);
    }

    @Test public void packedPixelsComeBackExactly() {
        Random random = new Random(1);
        int[] scratch = new int[128 * 128];
        for (int kind = 0; kind < 4; kind++) {
            for (int size : new int[]{1, 2, 3, 128 * 32, 128 * 128}) {
                int[] pixels = new int[size];
                for (int i = 0; i < size; i++) {
                    pixels[i] = kind == 0 ? 0 : kind == 1 ? random.nextInt()
                            : kind == 2 ? i / 50 : i % 2;
                }
                int[] packed = PixelRuns.pack(pixels, scratch);
                assertTrue(packed.length <= pixels.length);
                int[] back = new int[size];
                PixelRuns.unpack(packed, back);
                assertArrayEquals(pixels, back);
            }
        }
        assertEquals(2, PixelRuns.pack(new int[128 * 128], scratch).length);
    }
}
