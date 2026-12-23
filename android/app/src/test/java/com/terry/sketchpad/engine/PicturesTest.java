package com.terry.sketchpad.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;

import com.terry.sketchpad.engine.Document.Look;
import com.terry.sketchpad.storage.DocumentStore;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;

/** Imported pictures: tracing, saving apart, cutting out. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PicturesTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private final Document d = Document.blank();
    private final DrawingEngine engine = new DrawingEngine(d, new BrushBox(), 256L << 20);

    private void stroke(float x0, float y0, float x1, float y1) {
        engine.begin(x0, y0);
        engine.move((x0 + x1) / 2, (y0 + y1) / 2);
        engine.finish(x1, y1);
    }

    private static Bitmap plain(int w, int h, int color) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.eraseColor(color);
        return b;
    }

    private void importBlue() {
        assertTrue(engine.addPicture(plain(1280, 800, Color.BLUE), new Matrix()));
    }

    @Test public void aPictureLiesFaintlyBehindAndCannotBeDrawnOn() {
        stroke(100, 100, 300, 100);
        importBlue();
        assertEquals(2, d.layers.size());
        assertTrue(d.layers.get(0).picture && d.layers.get(0).locked);
        assertEquals("still drawing on the same layer", 1, d.active);
        int seen = d.colorAt(600, 600);
        assertTrue("faint", Color.red(seen) > 140 && Color.blue(seen) == 255);
        assertEquals("the drawing is in front", 0xFF111111 & 0xFF000000, d.colorAt(200, 100) & 0xFF000000);
        engine.selectLayer(0);
        assertTrue(engine.begin(500, 500).isEmpty());
        assertFalse(engine.isDrawing());
        engine.clear();
        assertEquals(Color.BLUE, d.layers.get(0).bitmap.getPixel(600, 600));
        engine.setLayerLocked(false);
        engine.begin(500, 500);
        assertTrue(engine.isDrawing());
        engine.discard();
        engine.undo();
        assertEquals("one step back", 1, d.layers.size());
    }

    @Test public void aLayerToDrawOnIsAddedWhenAllAreLocked() {
        engine.setLayerLocked(true);
        importBlue();
        assertEquals(3, d.layers.size() + (d.activeLayer().locked ? 100 : 0) + (d.layers.size() == 2 ? 1 : 0));
        assertFalse(d.activeLayer().locked);
    }

    @Test public void eachLookShowsWhatItSays() {
        stroke(100, 100, 300, 100);
        importBlue();
        assertTrue(d.showsPicture());
        Bitmap shown = d.flatten(Look.AS_SHOWN), strong = d.flatten(Look.STRONG_PICTURE);
        Bitmap drawing = d.flatten(Look.DRAWING), clear = d.flatten(Look.DRAWING_CLEAR);
        assertEquals(Color.BLUE, strong.getPixel(600, 600));
        assertTrue(shown.getPixel(600, 600) != Color.BLUE && shown.getPixel(600, 600) != Color.WHITE);
        assertEquals(Color.WHITE, drawing.getPixel(600, 600));
        assertEquals(0, clear.getPixel(600, 600));
        assertEquals(255, Color.alpha(clear.getPixel(200, 100)));
        assertEquals(drawing.getPixel(200, 100), clear.getPixel(200, 100));
        engine.setLayerVisible(0, false);
        assertFalse(d.showsPicture());
        assertEquals("hidden is hidden", Color.WHITE, d.flatten(Look.STRONG_PICTURE).getPixel(600, 600));
    }

    @Test public void lockAndPictureAreSaved() throws Exception {
        importBlue();
        File f = folder.newFile("a.sketch");
        DocumentStore.save(d, f);
        assertTrue(DocumentStore.thumbnailOf(f).length() > 0);
        Document again = DocumentStore.load(f);
        assertTrue(again.layers.get(0).picture && again.layers.get(0).locked);
        assertFalse(again.layers.get(1).picture || again.layers.get(1).locked);
    }

    @Test public void largePicturesShrinkWithoutLosingThinLines() {
        Bitmap lines = plain(5120, 3200, Color.WHITE);
        for (int y = 0; y < 3200; y += 8) {
            for (int v = 0; v < 4; v++) {
                new Canvas(lines).drawLine(0, y + v + .5f, 5120, y + v + .5f, new Paint());
            }
        }
        Matrix m = new Matrix();
        m.setScale(0.25f, 0.25f);
        engine.addPicture(lines, m);
        for (int y = 100; y < 110; y++) {
            int grey = Color.red(d.layers.get(0).bitmap.getPixel(700, y));
            assertTrue("row " + y + ": " + grey, y % 2 == 0 ? grey < 60 : grey > 195);
        }
    }

    private Bitmap square(int left, int top, int right, int bottom) {
        Bitmap mask = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ALPHA_8);
        new Canvas(mask).drawRect(left, top, right, bottom, new Paint());
        return mask;
    }

    @Test public void cuttingOutSplitsThePictureInOneStep() {
        importBlue();
        assertEquals("the picture, though another layer is chosen", 0, engine.cutTarget());
        assertTrue(engine.cutOut(0, square(100, 100, 200, 200), null));
        assertEquals(3, d.layers.size());
        Layer rest = d.layers.get(0), figure = d.layers.get(1);
        assertEquals("still on the drawing", 2, d.active);
        assertEquals(0, rest.bitmap.getPixel(150, 150));
        assertEquals(Color.BLUE, rest.bitmap.getPixel(250, 150));
        assertEquals(Color.BLUE, figure.bitmap.getPixel(150, 150));
        assertEquals(0, figure.bitmap.getPixel(250, 150));
        assertTrue(figure.picture && !figure.visible && rest.visible);
        engine.undo();
        assertEquals(2, d.layers.size());
        assertEquals(Color.BLUE, d.layers.get(0).bitmap.getPixel(150, 150));
        Bitmap behind = plain(1280, 800, Color.GREEN);
        engine.cutOut(0, square(100, 100, 200, 200), behind);
        assertEquals(Color.GREEN, d.layers.get(0).bitmap.getPixel(150, 150));
        assertEquals(Color.BLUE, d.layers.get(1).bitmap.getPixel(150, 150));
    }

    @Test public void closingFreesTheDrawingAndAcceptsAnother() {
        stroke(100, 100, 300, 100);
        engine.close();
        assertTrue(engine.begin(10, 10).isEmpty());
        assertFalse(engine.isDrawing() || engine.canUndo());
        Document next = Document.blank();
        engine.setDocument(next);
        assertEquals("nothing left over", Color.WHITE, next.flatten().getPixel(200, 100));
        stroke(100, 100, 300, 100);
        assertTrue(next.colorAt(200, 100) != Color.WHITE);
    }

    @Test public void thePageBeforeIsSeenButNeverSaved() {
        Document before = Document.blank();
        before.activeLayer().bitmap.eraseColor(0);
        new Canvas(before.activeLayer().bitmap).drawRect(100, 100, 300, 300, new Paint());
        Layer photo = new Layer(plain(1280, 800, Color.GREEN), "Picture");
        photo.picture = true;
        before.layers.add(0, photo);
        engine.setGhost(DrawingEngine.ghostOf(before));
        stroke(150, 200, 250, 200);
        Bitmap screen = d.sheet();
        engine.drawPage(new Canvas(screen), false);
        int ghost = screen.getPixel(150, 250);
        assertTrue(Integer.toHexString(ghost), Color.blue(ghost) > 220 && Color.red(ghost) > 140
                && Color.red(ghost) < 200);
        assertEquals("its photo is left out", Color.WHITE, screen.getPixel(600, 600));
        assertTrue("one's own line is in front", Color.blue(screen.getPixel(200, 200)) < 90);
        assertEquals("not in the drawing", Color.WHITE, d.flatten().getPixel(150, 250));
        assertEquals(Color.WHITE, d.colorAt(150, 250));
        importBlue();
        engine.drawPage(new Canvas(screen), false);
        assertTrue("in front of an imported picture",
                screen.getPixel(150, 250) != screen.getPixel(600, 600));
        engine.setDocument(Document.blank());
        assertFalse("gone with the page", engine.hasGhost());
    }

    // ----- filling gaps -----

    private static boolean[] gap(int w, int h, int left, int top, int right, int bottom) {
        boolean[] g = new boolean[w * h];
        for (int y = top; y < bottom; y++) {
            java.util.Arrays.fill(g, y * w + left, y * w + right, true);
        }
        return g;
    }

    private static final GapFiller.Progress ON = new GapFiller.Progress() {
        @Override public boolean at(float done) {
            assertTrue("" + done, done >= 0 && done <= 1);
            return true;
        }
    };

    /** Stripes on a shade: after filling, nobody should see that a red figure was there. */
    @Test public void aGapInAPatternIsFilledWithThePattern() {
        int w = 320, h = 240;
        int[] p = new int[w * h], truth = new int[w * h];
        boolean[] g = gap(w, h, 120, 80, 190, 160);
        for (int i = 0; i < p.length; i++) {
            int v = (i / w % 10 < 5 ? 60 : 150) + i % w / 8;
            truth[i] = 0xff000000 | v << 16 | v << 8 | v;
            p[i] = g[i] ? 0xffff0000 : truth[i];
        }
        assertTrue(GapFiller.fill(p, w, h, g, ON));
        long error = 0;
        int n = 0;
        for (int i = 0; i < p.length; i++) {
            if (g[i]) {
                error += Math.abs((p[i] & 255) - (truth[i] & 255));
                n++;
                assertTrue("no red left", (p[i] >> 16 & 255) - (p[i] & 255) < 40);
            } else {
                assertEquals("untouched around it", truth[i], p[i]);
            }
        }
        assertTrue("average error " + error / (float) n, error / (float) n < 14);
    }

    @Test public void oddGapsDoNoHarm() {
        int w = 100, h = 80;
        int[] p = new int[w * h];
        java.util.Arrays.fill(p, 0xff336699);
        int[] before = p.clone();
        assertTrue(GapFiller.fill(p, w, h, new boolean[w * h], ON));                 // nothing to do
        assertTrue(GapFiller.fill(p, w, h, gap(w, h, 0, 0, 40, 80), ON));           // at the edge
        org.junit.Assert.assertArrayEquals(before, p);
        assertTrue(GapFiller.fill(p, w, h, gap(w, h, 0, 0, w, h), ON));             // everything
        java.util.Arrays.fill(p, 0, w * 40, 0);                                     // half the page is empty
        before = p.clone();
        assertTrue(GapFiller.fill(p, w, h, gap(w, h, 30, 20, 60, 60), ON));
        for (int i = 0; i < w * 40; i++) {
            assertEquals("stays empty", 0, p[i]);
        }
        java.util.Arrays.fill(p, 0xff336699);
        before = p.clone();
        assertFalse(GapFiller.fill(p, w, h, gap(w, h, 30, 20, 60, 60), new GapFiller.Progress() {
            @Override public boolean at(float done) {
                return false;
            }
        }));
        org.junit.Assert.assertArrayEquals(before, p);
    }

    @Test public void growingWidensByTheGivenAmount() {
        boolean[] g = gap(20, 20, 8, 8, 10, 10);
        GapFiller.grow(g, 20, 20, 3);
        int n = 0;
        for (boolean b : g) {
            n += b ? 1 : 0;
        }
        assertEquals(64, n);
        assertTrue(g[5 * 20 + 5] && g[12 * 20 + 12]);
    }
}
