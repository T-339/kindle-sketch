package com.terry.sketchpad.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Color;

import com.terry.sketchpad.storage.DocumentStore;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Random;

/**
 * Real pixels. The test library can only draw for real on newer Android
 * versions, so this runs on 14; the same drawing calls exist in 4.4.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PixelsTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private DrawingEngine engine;

    @Before public void start() {
        engine = new DrawingEngine(Document.blank(), new BrushBox(), 128 << 20);
        engine.brushes.setColor(Color.BLUE);
        engine.brushes.current().setSize(10);
        engine.brushes.choose(Brush.Tool.ERASER);
        engine.brushes.current().setSize(30);
        engine.brushes.choose(Brush.Tool.PEN);
    }

    private Bitmap layer() {
        return engine.document().activeLayer().bitmap;
    }

    private void line(float x0, float y0, float x1, float y1) {
        engine.begin(x0, y0);
        for (int i = 1; i < 20; i++) {
            engine.move(x0 + (x1 - x0) * i / 20, y0 + (y1 - y0) * i / 20);
        }
        engine.finish(x1, y1);
    }

    private static boolean same(Bitmap a, Bitmap b) {
        return a.sameAs(b);
    }

    private Bitmap copy() {
        return layer().copy(Bitmap.Config.ARGB_8888, false);
    }

    @Test public void strokesAreSeparate() {
        line(100, 100, 300, 100);
        line(500, 100, 700, 100);
        assertEquals(Color.BLUE, layer().getPixel(100, 100));
        assertEquals(Color.BLUE, layer().getPixel(200, 100));
        assertEquals(Color.BLUE, layer().getPixel(300, 100));
        assertEquals(Color.BLUE, layer().getPixel(600, 100));
        for (int x = 310; x < 490; x++) {
            assertEquals("joined at " + x, 0, layer().getPixel(x, 100));
        }
    }

    @Test public void tapMakesADot() {
        engine.begin(50, 50);
        engine.finish(50, 50);
        assertEquals(Color.BLUE, layer().getPixel(50, 50));
        assertEquals(Color.BLUE, layer().getPixel(47, 50));
        assertEquals(0, layer().getPixel(60, 50));
    }

    @Test public void eraserMakesTransparent() {
        line(100, 100, 300, 100);
        engine.brushes.choose(Brush.Tool.ERASER);
        line(200, 50, 200, 150);
        assertEquals(0, layer().getPixel(200, 100));
        assertEquals(Color.BLUE, layer().getPixel(120, 100));
        assertEquals(Color.WHITE, engine.document().flatten().getPixel(200, 100));
    }

    @Test public void undoAndRedoAreExact() {
        Random random = new Random(9);
        java.util.ArrayList<Bitmap> states = new java.util.ArrayList<Bitmap>();
        states.add(copy());
        for (int i = 0; i < 25; i++) {
            engine.brushes.setColor(random.nextInt(0xFFFFFF));
            engine.brushes.choose(Brush.Tool.values()[i % 5]);      // every tool takes a turn
            // Some lines leave the page on purpose.
            line(random.nextInt(1400) - 60, random.nextInt(900) - 50,
                    random.nextInt(1400) - 60, random.nextInt(900) - 50);
            states.add(copy());
        }
        for (int i = 24; i >= 0; i--) {
            assertTrue(engine.canUndo());
            engine.undo();
            assertTrue("undo to " + i, same(states.get(i), layer()));
        }
        assertFalse(engine.canUndo());
        for (int i = 1; i <= 25; i++) {
            engine.redo();
            assertTrue("redo to " + i, same(states.get(i), layer()));
        }
        assertFalse(engine.canRedo());
        engine.undo();
        line(10, 10, 20, 20);
        assertFalse("a new stroke ends redo", engine.canRedo());
    }

    @Test public void discardTakesTheStrokeBack() {
        line(100, 100, 300, 100);
        Bitmap before = copy();
        engine.begin(100, 90);
        engine.move(300, 120);
        engine.move(400, 220);
        engine.discard();
        assertTrue(same(before, layer()));
        engine.undo();
        assertEquals(0, layer().getPixel(200, 100));
    }

    @Test public void clearCanBeUndone() {
        line(100, 100, 300, 100);
        Bitmap before = copy();
        engine.clear();
        assertEquals(0, layer().getPixel(200, 100));
        engine.undo();
        assertTrue(same(before, layer()));
    }

    @Test public void saveAndReopen() throws IOException {
        line(100, 100, 300, 140);
        engine.document().activeLayer().name = "Büro \"1\"";
        engine.document().activeLayer().opacity = 0.5f;
        File file = new File(folder.getRoot(), "a.sketch");
        DocumentStore.save(engine.document(), file);
        Document back = DocumentStore.load(file);
        assertTrue(same(layer(), back.activeLayer().bitmap));
        assertEquals("Büro \"1\"", back.activeLayer().name);
        assertEquals(0.5f, back.activeLayer().opacity, 0f);
        assertTrue(back.activeLayer().bitmap.isMutable());
        engine.setDocument(back);
        line(500, 500, 600, 500);       // still editable
        assertEquals(Color.BLUE, layer().getPixel(550, 500));
    }

    @Test public void eraserWorksAfterReopeningAFullPage() throws IOException {
        layer().eraseColor(Color.RED);
        File file = new File(folder.getRoot(), "a.sketch");
        DocumentStore.save(engine.document(), file);
        engine.setDocument(DocumentStore.load(file));
        engine.brushes.choose(Brush.Tool.ERASER);
        line(200, 50, 200, 150);
        assertEquals(0, layer().getPixel(200, 100));
    }

    @Test public void damagedSaveFallsBackToThePreviousOne() throws IOException {
        File file = new File(folder.getRoot(), "a.sketch");
        line(100, 100, 300, 100);
        DocumentStore.save(engine.document(), file);
        line(100, 300, 300, 300);
        DocumentStore.save(engine.document(), file);
        RandomAccessFile f = new RandomAccessFile(file, "rw");
        f.setLength(f.length() / 2);
        f.close();
        Document back = DocumentStore.load(file);
        assertEquals(Color.BLUE, back.activeLayer().bitmap.getPixel(200, 100));
        assertEquals(0, back.activeLayer().bitmap.getPixel(200, 300));
        assertTrue(new File(file.getPath() + ".damaged").exists());
        assertTrue(DocumentStore.exists(file));
    }

    @Test public void crashBetweenRenamesLosesNothing() throws IOException {
        File file = new File(folder.getRoot(), "a.sketch");
        line(100, 100, 300, 100);
        DocumentStore.save(engine.document(), file);
        assertTrue(file.renameTo(new File(file.getPath() + ".bak")));
        assertTrue(DocumentStore.exists(file));
        assertEquals(Color.BLUE, DocumentStore.load(file).activeLayer().bitmap.getPixel(200, 100));
    }
}
