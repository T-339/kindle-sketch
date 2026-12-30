package com.terry.sketchpad.storage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Random;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GifWriterTest {
    /** Kind 0 is a line drawing, 1 a photo, 2 pure noise. */
    private static Bitmap picture(int kind, int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.WHITE);
        Random r = new Random(kind + w);
        if (kind == 0) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStrokeWidth(5);
            for (int color : new int[]{Color.BLACK, 0xFFB3261E, 0xFF1C4FC4}) {
                p.setColor(color);
                new Canvas(b).drawLine(r.nextInt(w), r.nextInt(h), r.nextInt(w), r.nextInt(h), p);
            }
        } else {
            int[] p = new int[w * h];
            for (int i = 0; i < p.length; i++) {
                int x = i % w, y = i / w;
                p[i] = kind == 2 ? 0xFF000000 | r.nextInt(1 << 24)
                        : Color.rgb(x * 255 / w, y * 255 / h, (int) (127 + 120 * Math.sin(x / 30.0 + y / 50.0)));
            }
            b.setPixels(p, 0, w, 0, 0, w, h);
        }
        return b;
    }

    @Test public void theFirstFrameReadsBackAsItWas() throws Exception {
        String folder = System.getenv("SCREENSHOTS");
        for (int kind = 0; kind < 3; kind++) {
            for (int[] size : new int[][]{{640, 400}, {333, 77}, {1, 1}}) {
                Bitmap one = picture(kind, size[0], size[1]), two = picture(0, size[0], size[1]);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                GifWriter gif = new GifWriter(out);
                gif.write(GifWriter.frame(one), 20);
                gif.write(GifWriter.frame(two), 33);
                gif.finish();
                byte[] all = out.toByteArray();
                if (folder != null) {
                    FileOutputStream f = new FileOutputStream(new File(folder, "gif-" + kind + "-" + size[0] + ".gif"));
                    f.write(all);
                    f.close();
                    f = new FileOutputStream(new File(folder, "gif-" + kind + "-" + size[0] + ".png"));
                    one.compress(Bitmap.CompressFormat.PNG, 100, f);
                    f.close();
                }
                Bitmap back = BitmapFactory.decodeByteArray(all, 0, all.length);
                assertEquals(size[0], back.getWidth());
                assertEquals(size[1], back.getHeight());
                long off = 0;
                for (int y = 0; y < size[1]; y++) {
                    for (int x = 0; x < size[0]; x++) {
                        int a = one.getPixel(x, y), b = back.getPixel(x, y);
                        off += Math.abs(Color.red(a) - Color.red(b)) + Math.abs(Color.green(a) - Color.green(b))
                                + Math.abs(Color.blue(a) - Color.blue(b));
                    }
                }
                double mean = off / 3.0 / size[0] / size[1];
                assertTrue("kind " + kind + ": " + mean, mean < new double[]{0.5, 9.5, 20}[kind]);
            }
        }
    }

    @Test public void backAndForthShowsBothEndsOnce() {
        assertEquals(Arrays.asList(0, 1, 2, 3, 2, 1), FilmSaver.order(4, true));
        assertEquals(Arrays.asList(0, 1, 2, 3), FilmSaver.order(4, false));
        assertEquals(Arrays.asList(0, 1), FilmSaver.order(2, true));
    }
}
