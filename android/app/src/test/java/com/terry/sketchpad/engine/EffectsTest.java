package com.terry.sketchpad.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.nio.IntBuffer;
import java.util.Random;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class EffectsTest {
    private static Bitmap drawing() {
        Bitmap b = Bitmap.createBitmap(400, 250, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFCC3322);
        c.drawCircle(120, 110, 50, p);
        p.setColor(0x802244CC);
        c.drawRect(100, 100, 300, 200, p);
        p.setColor(Color.BLACK);
        p.setStrokeWidth(4);
        c.drawLine(30, 230, 380, 60, p);
        return b;
    }

    private static Bitmap photo() {
        Random r = new Random(5);
        Bitmap b = Bitmap.createBitmap(400, 250, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < 250; y++) {
            for (int x = 0; x < 400; x++) {
                b.setPixel(x, y, Color.rgb(x * 255 / 400, y, (x / 40 + y / 40) % 2 * 100 + r.nextInt(20)));
            }
        }
        return b;
    }

    private static int[] raw(Bitmap b) {
        int[] p = new int[b.getWidth() * b.getHeight()];
        b.copyPixelsToBuffer(IntBuffer.wrap(p));
        return p;
    }

    @Test public void everyEffectAtEveryStrengthGivesAValidPictureAndLeavesTheSource() {
        for (Bitmap source : new Bitmap[]{drawing(), photo()}) {
            int[] before = raw(source);
            for (Effect e : Effect.values()) {
                for (float s : e.hasStrength() ? new float[]{0, e.start, 1} : new float[]{0}) {
                    Bitmap b = Effects.apply(source, e, s, 0xFFEE8800, 1);
                    assertEquals(400, b.getWidth());
                    assertEquals(250, b.getHeight());
                    for (int v : raw(b)) {
                        int a = v >>> 24;
                        assertTrue(e + " " + s + " " + Integer.toHexString(v),
                                (v >> 16 & 255) <= a && (v >> 8 & 255) <= a && (v & 255) <= a);
                    }
                    boolean seen = !e.isBehind() || source.getPixel(0, 0) == 0;     // else there are no edges
                    if (seen && (e.start == s || !e.hasStrength())) {
                        assertFalse(e + " does something", b.sameAs(source));
                    }
                }
            }
            org.junit.Assert.assertArrayEquals(before, raw(source));
        }
    }

    @Test public void theQuickPreviewLooksLikeTheResult() {
        for (Bitmap source : new Bitmap[]{drawing(), photo()}) {
            Bitmap small = Bitmap.createScaledBitmap(source, 200, 125, true);
            for (Effect e : Effect.values()) {
                if (e == Effect.SKETCH || e == Effect.PIXELS || e == Effect.SHARPEN) {
                    continue;           // these are made of single pixels, so they do differ in detail
                }
                Bitmap whole = Bitmap.createScaledBitmap(Effects.apply(source, e, Math.max(0, e.start), Color.RED, 1),
                        200, 125, true);
                Bitmap quick = Effects.apply(small, e, Math.max(0, e.start), Color.RED, 0.5f);
                int[] a = raw(whole), b = raw(quick);
                long sum = 0;
                for (int i = 0; i < a.length; i++) {
                    for (int k = 0; k < 32; k += 8) {
                        sum += Math.abs((a[i] >>> k & 255) - (b[i] >>> k & 255));
                    }
                }
                assertTrue(e + " " + sum / 4.0 / a.length, sum / 4.0 / a.length < 6);
            }
        }
    }

    @Test public void blurKeepsAnEvenAreaAndSpreadsADot() {
        int[] even = new int[60 * 40];
        java.util.Arrays.fill(even, 0xFF336699);
        Effects.blur(even, 60, 40, 30);
        for (int v : even) {
            assertEquals(0xFF336699, v);
        }
        int[] dot = new int[101 * 81];
        dot[40 * 101 + 50] = 0xFF000000;
        Effects.blur(dot, 101, 81, 4);
        assertEquals("the same both ways", dot[40 * 101 + 53], dot[43 * 101 + 50]);
        assertEquals("the same to left and right", dot[40 * 101 + 47], dot[40 * 101 + 53]);
        assertTrue(dot[40 * 101 + 50] >>> 24 > dot[40 * 101 + 53] >>> 24);
        assertEquals(0, dot[40 * 101 + 60]);
    }

    @Test public void theOutlineIsRoundAndOfEvenWidth() {
        Bitmap b = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888);
        b.setPixel(100, 100, Color.BLACK);
        Bitmap o = Effects.apply(b, Effect.OUTLINE, 0.5f, Color.GREEN, 1);      // 21 wide
        assertEquals(Color.BLACK, o.getPixel(100, 100));
        for (int degrees = 0; degrees < 360; degrees += 15) {
            double x = Math.cos(Math.toRadians(degrees)), y = Math.sin(Math.toRadians(degrees));
            assertEquals("inside at " + degrees, Color.GREEN,
                    o.getPixel((int) Math.round(100 + 19 * x), (int) Math.round(100 + 19 * y)));
            assertEquals("outside at " + degrees, 0,
                    o.getPixel((int) Math.round(100 + 24 * x), (int) Math.round(100 + 24 * y)));
        }
    }

    @Test public void paintedOnesHaveTheRightColour() {
        Bitmap b = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888);
        new Canvas(b).drawRect(60, 60, 140, 140, new Paint());
        assertEquals(0xFFB3261E, Effects.apply(b, Effect.OUTLINE, 0.3f, 0xFFB3261E, 1).getPixel(52, 100));
        int glow = Effects.apply(b, Effect.GLOW, 0.4f, 0xFFB3261E, 1).getPixel(52, 100);
        assertTrue(Integer.toHexString(glow), Color.red(glow) > Color.blue(glow) + 80);
        Bitmap c = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888);
        c.eraseColor(0xFFFFFF00);
        Paint p = new Paint();
        p.setColor(0xFF0000FF);                 // far darker than yellow; red would be half as dark
        new Canvas(c).drawRect(28, 28, 32, 32, p);
        assertTrue(Color.alpha(Effects.apply(c, Effect.SKETCH, 0, 0, 1).getPixel(30, 30)) > 190);
    }

    @Test public void simpleOnesAreExact() {
        Bitmap p = photo();
        Bitmap n = Effects.apply(p, Effect.NEGATIVE, 0, 0, 1);
        assertEquals(255 - Color.red(p.getPixel(70, 80)), Color.red(n.getPixel(70, 80)), 1);
        assertTrue(p.sameAs(Effects.apply(Effects.apply(p, Effect.MIRROR, 0, 0, 1), Effect.MIRROR, 0, 0, 1)));
        assertEquals(p.getPixel(10, 0), Effects.apply(p, Effect.UPSIDE_DOWN, 0, 0, 1).getPixel(10, 249));
        int g = Effects.apply(p, Effect.GREY, 0, 0, 1).getPixel(200, 100);
        assertEquals(Color.red(g), Color.blue(g));
        assertEquals("the middle changes nothing", p.getPixel(200, 100),
                Effects.apply(p, Effect.LIGHT, 0.5f, 0, 1).getPixel(200, 100));
        assertEquals(new Rect(30, 58, 382, 232).width(), Effects.used(drawing()).width(), 4);
        assertTrue(Effects.used(Bitmap.createBitmap(9, 9, Bitmap.Config.ARGB_8888)).isEmpty());
    }

    @Test public void effectsPiecesAndMovingCanBeUndone() {
        Document d = Document.blank();
        DrawingEngine engine = new DrawingEngine(d, new BrushBox(), 128 << 20);
        Matrix m = new Matrix();
        m.setTranslate(300, 200);
        assertTrue(engine.addPiece(photo(), m));
        assertEquals("Piece 1", d.activeLayer().name);
        assertEquals("in front", 1, d.active);
        assertEquals(new Rect(300, 200, 700, 450), Effects.used(d.activeLayer().bitmap));
        assertFalse(d.activeLayer().locked || d.activeLayer().picture);
        Bitmap first = d.flatten();

        Matrix by = new Matrix();
        by.setRotate(90, 500, 325);
        assertTrue(engine.transformLayer(d.activeLayer(), by));
        assertEquals(new Rect(375, 125, 625, 525), Effects.used(d.activeLayer().bitmap));
        assertEquals("Piece 1", d.activeLayer().name);
        engine.undo();
        assertTrue(first.sameAs(d.flatten()));

        assertTrue(engine.replacePixels(d.activeLayer(),
                Effects.apply(d.activeLayer().bitmap, Effect.GREY, 0, 0, 1)));
        Bitmap grey = d.flatten();
        assertFalse(first.sameAs(grey));
        engine.undo();
        assertTrue(first.sameAs(d.flatten()));
        engine.redo();
        assertTrue(grey.sameAs(d.flatten()));
        engine.addPiece(photo(), m);
        assertEquals("Piece 2", d.activeLayer().name);
    }

    @Test public void aPreviewShowsButChangesNothing() {
        Document d = Document.blank();
        DrawingEngine engine = new DrawingEngine(d, new BrushBox(), 128 << 20);
        d.activeLayer().bitmap.eraseColor(Color.RED);
        Bitmap half = Bitmap.createBitmap(640, 400, Bitmap.Config.ARGB_8888);
        half.eraseColor(Color.BLUE);
        Matrix twice = new Matrix();
        twice.setScale(2, 2);
        engine.setPreview(d.activeLayer(), half, twice, true);
        Bitmap b = d.sheet();
        engine.drawPage(new Canvas(b), false);
        assertEquals(Color.BLUE, b.getPixel(700, 500));
        engine.setPreview(null, null, twice, false);
        engine.drawPage(new Canvas(b), false);
        assertEquals(Color.RED, b.getPixel(700, 500));
        assertEquals(Color.RED, d.activeLayer().bitmap.getPixel(700, 500));
    }

    @Test public void everyShapeHasItsMiddleInsideAndGrowsWithTheHand() {
        for (CutShape s : CutShape.values()) {
            if (s == CutShape.FREE) {
                continue;
            }
            android.graphics.Path p = new android.graphics.Path();
            s.outline(200, 150, 280, 90, p);            // 100 away
            Bitmap b = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888);
            new Canvas(b).drawPath(p, new Paint());
            assertEquals(s + " middle", Color.BLACK, b.getPixel(200, 150));
            Rect r = Effects.used(b);
            assertTrue(s + " " + r, r.width() > 120 && r.width() < 215 && r.height() > 100 && r.height() < 210);
            assertEquals(s + " is the same on both sides", 200, r.exactCenterX(), 1.5);
        }
    }
}
