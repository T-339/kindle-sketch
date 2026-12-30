package com.terry.sketchpad.engine;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ShapesTest {
    private Document d;
    private DrawingEngine engine;

    @Before public void start() {
        d = Document.blank();
        engine = new DrawingEngine(d, new BrushBox(), 128 << 20);
        engine.brushes.setColor(Color.BLUE);
        use(Brush.Tool.PEN, 6, 1);
    }

    private void use(Brush.Tool tool, float size, float opacity) {
        engine.brushes.choose(tool);
        engine.brushes.current().setSize(size);
        engine.brushes.current().setOpacity(opacity);
    }

    /** With a detour, and shown on the way as on the screen. */
    private void drag(float x0, float y0, float x1, float y1) {
        engine.begin(x0, y0);
        engine.move(1200, 700);
        shown();
        engine.move(40, 760);
        shown();
        engine.move(x1, y1);
        engine.finish(x1, y1);
    }

    private Bitmap shown() {
        Bitmap b = d.sheet();
        engine.drawPage(new Canvas(b), false);
        return b;
    }

    private int at(int x, int y) {
        return d.activeLayer().bitmap.getPixel(x, y);
    }

    private Rect used() {
        Rect r = new Rect();
        Bitmap b = d.activeLayer().bitmap;
        int[] p = new int[b.getWidth() * b.getHeight()];
        b.getPixels(p, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
        for (int i = 0; i < p.length; i++) {
            if (p[i] != 0) {
                int x = i % b.getWidth(), y = i / b.getWidth();
                r.union(new Rect(x, y, x + 1, y + 1));
            }
        }
        return r;
    }

    @Test public void aLineIsStraightAndLeavesNothingOfItsDetours() {
        engine.shapes.choose(Shape.LINE);
        drag(100, 200, 700, 200);
        assertEquals(Color.BLUE, at(400, 200));
        Rect r = used();
        assertTrue(r.toString(), new Rect(95, 195, 706, 206).contains(r));
    }

    @Test public void everyShapeWithEveryBrushIsShownAsItStaysAndCanBeUndone() {
        engine.shapes.setActive(false);
        engine.begin(100, 100);
        engine.move(900, 600);
        engine.finish(900, 600);
        Bitmap before = shown();
        for (Brush.Tool tool : Brush.Tool.values()) {
            for (Shape s : tool == Brush.Tool.ERASER ? new Shape[0] : Shape.values()) {
                for (int filled = 0; filled < 2; filled++) {
                    String name = tool + " " + s + " " + filled;
                    use(tool, 30, 0.6f);
                    engine.shapes.choose(s);
                    engine.shapes.filled = filled == 1;
                    engine.begin(900, 650);
                    engine.move(20, 30);
                    shown();
                    engine.move(300, 150);
                    Bitmap live = shown();
                    engine.finish(300, 150);
                    Bitmap after = shown();
                    int most = 0;
                    for (int y = 0; y < d.height; y += 3) {
                        for (int x = 0; x < d.width; x += 3) {
                            most = Math.max(most, Math.abs(Color.red(live.getPixel(x, y)) - Color.red(after.getPixel(x, y))));
                        }
                    }
                    assertTrue(name + " " + most, most <= 3);
                    assertFalse(name, before.sameAs(after));
                    engine.undo();
                    assertTrue(name + " undone", before.sameAs(shown()));
                    engine.redo();
                    assertTrue(name + " redone", after.sameAs(shown()));
                    engine.undo();
                }
            }
        }
    }

    @Test public void whatIsReportedForRedrawingCoversEveryChange() {
        engine.shapes.choose(Shape.ELLIPSE);
        engine.shapes.filled = true;
        Bitmap screen = shown();
        float[][] path = {{300, 300}, {900, 700}, {350, 340}, {60, 90}, {500, 310}, {301, 300}};
        for (int i = 0; i <= path.length; i++) {
            Rect r = new Rect(i == 0 ? engine.begin(300, 300) : i == path.length ? engine.finish(300, 300)
                    : engine.move(path[i][0], path[i][1]));
            Canvas c = new Canvas(screen);
            c.clipRect(r);
            engine.drawPage(c, false);
            assertTrue("step " + i, screen.sameAs(shown()));
        }
        assertFalse("ended where it began: nothing drawn, nothing to undo", engine.canUndo());
        assertTrue(used().isEmpty());
    }

    @Test public void outlinesAndFilling() {
        engine.shapes.choose(Shape.RECTANGLE);
        drag(700, 600, 300, 200);
        assertEquals(Color.BLUE, at(300, 400));
        assertEquals(Color.BLUE, at(500, 200));
        assertEquals(0, at(500, 400));
        engine.undo();
        engine.shapes.filled = true;
        drag(700, 600, 300, 200);
        assertEquals(Color.BLUE, at(500, 400));
        engine.undo();
        engine.shapes.choose(Shape.ELLIPSE);
        drag(300, 200, 700, 600);
        assertEquals(Color.BLUE, at(500, 400));
        assertEquals("corners stay empty", 0, at(320, 220));
        engine.undo();
        engine.shapes.choose(Shape.TRIANGLE);
        drag(300, 200, 700, 600);
        assertEquals(Color.BLUE, at(500, 400));
        assertEquals(0, at(320, 220));
    }

    @Test public void tidyShapesAndTheGrid() {
        float[] end = {500, 220};
        Shape.RECTANGLE.straighten(100, 100, end, 15);
        assertArrayEquals(new float[]{500, 500}, end, 0);
        end = new float[]{-200, 130};
        Shape.LINE.straighten(100, 100, end, 15);
        assertArrayEquals(new float[]{-200, 100}, end, 0);
        end = new float[]{103, 10};
        Shape.ARROW.straighten(100, 100, end, 15);
        assertArrayEquals(new float[]{100, 10}, end, 0);
        end = new float[]{10, 180};
        Shape.LINE.straighten(100, 100, end, 45);
        assertArrayEquals(new float[]{10, 190}, end, 0);

        engine.shapes.choose(Shape.RECTANGLE);
        engine.shapes.grid = true;
        engine.shapes.setGridSize(40);
        drag(213, 187, 590, 412);
        assertEquals(new Rect(197, 197, 603, 403), used());
        engine.undo();
        engine.shapes.grid = false;         // what cannot be seen does not pull
        drag(213, 187, 590, 412);
        assertEquals(new Rect(210, 184, 593, 415), used());
    }

    @Test public void eraserAndFreeDrawingIgnoreShapes() {
        engine.shapes.choose(Shape.RECTANGLE);
        engine.shapes.filled = true;
        drag(200, 200, 600, 600);
        use(Brush.Tool.ERASER, 20, 1);
        engine.begin(300, 300);
        engine.move(400, 300);
        engine.finish(500, 300);
        assertEquals(0, at(400, 300));
        assertEquals("a rubbed line, not a rubbed rectangle", Color.BLUE, at(400, 340));
    }

    @Test public void takenBackByASecondFingerOrEndedByTheSystem() {
        engine.shapes.choose(Shape.LINE);
        engine.begin(100, 100);
        engine.move(600, 500);
        shown();
        engine.discard();
        assertTrue(used().isEmpty());
        assertFalse(engine.canUndo());
        engine.begin(100, 100);
        engine.move(600, 100);
        engine.finishEarly();
        assertEquals(Color.BLUE, at(350, 100));
    }

    @Test public void settingsAreKeptAndDamagedOnesDoNoHarm() {
        engine.shapes.choose(Shape.TRIANGLE);
        engine.shapes.filled = engine.shapes.grid = engine.shapes.regular = true;
        engine.shapes.snap = false;
        engine.shapes.setGridSize(80);
        ShapeBox b = new ShapeBox();
        b.restore(engine.shapes.save());
        assertEquals(engine.shapes.save(), b.save());
        assertFalse("starts with free drawing", b.active());
        for (String bad : new String[]{"", "{}", "nonsense", "{\"shape\":\"BLOB\",\"gridSize\":0}", "[1]"}) {
            ShapeBox c = new ShapeBox();
            c.restore(bad);
            assertEquals(40, c.gridSize());
            assertEquals(Shape.LINE, c.shape());
        }
    }
}
