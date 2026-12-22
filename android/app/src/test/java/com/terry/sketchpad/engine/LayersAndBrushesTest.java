package com.terry.sketchpad.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LayersAndBrushesTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private Document d;
    private DrawingEngine engine;

    @Before public void start() {
        d = Document.blank();
        engine = new DrawingEngine(d, new BrushBox(), 128 << 20);
        engine.brushes.setColor(Color.BLUE);
    }

    private void use(Brush.Tool tool, float size, float opacity, float softness) {
        engine.brushes.choose(tool);
        Brush b = engine.brushes.current();
        b.setSize(size);
        b.setOpacity(opacity);
        b.setSoftness(softness);
        b.setSteadiness(0);
    }

    private void draw(float... xy) {
        engine.begin(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) {
            for (int k = 1; k <= 15; k++) {
                engine.move(xy[i - 2] + (xy[i] - xy[i - 2]) * k / 15, xy[i - 1] + (xy[i + 1] - xy[i - 1]) * k / 15);
            }
        }
        engine.finish(xy[xy.length - 2], xy[xy.length - 1]);
    }

    private Bitmap shown() {
        Bitmap b = d.sheet();
        engine.drawPage(new Canvas(b), false);
        return b;
    }

    /** Largest difference of any colour channel anywhere. */
    private static int difference(Bitmap a, Bitmap b) {
        int[] p = new int[a.getWidth() * a.getHeight()], q = new int[p.length];
        a.getPixels(p, 0, a.getWidth(), 0, 0, a.getWidth(), a.getHeight());
        b.getPixels(q, 0, a.getWidth(), 0, 0, a.getWidth(), a.getHeight());
        int most = 0;
        for (int i = 0; i < p.length; i++) {
            for (int s = 0; s < 32; s += 8) {
                most = Math.max(most, Math.abs((p[i] >> s & 255) - (q[i] >> s & 255)));
            }
        }
        return most;
    }

    @Test public void crossingItselfDoesNotDarkenAStroke() {
        for (Brush.Tool tool : new Brush.Tool[]{Brush.Tool.PEN, Brush.Tool.MARKER}) {
            engine.clear();
            use(tool, 40, 0.5f, 0);
            draw(200, 200, 600, 600, 600, 200, 200, 600);
            int crossing = Color.alpha(d.activeLayer().bitmap.getPixel(400, 400));
            int single = Color.alpha(d.activeLayer().bitmap.getPixel(300, 300));
            assertEquals(tool.name(), single, crossing);
            assertEquals(tool.name(), 128, single, 1);
            draw(200, 400, 600, 400);       // a second stroke does add up
            assertTrue(tool.name(), Color.alpha(d.activeLayer().bitmap.getPixel(400, 400)) > 180);
        }
    }

    @Test public void whatIsShownWhileDrawingIsWhatStays() {
        Random random = new Random(3);
        d.activeLayer().bitmap.eraseColor(0xFF88CC44);
        engine.addLayer();
        for (Brush.Tool tool : Brush.Tool.values()) {
            for (float layerOpacity : new float[]{1f, 0.4f}) {
                engine.setLayerOpacity(layerOpacity);
                engine.brushes.setColor(random.nextInt(0xFFFFFF));
                use(tool, 40, 0.6f, 0.7f);
                engine.begin(200, 200);
                engine.move(500, 300);
                engine.move(300, 600);
                engine.move(700, 500);
                engine.move(700, 500);
                Bitmap live = shown();
                Rect tail = new Rect();
                engine.tailBounds(tail);
                assertTrue("only solid lines have a tail", tail.isEmpty());
                // End where the line has been drawn to, so nothing new is added.
                Bitmap sheetEnd = live;
                engine.finishEarly();
                Bitmap after = shown();
                // Compare away from the last piece, which is only drawn at the end.
                for (int x = 200; x < 450; x += 3) {
                    for (int y = 180; y < 420; y += 3) {
                        int p = sheetEnd.getPixel(x, y), q = after.getPixel(x, y);
                        for (int s = 0; s < 24; s += 8) {
                            assertEquals(tool + " " + layerOpacity + " at " + x + "," + y,
                                    p >> s & 255, q >> s & 255, 3);
                        }
                    }
                }
            }
        }
    }

    @Test public void brushesStayInsideTheAreaTheyReport() {
        Random random = new Random(11);
        for (Brush.Tool tool : Brush.Tool.values()) {
            for (float size : new float[]{1, 7, 60, 200}) {
                Document page = Document.blank();
                DrawingEngine e = new DrawingEngine(page, new BrushBox(), 128 << 20);
                if (tool == Brush.Tool.ERASER) {
                    page.activeLayer().bitmap.eraseColor(Color.RED);
                }
                Bitmap before = page.activeLayer().bitmap.copy(Bitmap.Config.ARGB_8888, false);
                e.brushes.choose(tool);
                e.brushes.current().setSize(size);
                Rect area = new Rect(e.begin(600, 400));
                for (int i = 0; i < 12; i++) {
                    area.union(e.move(450 + random.nextInt(300), 300 + random.nextInt(200)));
                }
                // finish() reports whole squares; what matters is the curve itself.
                area.union(e.finish(600, 400));
                Bitmap now = page.activeLayer().bitmap;
                boolean marked = false;
                for (int y = 0; y < 800; y += 2) {
                    for (int x = 0; x < 1280; x += 2) {
                        if (now.getPixel(x, y) != before.getPixel(x, y)) {
                            marked = true;
                            assertTrue(tool + " " + size + " left " + area + " at " + x + "," + y, area.contains(x, y));
                        }
                    }
                }
                assertTrue(tool + " " + size + " leaves a mark", marked);
                e.undo();
                assertTrue(tool + " " + size + " undone exactly", before.sameAs(now));
            }
        }
    }

    @Test public void softEdgeFades() {
        use(Brush.Tool.SOFT, 100, 1, 1);
        draw(200, 400, 800, 400);
        Bitmap b = d.activeLayer().bitmap;
        int last = 256;
        for (int y = 400; y <= 446; y += 9) {
            int alpha = Color.alpha(b.getPixel(500, y));
            assertTrue("fades outwards", alpha < last);
            last = alpha;
        }
        assertTrue("solid in the middle", Color.alpha(b.getPixel(500, 400)) > 200);
        assertEquals("keeps its colour", Color.BLUE & 0xFFFFFF, b.getPixel(500, 420) & 0xFFFFFF);
    }

    @Test public void softTapIsStrongButALineHasNoBulgeAtItsStart() throws Exception {
        use(Brush.Tool.SOFT, 100, 1, 1);
        engine.begin(200, 200);
        engine.finish(200, 200);
        assertTrue(Color.alpha(d.activeLayer().bitmap.getPixel(200, 200)) > 200);
        draw(200, 500, 800, 500);
        int start = Color.alpha(d.activeLayer().bitmap.getPixel(200, 535));
        int middle = Color.alpha(d.activeLayer().bitmap.getPixel(500, 535));
        assertTrue(start + " " + middle, start <= middle);
        String shots = System.getenv("SCREENSHOTS");
        if (shots != null) {
            engine.clear();
            engine.brushes.setColor(0xFF20242A);
            int y = 60;
            for (BrushBox.Preset p : engine.brushes.presets()) {
                engine.brushes.use(p);
                draw(80, y, 500, y + 40, 900, y - 20, 1200, y + 20);
                y += 66;
            }
            java.io.FileOutputStream out = new java.io.FileOutputStream(new File(shots, "presets.png"));
            d.flatten().compress(Bitmap.CompressFormat.PNG, 100, out);
            out.close();
        }
    }

    @Test public void halfEraserLeavesHalf() {
        use(Brush.Tool.PEN, 60, 1, 0);
        draw(200, 400, 800, 400);
        use(Brush.Tool.ERASER, 60, 0.5f, 0);
        draw(500, 300, 500, 500, 500, 300);
        assertEquals(128, Color.alpha(d.activeLayer().bitmap.getPixel(500, 400)), 2);
        assertEquals(255, Color.alpha(d.activeLayer().bitmap.getPixel(300, 400)));
    }

    @Test public void discardingOnAnyBrushLeavesNoTrace() {
        use(Brush.Tool.SOFT, 80, 0.5f, 1);
        engine.begin(300, 300);
        engine.move(500, 500);
        engine.discard();
        use(Brush.Tool.PEN, 4, 1, 0);
        draw(1000, 700, 1100, 700);         // would carry leftovers from the sheet along
        assertEquals(0, d.activeLayer().bitmap.getPixel(400, 400));
        engine.undo();
        assertTrue(d.sheet().sameAs(d.activeLayer().bitmap));
        assertFalse(engine.canUndo());
    }

    @Test public void screenMatchesTheExportedPicture() {
        threeLayers();
        assertTrue(difference(shown(), d.flatten()) <= 1);
        int c = d.flatten().getPixel(400, 400), at = d.colorAt(400, 400);
        for (int s = 0; s < 24; s += 8) {
            assertEquals(c >> s & 255, at >> s & 255, 2);
        }
    }

    private void threeLayers() {
        use(Brush.Tool.PEN, 100, 1, 0);
        engine.brushes.setColor(Color.RED);
        draw(200, 400, 800, 400);
        engine.addLayer();
        engine.setLayerOpacity(0.5f);
        engine.brushes.setColor(Color.BLUE);
        draw(400, 200, 400, 600);
        engine.addLayer();
        engine.setLayerOpacity(0.8f);
        engine.brushes.setColor(0xFF00AA00);
        draw(200, 200, 700, 600);
    }

    @Test public void mergingLooksTheSame() {
        threeLayers();
        Bitmap before = d.flatten();
        assertTrue(engine.mergeDown());
        assertEquals(2, d.layers.size());
        assertTrue("merge down " + difference(before, d.flatten()), difference(before, d.flatten()) <= 3);
        engine.undo();
        assertEquals(3, d.layers.size());
        assertTrue(before.sameAs(d.flatten()));
        assertTrue(engine.mergeVisible());
        assertEquals(1, d.layers.size());
        assertTrue("merge all " + difference(before, d.flatten()), difference(before, d.flatten()) <= 3);
        engine.undo();
        assertTrue(before.sameAs(d.flatten()));
    }

    @Test public void mergingSkipsHiddenLayers() {
        threeLayers();
        engine.selectLayer(1);
        engine.setLayerVisible(1, false);
        assertFalse(engine.mergeDown());
        engine.selectLayer(2);
        assertFalse(engine.mergeDown());
        Layer hidden = d.layers.get(1);
        Bitmap before = d.flatten();
        assertTrue(engine.mergeVisible());
        assertEquals(2, d.layers.size());
        assertTrue(d.layers.contains(hidden));
        assertTrue(difference(before, d.flatten()) <= 3);
        assertTrue("the merged layer is active", d.activeLayer() != hidden);
    }

    @Test public void hiddenLayerCannotBeDrawnOn() {
        engine.setLayerVisible(0, false);
        engine.begin(100, 100);
        assertFalse(engine.isDrawing());
        engine.move(200, 200);
        engine.finish(300, 300);
        assertTrue(d.sheet().sameAs(d.activeLayer().bitmap));
        assertFalse(engine.canUndo());
    }

    /** Random work with everything mixed; undo and redo must retrace it exactly. */
    @Test public void undoRetracesLayerWorkExactly() {
        Random random = new Random(21);
        List<String> states = new ArrayList<String>();
        states.add(state());
        int steps = 0;
        while (steps < 40) {
            boolean worked = true;
            switch (random.nextInt(9)) {
                case 0: worked = engine.addLayer(); break;
                case 1: worked = engine.duplicateLayer(); break;
                case 2: worked = engine.deleteLayer(); break;
                case 3: worked = engine.moveLayer(random.nextBoolean() ? 1 : -1); break;
                case 4: worked = random.nextInt(3) == 0 && engine.mergeDown(); break;
                case 5: worked = random.nextInt(4) == 0; if (worked) { engine.clear(); } break;
                default:
                    engine.brushes.choose(Brush.Tool.values()[random.nextInt(5)]);
                    draw(random.nextInt(1280), random.nextInt(800), random.nextInt(1280), random.nextInt(800));
            }
            if (worked) {
                steps++;
                states.add(state());
            }
        }
        int undone = 0;
        while (engine.canUndo()) {
            engine.undo();
            undone++;
            assertEquals("undo " + undone, states.get(steps - undone), state());
        }
        assertTrue("remembers enough: " + undone, undone >= 12);
        for (int i = steps - undone + 1; i <= steps; i++) {
            assertTrue(engine.canRedo());
            engine.redo();
            assertEquals("redo to " + i, states.get(i), state());
        }
        assertFalse(engine.canRedo());
    }

    private String state() {
        StringBuilder s = new StringBuilder("active " + d.active);
        int[] pixels = new int[1280 * 800];
        for (Layer l : d.layers) {
            l.bitmap.getPixels(pixels, 0, 1280, 0, 0, 1280, 800);
            s.append(" ").append(l.name).append(":").append(java.util.Arrays.hashCode(pixels));
        }
        return s.toString();
    }

    @Test public void layerLimitHoldsAndFollowsMemory() {
        int added = 1;
        while (engine.addLayer()) {
            added++;
        }
        assertEquals(engine.maxLayers(), added);
        assertFalse(engine.duplicateLayer());
        assertEquals(12, engine.maxLayers());
        assertEquals(4, new DrawingEngine(Document.blank(), new BrushBox(), 48 << 20).maxLayers());
    }

    @Test public void savingKeepsLayersAndReusesUnchangedOnes() throws Exception {
        threeLayers();
        engine.setLayerVisible(0, false);
        engine.selectLayer(1);
        engine.renameLayer("  Sky  ");
        File file = new File(folder.getRoot(), "a.sketch");
        DocumentStore.Snapshot first = new DocumentStore.Snapshot(d);
        assertEquals(3, first.changedLayers());
        first.write(file);
        draw(900, 100, 1000, 100);
        DocumentStore.Snapshot second = new DocumentStore.Snapshot(d);
        assertEquals("only the changed layer", 1, second.changedLayers());
        draw(900, 200, 1000, 200);          // while the save is waiting its turn
        second.write(file);
        assertEquals("the later stroke still needs saving", 1, new DocumentStore.Snapshot(d).changedLayers());
        DocumentStore.save(d, file);
        Document back = DocumentStore.load(file);
        assertEquals(1, back.active);
        assertFalse(back.layers.get(0).visible);
        assertEquals("Sky", back.layers.get(1).name);
        assertEquals(0.5f, back.layers.get(1).opacity, 0.001f);
        for (int i = 0; i < 3; i++) {
            assertTrue("layer " + i, d.layers.get(i).bitmap.sameAs(back.layers.get(i).bitmap));
        }
        assertEquals("nothing to compress after opening", 0, new DocumentStore.Snapshot(back).changedLayers());
        engine.undo();
        assertEquals("undo counts as a change", 1, new DocumentStore.Snapshot(d).changedLayers());
    }

    @Test public void brushBoxRemembersEverything() {
        BrushBox box = new BrushBox();
        box.setColor(0xFF123456);
        box.colorUsed();
        box.setColor(0xFFABCDEF);
        box.colorUsed();
        box.choose(Brush.Tool.MARKER);
        box.current().setSize(77);
        assertTrue(box.addPreset("Mine"));
        box.choose(Brush.Tool.ERASER);
        BrushBox back = BrushBox.restore(box.save());
        assertTrue(back.erasing());
        assertEquals(Brush.Tool.MARKER, back.paintTool());
        assertEquals(0xFFABCDEF, back.color());
        assertEquals(box.recent(), back.recent());
        assertEquals("Mine", back.presets().get(0).name);
        assertEquals(77f, back.presets().get(0).brush.size(), 0f);
        back.setColor(Color.RED);
        assertFalse("a colour puts the eraser away", back.erasing());
        assertEquals(77f, back.current().size(), 0f);
        back.deletePreset(back.presets().get(0));
        assertEquals("Fine pen", back.presets().get(0).name);
        back.deletePreset(back.presets().get(0));
        assertEquals("built-in ones stay", "Fine pen", back.presets().get(0).name);
    }

    @Test public void damagedBrushSettingsAreHarmless() {
        String good = new BrushBox().save();
        for (String bad : new String[]{"", "{", "[]", "{}", good.substring(0, good.length() / 2),
                good.replace("PEN", "SPOON"), good.replace("0.2", "1e99")}) {
            BrushBox box = BrushBox.restore(bad);
            assertNotNull(box.current());
            assertTrue(box.current().size() >= Brush.MIN_SIZE && box.current().steadiness() <= 1);
        }
    }
}
