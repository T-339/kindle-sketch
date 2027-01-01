package com.terry.sketchpad;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import com.terry.sketchpad.engine.CutShape;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.io.FileOutputStream;

/** The screens as a user meets them, with real drawing, at the tablet's 1280 x 800. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w1280dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ScreensTest {
    private static View find(View v, String description) {
        if (description.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription())
                || (v instanceof android.widget.TextView
                    && description.contentEquals(((android.widget.TextView) v).getText()))) {
            return v;
        }
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                View found = find(((ViewGroup) v).getChildAt(i), description);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void press(Activity a, String description) {
        View v = find(a.getWindow().getDecorView(), description);
        assertNotNull(description, v);
        while (!v.isClickable()) {
            v = (View) v.getParent();
        }
        v.performClick();
        ShadowLooper.idleMainLooper();
    }

    private static long clock = 1000;

    private static void touch(Activity a, int action, float x, float y) {
        MotionEvent e = MotionEvent.obtain(clock, clock += 10, action, x, y, 0);
        a.dispatchTouchEvent(e);
        e.recycle();
    }

    private static void stroke(Activity a, float x0, float y0, float x1, float y1) {
        touch(a, MotionEvent.ACTION_DOWN, x0, y0);
        for (int i = 1; i <= 20; i++) {
            float t = i / 20f;
            touch(a, MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * t,
                    y0 + (y1 - y0) * t + 30 * (float) Math.sin(t * 6.28));
        }
        touch(a, MotionEvent.ACTION_UP, x1, y1);
    }

    /** Draws the screen, and saves it when a folder for screenshots is given. */
    private static Bitmap look(Activity a, String name) throws Exception {
        ShadowLooper.idleMainLooper();
        View v = a.getWindow().getDecorView();
        v.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, 1280, 800);
        Bitmap b = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        String folder = System.getenv("SCREENSHOTS");
        if (folder != null) {
            FileOutputStream out = new FileOutputStream(new File(folder, name + ".png"));
            b.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.close();
        }
        return b;
    }

    private static void waitForStorage() throws Exception {
        Thread.sleep(1500);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Test public void drawUndoSaveAndReopen() throws Exception {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = c.get();
        look(a, "start");
        stroke(a, 300, 200, 700, 200);
        stroke(a, 300, 300, 700, 300);
        Bitmap two = look(a, "strokes");
        assertTrue(two.getPixel(300, 200) != Color.WHITE);
        press(a, "Undo");
        assertEquals(Color.WHITE, look(a, "undone").getPixel(300, 300));
        press(a, "Redo");
        press(a, "Colour");
        look(a, "colours");
        press(a, "Colour B3261E");
        press(a, "Colour");                 // closes the panel, which covers part of the page
        stroke(a, 300, 500, 900, 500);
        press(a, "Size");
        look(a, "size");
        press(a, "Eraser");
        stroke(a, 500, 150, 500, 550);
        press(a, "Menu");
        look(a, "menu");
        press(a, "Hide toolbar");
        Bitmap before = look(a, "hidden");
        assertEquals(0xFFB3261E, before.getPixel(300, 500));
        c.pause().stop().destroy();         // the system closes the app
        waitForStorage();

        MainActivity again = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertTrue("the drawing is back, unchanged", before.sameAs(look(again, "reopened")));
    }

    @Test public void twoFingersZoomWithoutLeavingAMark() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        stroke(a, 500, 380, 640, 380);      // something to see the zoom by
        Bitmap before = look(a, "zoom0");
        long t = clock += 1000;
        a.dispatchTouchEvent(two(t, t, MotionEvent.ACTION_DOWN, 1, 600, 400, 0, 0));
        a.dispatchTouchEvent(two(t, t + 10, MotionEvent.ACTION_MOVE, 1, 603, 400, 0, 0));
        a.dispatchTouchEvent(two(t, t + 60, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, 603, 400, 700, 400));
        a.dispatchTouchEvent(two(t, t + 80, MotionEvent.ACTION_MOVE, 2, 553, 400, 750, 400));
        a.dispatchTouchEvent(two(t, t + 90, MotionEvent.ACTION_POINTER_UP | 1 << 8, 2, 553, 400, 750, 400));
        a.dispatchTouchEvent(two(t, t + 99, MotionEvent.ACTION_MOVE, 1, 300, 300, 0, 0));
        a.dispatchTouchEvent(two(t, t + 110, MotionEvent.ACTION_UP, 1, 300, 300, 0, 0));
        assertTrue("the page was enlarged", !before.sameAs(look(a, "zoomed")));
        press(a, "Show whole page");
        assertTrue("no mark on the page", before.sameAs(look(a, "zoom1")));
    }

    private static MotionEvent two(long down, long time, int action, int count,
                                   float x0, float y0, float x1, float y1) {
        MotionEvent.PointerProperties[] p = new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] q = new MotionEvent.PointerCoords[2];
        for (int i = 0; i < 2; i++) {
            p[i] = new MotionEvent.PointerProperties();
            p[i].id = i;
            q[i] = new MotionEvent.PointerCoords();
            q[i].x = i == 0 ? x0 : x1;
            q[i].y = i == 0 ? y0 : y1;
        }
        return MotionEvent.obtain(down, time, action, count, p, q, 0, 0, 1, 1, 0, 0, 0, 0);
    }

    @Test public void strokeEndsWhenFocusIsLost() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "focus");
        touch(a, MotionEvent.ACTION_DOWN, 300, 200);
        touch(a, MotionEvent.ACTION_MOVE, 400, 200);
        a.onWindowFocusChanged(false);
        a.onWindowFocusChanged(true);
        touch(a, MotionEvent.ACTION_MOVE, 800, 600);
        touch(a, MotionEvent.ACTION_UP, 800, 600);
        assertEquals(Color.WHITE, look(a, "focus").getPixel(600, 400));
    }

    @Test public void brushesColoursAndLayers() throws Exception {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = c.get();
        look(a, "b0");
        press(a, "Brush");
        press(a, "Marker tool");
        look(a, "brushes");
        press(a, "Colour");
        press(a, "Colour 1C4FC4");
        look(a, "colour-panel");
        press(a, "Colour");
        stroke(a, 250, 150, 1100, 150);
        press(a, "Layers");
        press(a, "Add layer");
        press(a, "Colour");
        press(a, "Colour F2B705");
        press(a, "Brush");
        press(a, "Preset Airbrush");
        press(a, "Brush");
        stroke(a, 250, 300, 1100, 300);
        press(a, "Brush");
        press(a, "Preset Shading pencil");
        press(a, "Brush");
        stroke(a, 250, 450, 1100, 450);
        press(a, "Brush");
        press(a, "Preset Lettering");
        press(a, "Brush");
        stroke(a, 250, 600, 1100, 600);
        look(a, "all-brushes");
        press(a, "Layers");
        look(a, "layers");
        press(a, "Hide Layer 2");
        Bitmap hidden = look(a, "layer-hidden");
        assertEquals("the layer is not shown", Color.WHITE, hidden.getPixel(1000, 629));
        press(a, "Layers");                 // close
        Bitmap before = look(a, "hidden-before");
        stroke(a, 700, 700, 1100, 700);
        assertTrue("nothing drawn on a hidden layer", before.sameAs(look(a, "hidden-after")));
        press(a, "Layers");
        press(a, "Show Layer 2");
        press(a, "Layers");
        press(a, "Hide toolbar");
        before = look(a, "full");
        c.pause().stop().destroy();
        waitForStorage();
        MainActivity again = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertTrue("both layers are back", before.sameAs(look(again, "full-reopened")));
        press(again, "Show toolbar");
        press(again, "Layers");
        assertNotNull(find(again.getWindow().getDecorView(), "Hide Layer 2"));
        press(again, "Brush");
        assertNotNull("brush settings are back", find(again.getWindow().getDecorView(), "9 px"));
    }

    @Test public void tapThatClosesAPanelLeavesNoDotButAStrokeStillDraws() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "t0");
        press(a, "Layers");
        touch(a, MotionEvent.ACTION_DOWN, 900, 400);
        touch(a, MotionEvent.ACTION_MOVE, 904, 402);
        touch(a, MotionEvent.ACTION_UP, 904, 402);
        Bitmap b = look(a, "t1");
        assertNull("panel closed", find(a.getWindow().getDecorView(), "Add layer"));
        assertEquals(Color.WHITE, b.getPixel(900, 400));
        press(a, "Layers");
        stroke(a, 700, 400, 1000, 400);
        assertTrue(look(a, "t2").getPixel(700, 400) != Color.WHITE);
        touch(a, MotionEvent.ACTION_DOWN, 900, 200);
        touch(a, MotionEvent.ACTION_UP, 900, 200);
        assertTrue("an ordinary tap makes a dot", look(a, "t3").getPixel(900, 200) != Color.WHITE);
    }

    @Test public void pickingAColourDrawsNothing() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "p0");
        press(a, "Colour");
        press(a, "Colour B3261E");
        press(a, "Colour");
        stroke(a, 300, 200, 700, 200);
        press(a, "Colour");
        press(a, "Colour 1E7B34");
        press(a, "Colour");
        Bitmap before = look(a, "p1");
        press(a, "Colour");
        press(a, "Pick from page");
        touch(a, MotionEvent.ACTION_DOWN, 600, 500);
        touch(a, MotionEvent.ACTION_MOVE, 300, 200);
        touch(a, MotionEvent.ACTION_UP, 300, 200);
        assertEquals(before.getPixel(600, 500), look(a, "p2").getPixel(600, 500));
        stroke(a, 300, 600, 700, 600);
        assertEquals("draws in the picked colour", 0xFFB3261E, look(a, "p3").getPixel(300, 600));
    }

    private static GalleryActivity gallery(MainActivity a, ActivityController<GalleryActivity>[] out) throws Exception {
        press(a, "Pages");
        press(a, "All pages and sketchbooks");
        android.content.Intent i = Shadows.shadowOf(a).getNextStartedActivityForResult().intent;
        out[0] = Robolectric.buildActivity(GalleryActivity.class, i).setup();
        waitForStorage();
        return out[0].get();
    }

    private static void pressInDialog(int item) throws Exception {
        android.app.AlertDialog d = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(d.isShowing());
        if (item < 0) {
            d.getButton(item).performClick();
        } else {
            d.getListView().performItemClick(null, item, item);
        }
        ShadowLooper.idleMainLooper();
        waitForStorage();
    }

    @SuppressWarnings("unchecked")
    @Test public void pagesAndTheGallery() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "g0");
        stroke(a, 300, 300, 700, 300);
        Bitmap one = look(a, "g1");
        press(a, "Pages");
        look(a, "pages-panel");
        press(a, "New page");
        assertEquals("a new page is empty", Color.WHITE, look(a, "g2").getPixel(300, 300));
        stroke(a, 300, 500, 700, 500);
        press(a, "Pages");
        press(a, "Page before");
        press(a, "Pages");                  // the panel stays open to turn on
        assertTrue("page 1 as it was", sameDrawing(one, look(a, "g3")));
        press(a, "Undo");                   // steps of the other page must not be undone here
        assertTrue(sameDrawing(one, look(a, "g3")));
        press(a, "Pages");
        press(a, "Duplicate page");
        assertTrue("the copy looks the same", sameDrawing(one, look(a, "g4")));
        stroke(a, 300, 650, 700, 650);

        ActivityController<GalleryActivity>[] c = new ActivityController[1];
        GalleryActivity g = gallery(a, c);
        Bitmap pages = look(g, "gallery-pages");
        assertNotNull(find(g.getWindow().getDecorView(), "Page 3"));
        assertNull(find(g.getWindow().getDecorView(), "Page 4"));
        press(g, "All sketchbooks");
        look(g, "gallery-books");
        press(g, "My sketchbook");
        look(g, "gallery-again");
        press(g, "More for Page 2");        // the open one
        pressInDialog(3);
        pressInDialog(android.app.AlertDialog.BUTTON_POSITIVE);
        look(g, "gallery-deleted");
        assertNull(find(g.getWindow().getDecorView(), "Page 3"));
        press(g, "All sketchbooks");
        press(g, "Back to the page");
        assertTrue(g.isFinishing());
        a.onActivityResult(1, Shadows.shadowOf(g).getResultCode(), Shadows.shadowOf(g).getResultIntent());
        Bitmap after = look(a, "g5");
        assertTrue("the page after the deleted one is open", after.getPixel(300, 500) != Color.WHITE);
        assertEquals(Color.WHITE, after.getPixel(300, 650));

        g = gallery(a, c);
        look(g, "g6");
        press(g, "Page 1");
        a.onActivityResult(1, Shadows.shadowOf(g).getResultCode(), Shadows.shadowOf(g).getResultIntent());
        assertTrue(sameDrawing(one, look(a, "g7")));
    }

    @Test public void thePageBeforeAndPlaying() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "a0");
        press(a, "Pages");
        press(a, "Show the page before");
        press(a, "Pages");
        press(a, "Play the pages");
        assertNull("nothing to play yet", Shadows.shadowOf(a).getNextStartedActivityForResult());
        stroke(a, 300, 300, 700, 300);
        press(a, "Pages");
        press(a, "New page");
        waitForStorage();
        Bitmap ghost = look(a, "ghost");
        int seen = ghost.getPixel(300, 300);
        assertTrue(Integer.toHexString(seen), seen != Color.WHITE && Color.blue(seen) > Color.red(seen) + 30);
        // Moving the page joins the layers into one picture, which must show it as well.
        long t = clock += 1000;
        a.dispatchTouchEvent(two(t, t, MotionEvent.ACTION_DOWN, 1, 600, 400, 0, 0));
        a.dispatchTouchEvent(two(t, t + 60, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, 600, 400, 700, 400));
        a.dispatchTouchEvent(two(t, t + 80, MotionEvent.ACTION_MOVE, 2, 600, 401, 700, 401));
        assertTrue("still there while moving", look(a, "ghost-moving").getPixel(300, 301) != Color.WHITE);
        a.dispatchTouchEvent(two(t, t + 90, MotionEvent.ACTION_UP, 1, 600, 401, 0, 0));
        press(a, "Show whole page");
        stroke(a, 300, 500, 700, 500);
        press(a, "Pages");
        look(a, "pages-panel2");
        press(a, "Play the pages");
        android.content.Intent i = Shadows.shadowOf(a).getNextStartedActivityForResult().intent;
        ActivityController<PlayActivity> c = Robolectric.buildActivity(PlayActivity.class, i).setup();
        PlayActivity p = c.get();
        waitForStorage();
        press(p, "Play or pause");                      // pause
        for (int n = 0; n < 2 && find(p.getWindow().getDecorView(), "Page 1 of 2") == null; n++) {
            press(p, "One page on");
        }
        Bitmap one = look(p, "play1");
        assertTrue(one.getPixel(300, 300) != Color.WHITE);
        assertEquals("no faint page in the film", Color.WHITE, one.getPixel(300, 500));
        press(p, "One page back");                      // round to the last one
        Bitmap two = look(p, "play2");
        assertNotNull(find(p.getWindow().getDecorView(), "Page 2 of 2"));
        assertEquals(Color.WHITE, two.getPixel(300, 300));
        assertTrue(two.getPixel(300, 500) != Color.WHITE);
        press(p, "Slower");
        assertNotNull(find(p.getWindow().getDecorView(), "6 a second"));
        // Play for one second at 6 a second: 6 steps lead back to the same page, 7 to the other.
        press(p, "Play or pause");
        ShadowLooper.idleMainLooper(1050, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertNotNull("6 steps", find(p.getWindow().getDecorView(), "Page 2 of 2"));
        ShadowLooper.idleMainLooper(166, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertNotNull("7 steps", find(p.getWindow().getDecorView(), "Page 1 of 2"));
        press(p, "Play or pause");
        press(p, "Draw on this page");
        assertTrue(p.isFinishing());
        a.onActivityResult(1, Shadows.shadowOf(p).getResultCode(), Shadows.shadowOf(p).getResultIntent());
        c.pause().stop().destroy();
        waitForStorage();
        Bitmap first = look(a, "a1");
        assertTrue(first.getPixel(300, 300) != Color.WHITE);
        assertEquals("nothing comes before page 1", Color.WHITE, first.getPixel(300, 500));
    }

    /** Compares the page; the toolbar and its undo buttons may differ. */
    private static boolean sameDrawing(Bitmap a, Bitmap b) {
        return Bitmap.createBitmap(a, 100, 0, 1180, 800).sameAs(Bitmap.createBitmap(b, 100, 0, 1180, 800));
    }

    @Test public void traceAPictureAndTakeOutAFigure() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "i0");
        Bitmap photo = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888);
        Canvas on = new Canvas(photo);
        on.drawColor(0xFF4488CC);
        android.graphics.Paint p = new android.graphics.Paint();
        p.setColor(0xFFCC3322);
        on.drawCircle(450, 300, 80, p);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        photo.compress(Bitmap.CompressFormat.PNG, 100, png);
        android.net.Uri uri = android.net.Uri.parse("content://pictures/1");
        Shadows.shadowOf(a.getContentResolver()).registerInputStream(uri,
                new java.io.ByteArrayInputStream(png.toByteArray()));
        a.onActivityResult(2, Activity.RESULT_OK, new android.content.Intent().setData(uri));
        waitForStorage();
        Bitmap placing = look(a, "placing");
        assertTrue(Color.red(placing.getPixel(640, 400)) > Color.blue(placing.getPixel(640, 400)));
        stroke(a, 640, 400, 740, 400);              // moves the picture, does not draw
        press(a, "Use it");
        Bitmap traced = look(a, "tracing");
        int figure = traced.getPixel(740, 400), ground = traced.getPixel(740, 600);
        assertTrue("faint figure 100 to the right", Color.red(figure) > Color.blue(figure) + 20
                && Color.green(figure) > 150);
        stroke(a, 660, 400, 820, 400);
        press(a, "Layers");
        look(a, "layers-picture");
        press(a, "Layers");

        press(a, "Menu");
        look(a, "menu-new");
        press(a, "Cut out a figure");
        look(a, "cut0");
        for (int i = 0; i <= 40; i++) {
            double t = i / 40.0 * 2 * Math.PI;
            touch(a, i == 0 ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_MOVE,
                    740 + 125 * (float) Math.cos(t), 400 + 125 * (float) Math.sin(t));
        }
        look(a, "cut1");
        touch(a, MotionEvent.ACTION_UP, 865, 400);
        Bitmap outlined = look(a, "cut2");
        assertTrue("marked", outlined.getPixel(740, 500) != outlined.getPixel(740, 600));
        press(a, "Take it out");
        pressInDialog(0);
        for (int i = 0; i < 60 && find(a.getWindow().getDecorView(), "Take it out") != null; i++) {
            waitForStorage();
        }
        Bitmap filled = look(a, "filled");
        assertTrue("the figure is gone: " + Integer.toHexString(filled.getPixel(740, 440)),
                Math.abs(Color.red(filled.getPixel(740, 440)) - Color.red(ground)) < 6);
        assertTrue("the drawing stays", Color.red(filled.getPixel(660, 400)) < 100);
        press(a, "Layers");
        look(a, "layers-cut");
        assertNotNull(find(a.getWindow().getDecorView(), "Show Cut-out"));
        press(a, "Layers");
        press(a, "Undo");
        assertEquals("undo brings the figure back", figure, look(a, "uncut").getPixel(740, 440) | 0xFF000000);
        a.onBackPressed();
    }

    @Test public void otherScreensOpen() throws Exception {
        ActivityController<TabletActivity> t = Robolectric.buildActivity(TabletActivity.class).setup();
        look(t.get(), "tablet");
        stroke(t.get(), 100, 100, 300, 100);
        t.pause().stop().destroy();
        ActivityController<TouchTestActivity> x = Robolectric.buildActivity(TouchTestActivity.class).setup();
        look(x.get(), "touch0");
        for (int i = 0; i < 12; i++) {
            stroke(x.get(), 300, 500, 700, 500);
        }
        look(x.get(), "touchtest");
        assertNull(find(x.get().getWindow().getDecorView(), "nothing"));
    }

    /** A scripted PC with a red page and a blue corner. Collects what the tablet sends. */
    private static final class Pc extends Thread {
        final java.net.ServerSocket server;
        final java.util.List<String> lines = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
        volatile boolean answered;

        Pc() throws Exception {
            server = new java.net.ServerSocket(0, 5, java.net.InetAddress.getByName("127.0.0.1"));
            setDaemon(true);
            start();
        }

        @Override public void run() {
            try {
                while (true) {
                    final java.net.Socket s = server.accept();
                    new Thread() {
                        @Override public void run() {
                            try {
                                talk(s);
                            } catch (java.io.IOException closed) {
                                // The test is over.
                            }
                        }
                    }.start();
                }
            } catch (java.io.IOException closed) {
                // The test is over.
            }
        }

        private void talk(java.net.Socket s) throws java.io.IOException {
            java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream()));
            String line = in.readLine();
            if (line.startsWith("HELLO")) {
                lines.add(line);
                s.getOutputStream().write(("WELCOME 1 Laptop\nCAN abc move picture zoom pan\n"
                        + "AREA 0.00000 0.00000 1.00000 1.00000\nSTATE drawing No+drawing+area+marked+yet\n").getBytes());
                while ((line = in.readLine()) != null) {
                    if (line.startsWith("P")) {
                        s.getOutputStream().write(("A " + line.split(" ")[1] + "\n").getBytes());
                    } else {
                        lines.add(line);
                    }
                }
            } else if (line.equals("PICTURE 1 abc")) {
                java.io.DataOutputStream out = new java.io.DataOutputStream(s.getOutputStream());
                out.writeByte(1);
                out.writeInt(7);
                out.writeShort(598);
                out.writeShort(400);
                for (float f : new float[]{0, 0, 1, 1}) {
                    out.writeFloat(f);
                }
                out.writeShort(299);
                out.writeShort(100);
                out.writeLong(0);
                out.writeShort(2);
                piece(out, 0, 0, 598, 400, 0xF800);
                piece(out, 0, 0, 64, 32, 0x001F);
                out.flush();
                answered = "7".equals(in.readLine());
                in.readLine();
            }
        }

        private static void piece(java.io.DataOutputStream out, int x, int y, int w, int h, int color)
                throws java.io.IOException {
            byte[] pixels = new byte[w * h * 2], packed = new byte[w * h * 2 + 100];
            for (int i = 0; i < pixels.length; i += 2) {
                pixels[i] = (byte) color;
                pixels[i + 1] = (byte) (color >> 8);
            }
            java.util.zip.Deflater d = new java.util.zip.Deflater(1);
            d.setInput(pixels);
            d.finish();
            int n = d.deflate(packed);
            for (int v : new int[]{x, y, w, h}) {
                out.writeShort(v);
            }
            out.writeInt(n);
            out.write(packed, 0, n);
        }

        /** The kinds of messages since the last call, repeats left out: "HDMU". */
        String kinds() throws Exception {
            Thread.sleep(150);
            StringBuilder b = new StringBuilder();
            synchronized (lines) {
                for (String l : lines) {
                    char c = l.charAt(0);
                    if (b.length() == 0 || b.charAt(b.length() - 1) != c || "KDUVC".indexOf(c) >= 0) {
                        b.append(c);
                    }
                }
                lines.clear();
            }
            return b.toString();
        }
    }

    private static android.widget.TextView textView(View v, String text) {
        if (v instanceof android.widget.TextView && v.isShown()
                && ((android.widget.TextView) v).getText().toString().equals(text)) {
            return (android.widget.TextView) v;
        }
        if (v instanceof android.view.ViewGroup) {
            for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
                android.widget.TextView t = textView(((android.view.ViewGroup) v).getChildAt(i), text);
                if (t != null) {
                    return t;
                }
            }
        }
        return null;
    }

    private static int textViews(View v, String text) {
        return textView(v, text) == null ? 0 : 1;
    }

    private static void fingers(Activity a, int action, int count, float x0, float y0, float x1, float y1) {
        clock += 20;
        MotionEvent e = two(gestureStart, clock, action, count, x0, y0, x1, y1);
        a.dispatchTouchEvent(e);
        e.recycle();
    }

    private static long gestureStart;

    @Test public void livePictureAndMoveMode() throws Exception {
        Pc pc = new Pc();
        android.app.Application app = org.robolectric.RuntimeEnvironment.getApplication();
        app.getSharedPreferences("bridge", 0).edit().putString("host", "127.0.0.1")
                .putInt("port", pc.server.getLocalPort()).putBoolean("wanted", true).commit();
        ActivityController<TabletActivity> c = Robolectric.buildActivity(TabletActivity.class).setup();
        TabletActivity a = c.get();
        look(a, "live0");
        for (int i = 0; i < 100 && !pc.answered; i++) {
            Thread.sleep(20);
            ShadowLooper.idleMainLooper();
        }
        Bitmap b = look(a, "live");
        assertEquals("picture", 0xFFFF0000, b.getPixel(900, 600));
        assertEquals("the remark covers the corner of the picture", 1,
                textViews(a.getWindow().getDecorView(), "No drawing area marked yet"));
        textView(a.getWindow().getDecorView(), "No drawing area marked yet").performClick();
        look(a, "live-remark");
        press(a, "Connection");
        assertEquals("once read it goes away", 0,
                textViews(a.getWindow().getDecorView(), "No drawing area marked yet"));
        assertTrue("corner", Color.blue(b.getPixel(100, 20)) > 240 && Color.red(b.getPixel(100, 20)) < 10);
        assertTrue(pc.lines.get(0), pc.lines.get(0).contains(" 1196 800 "));
        pc.kinds();

        stroke(a, 400, 300, 700, 300);                      // Draw mode, as before
        assertEquals("DMU", pc.kinds());

        View mode = find(a.getWindow().getDecorView(), "Draw mode");
        float mx = mode.getLeft() + ((View) mode.getParent()).getLeft() + 30;
        float my = mode.getTop() + ((View) mode.getParent()).getTop() + 60;
        touch(a, MotionEvent.ACTION_DOWN, mx, my);          // a tap changes to Move
        touch(a, MotionEvent.ACTION_UP, mx, my);
        assertNotNull(find(a.getWindow().getDecorView(), "Move mode"));
        assertEquals("now the whole program is shown", "V", pc.kinds());

        stroke(a, 400, 300, 700, 300);
        assertEquals("moves the cursor and draws nothing", "H", pc.kinds());
        touch(a, MotionEvent.ACTION_DOWN, 500, 500);
        touch(a, MotionEvent.ACTION_UP, 503, 501);
        assertEquals("a tap clicks", "HK", pc.kinds());
        look(a, "live-move");

        // One finger places the cursor, the other hand presses the button, draws, lets go.
        gestureStart = clock += 2000;
        fingers(a, MotionEvent.ACTION_DOWN, 1, 600, 400, 0, 0);
        fingers(a, MotionEvent.ACTION_MOVE, 1, 650, 420, 0, 0);
        fingers(a, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, 650, 420, mx, my);
        for (int i = 1; i <= 30; i++) {
            fingers(a, MotionEvent.ACTION_MOVE, 2, 650 + i * 8, 420, mx, my);
        }
        look(a, "live-hold");
        fingers(a, MotionEvent.ACTION_POINTER_UP | 1 << 8, 2, 890, 420, mx, my);
        fingers(a, MotionEvent.ACTION_MOVE, 1, 900, 500, 0, 0);
        fingers(a, MotionEvent.ACTION_UP, 1, 900, 500, 0, 0);
        Thread.sleep(100);
        String first = null;
        for (String l : pc.lines) {
            first = first == null && l.startsWith("D") ? l : first;
        }
        assertEquals("draws only while held, and the view stays", "HDMUH", pc.kinds());
        assertEquals("starts where the cursor was", (650 - 84) / 1196f, Float.parseFloat(first.split(" ")[4]), 0.0001f);

        // Holding the button first and then touching works the same.
        gestureStart = clock += 2000;
        fingers(a, MotionEvent.ACTION_DOWN, 1, mx, my, 0, 0);
        clock += 500;
        fingers(a, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, mx, my, 600, 600);
        fingers(a, MotionEvent.ACTION_MOVE, 2, mx, my, 700, 650);
        fingers(a, MotionEvent.ACTION_POINTER_UP | 1 << 8, 2, mx, my, 700, 650);
        fingers(a, MotionEvent.ACTION_UP, 1, mx, my, 0, 0);
        assertEquals("DMU", pc.kinds());
        assertNotNull("still Move after a hold", find(a.getWindow().getDecorView(), "Move mode"));

        // Two fingers zoom. In Draw mode the first one must not leave a dot, even if it trembles.
        for (String expected : new String[]{"HZ", "Z"}) {
            for (int apart : new int[]{1, -1}) {
                gestureStart = clock += 2000;
                fingers(a, MotionEvent.ACTION_DOWN, 1, 600, 400, 0, 0);
                fingers(a, MotionEvent.ACTION_MOVE, 1, 602, 401, 0, 0);
                fingers(a, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, 602, 401, 900, 400);
                for (int i = 1; i <= 10; i++) {
                    fingers(a, MotionEvent.ACTION_MOVE, 2, 602 - 10 * i * apart, 401, 900 + 5 * i * apart, 400);
                }
                fingers(a, MotionEvent.ACTION_POINTER_UP | 1 << 8, 2, 500, 401, 950, 400);
                fingers(a, MotionEvent.ACTION_MOVE, 1, 300, 300, 0, 0);
                fingers(a, MotionEvent.ACTION_UP, 1, 300, 300, 0, 0);
                ShadowLooper.idleMainLooper(1000, java.util.concurrent.TimeUnit.MILLISECONDS);
                assertEquals("pinch " + expected, expected, pc.kinds());
            }
            if (expected.equals("HZ")) {
                clock += 2000;
                touch(a, MotionEvent.ACTION_DOWN, mx, my);  // to Draw
                touch(a, MotionEvent.ACTION_UP, mx, my);
                assertEquals("V", pc.kinds());
            }
        }
        // Side by side they move the page.
        gestureStart = clock += 2000;
        fingers(a, MotionEvent.ACTION_DOWN, 1, 600, 400, 0, 0);
        fingers(a, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, 600, 400, 800, 400);
        for (int i = 1; i <= 10; i++) {
            fingers(a, MotionEvent.ACTION_MOVE, 2, 600 + 20 * i, 400 + 10 * i, 800 + 21 * i, 400 + 9 * i);
        }
        look(a, "live-drag");
        fingers(a, MotionEvent.ACTION_POINTER_UP | 1 << 8, 2, 800, 500, 1010, 490);
        fingers(a, MotionEvent.ACTION_UP, 1, 800, 500, 0, 0);
        Thread.sleep(150);
        String firstG = pc.lines.get(0), lastG = pc.lines.get(pc.lines.size() - 1);
        assertTrue(firstG, firstG.endsWith(" start") && lastG.endsWith(" end"));
        assertEquals((700 - 84) / 1196f, Float.parseFloat(firstG.split(" ")[3]), 0.0001f);
        assertEquals((905 - 84) / 1196f, Float.parseFloat(lastG.split(" ")[3]), 0.0001f);
        assertEquals("G", pc.kinds());

        // A finger that is held still draws its dot, and a second one is then ignored.
        gestureStart = clock += 2000;
        fingers(a, MotionEvent.ACTION_DOWN, 1, 600, 400, 0, 0);
        assertEquals("", pc.kinds());
        ShadowLooper.idleMainLooper(200, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals("D", pc.kinds());
        fingers(a, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, 600, 400, 900, 400);
        fingers(a, MotionEvent.ACTION_MOVE, 2, 620, 400, 950, 400);
        fingers(a, MotionEvent.ACTION_POINTER_UP | 1 << 8, 2, 620, 400, 950, 400);
        fingers(a, MotionEvent.ACTION_UP, 1, 620, 400, 0, 0);
        assertEquals("MU", pc.kinds());
        touch(a, MotionEvent.ACTION_DOWN, 700, 500);        // a quick dot
        touch(a, MotionEvent.ACTION_UP, 700, 500);
        assertEquals("DMU", pc.kinds());

        press(a, "Change view");
        Thread.sleep(100);
        assertTrue(pc.lines.get(0), pc.lines.get(0).endsWith(" window"));
        c.pause().stop().destroy();
        Thread.sleep(200);
        assertEquals("BYE", pc.lines.get(pc.lines.size() - 1));
        pc.server.close();
    }

    /** The same start on the real Android 4.4 framework code. */
    @Test @Config(sdk = 19) @GraphicsMode(GraphicsMode.Mode.LEGACY)
    public void everythingStartsOnKitKat() throws Exception {
        ActivityController<MainActivity> m = Robolectric.buildActivity(MainActivity.class).setup();
        stroke(m.get(), 300, 200, 700, 200);
        for (String b : new String[]{"Undo", "Redo", "Colour", "Size", "Eraser", "Brush", "Brush",
                "Pencil tool", "Marker tool", "Soft brush tool", "Preset Airbrush", "Layers", "Add layer",
                "Hide Layer 2", "Show Layer 2", "Move layer down", "Merge all layer", "Menu",
                "Show whole page", "Hide toolbar", "Show toolbar", "Menu", "Clear layer"}) {
            press(m.get(), b);
        }
        m.pause().stop().destroy();
        ActivityController<TabletActivity> t = Robolectric.buildActivity(TabletActivity.class).setup();
        stroke(t.get(), 100, 100, 300, 100);
        t.pause().resume().pause().stop().destroy();
        ActivityController<TouchTestActivity> x = Robolectric.buildActivity(TouchTestActivity.class).setup();
        stroke(x.get(), 100, 100, 300, 100);
        x.pause().stop().destroy();
    }

    @Test public void shapesAndTheGrid() throws Exception {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = c.get();
        look(a, "s0");
        press(a, "Shapes");
        press(a, "Rectangle");
        press(a, "Show grid lines, off");
        look(a, "shapes-panel");
        press(a, "Squares of 80");
        press(a, "Shapes");
        assertNull("the panel is closed", find(a.getWindow().getDecorView(), "Rectangle"));
        stroke(a, 325, 235, 555, 475);
        Bitmap b = look(a, "shapes-grid");
        assertEquals("begins on the grid", 0xFF20242A, b.getPixel(321, 300));
        assertTrue("the grid is seen", b.getPixel(800, 300) != Color.WHITE);
        press(a, "Shapes");
        press(a, "Ellipse");
        press(a, "Filled, off");
        press(a, "Perfect shapes, off");
        press(a, "Shapes");
        stroke(a, 720, 240, 1000, 480);
        press(a, "Shapes");
        press(a, "Arrow");
        press(a, "Shapes");
        stroke(a, 320, 640, 960, 640);
        look(a, "shapes-all");
        press(a, "Shapes");
        press(a, "Show grid lines, on");
        press(a, "Shapes");
        b = look(a, "shapes-nogrid");
        assertEquals("the grid was only a guide", Color.WHITE, b.getPixel(800, 100));
        assertEquals("the circle is filled", 0xFF20242A, b.getPixel(840, 400));
        press(a, "Brush");
        assertNull("back to drawing, without a panel", find(a.getWindow().getDecorView(), "Presets"));
        stroke(a, 600, 80, 1000, 80);
        assertTrue("wavy again", look(a, "shapes-free").getPixel(700, 110) != Color.WHITE);
        c.pause().stop().destroy();
        waitForStorage();
        MainActivity again = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(again, "s1");
        press(again, "Shapes");
        assertNotNull("settings are back", find(again.getWindow().getDecorView(), "Filled, on"));
        assertNotNull(find(again.getWindow().getDecorView(), "Show grid lines, off"));
    }

    /** Touches as a screen that feels everything 12 too far right and 15 too high. */
    private static void offTouch(Activity a, int action, float x, float y) {
        touch(a, action, x + 12, y - 15);
    }

    @Test public void calibratingTheStylus() throws Exception {
        CalibrationActivity c = Robolectric.buildActivity(CalibrationActivity.class).setup().get();
        look(c, "calibrate0");
        View all = c.getWindow().getDecorView();
        offTouch(c, MotionEvent.ACTION_DOWN, 900, 300);         // nowhere near
        offTouch(c, MotionEvent.ACTION_UP, 900, 300);
        look(c, "calibrate1");
        for (int i = 0; i < 9; i++) {
            assertNull("not done yet", find(all, "Keep it"));
            float x = Math.round(1280 * new float[]{0.12f, 0.5f, 0.88f}[i % 3]);
            float y = Math.round(800 * new float[]{0.13f, 0.5f, 0.87f}[i / 3]);
            int slip = i == 4 ? 45 : 0;                         // one bad touch, which has to be repeated
            offTouch(c, MotionEvent.ACTION_DOWN, x + 7, y + 3);
            for (int k = 0; k < 9; k++) {
                offTouch(c, MotionEvent.ACTION_MOVE, x + slip, y);
            }
            offTouch(c, MotionEvent.ACTION_UP, x - 9, y - 8);
        }
        assertNull("the bad one is asked for again", find(all, "Keep it"));
        look(c, "calibrate2");
        offTouch(c, MotionEvent.ACTION_DOWN, 640, 400);
        offTouch(c, MotionEvent.ACTION_UP, 640, 400);
        for (int i = 0; i <= 20; i++) {
            offTouch(c, i == 0 ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_MOVE, 100 + 54 * i, 400);
        }
        offTouch(c, MotionEvent.ACTION_UP, 1180, 400);
        look(c, "calibrate3");
        press(c, "Keep it");
        assertTrue(c.isFinishing());

        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "calibrated0");
        press(a, "Shapes");
        press(a, "Line");
        press(a, "Shapes");
        offTouch(a, MotionEvent.ACTION_DOWN, 300, 600);
        offTouch(a, MotionEvent.ACTION_MOVE, 500, 600);
        offTouch(a, MotionEvent.ACTION_UP, 700, 600);
        Bitmap b = look(a, "calibrated1");
        assertEquals(0xFF20242A, b.getPixel(301, 600));
        assertEquals(0xFF20242A, b.getPixel(699, 600));
        assertEquals("nothing where the screen felt it", Color.WHITE, b.getPixel(500, 585));

        c = Robolectric.buildActivity(CalibrationActivity.class).setup().get();
        press(c, "Remove the calibration");
        touch(a, MotionEvent.ACTION_DOWN, 300, 200);
        touch(a, MotionEvent.ACTION_UP, 700, 200);
        assertEquals("as before", 0xFF20242A, look(a, "calibrated2").getPixel(500, 200));
    }

    private static void waitForEffect(Activity a, String gone) throws Exception {
        for (int i = 0; i < 40 && find(a.getWindow().getDecorView(), gone) != null; i++) {
            Thread.sleep(200);
            ShadowLooper.idleMainLooper();
        }
    }

    @Test public void effectsWithPreviewAndUndo() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "e0");
        press(a, "Effects");
        press(a, "Blur effect");
        assertNull("nothing to blur yet", find(a.getWindow().getDecorView(), "Use it"));
        press(a, "Size");
        stroke(a, 300, 300, 1100, 300);
        press(a, "Colour");
        press(a, "Colour B3261E");
        press(a, "Colour");
        stroke(a, 300, 500, 1100, 500);
        Bitmap before = look(a, "e1");
        press(a, "Effects");
        look(a, "effects-panel");
        press(a, "Glow effect");
        Thread.sleep(1200);
        Bitmap shown = look(a, "effect-glow");
        assertFalse(sameDrawing(before, shown));
        int glow = shown.getPixel(300, 520);
        assertTrue(Integer.toHexString(glow), Color.red(glow) > Color.blue(glow) + 10);
        stroke(a, 300, 650, 1100, 650);                 // only looking now: must not draw
        press(a, "Cancel");
        assertTrue("cancelled", sameDrawing(before, look(a, "e2")));
        press(a, "Effects");
        press(a, "Mirror effect");
        press(a, "Use it");                             // at once, before it is ready
        waitForEffect(a, "Cancel");
        Bitmap mirrored = look(a, "e3");
        assertEquals(before.getPixel(300, 500), mirrored.getPixel(1279 - 300, 500));
        press(a, "Undo");
        assertTrue(sameDrawing(before, look(a, "e4")));
    }

    private static void choosePhoto(MainActivity a, int color, int n) throws Exception {
        Bitmap photo = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888);
        photo.eraseColor(color);
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        photo.compress(Bitmap.CompressFormat.PNG, 100, png);
        android.net.Uri uri = android.net.Uri.parse("content://pictures/" + n);
        Shadows.shadowOf(a.getContentResolver()).registerInputStream(uri,
                new java.io.ByteArrayInputStream(png.toByteArray()));
        a.onActivityResult(2, Activity.RESULT_OK, new android.content.Intent().setData(uri));
        waitForStorage();
    }

    @Test public void aCollageOfTwoPictures() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "c0");
        press(a, "Menu");
        look(a, "menu-collage");
        press(a, "Collage: add a picture");
        choosePhoto(a, 0xFFCC3322, 11);
        stroke(a, 640, 400, 440, 300);                  // slides it, does not draw
        look(a, "collage1");
        press(a, "Use it, add another");
        choosePhoto(a, 0xFF2255CC, 12);
        // Two fingers turn it by a quarter and a little more, which snaps to a quarter.
        long t = clock += 1000;
        a.dispatchTouchEvent(two(t, t, MotionEvent.ACTION_DOWN, 1, 540, 400, 0, 0));
        a.dispatchTouchEvent(two(t, t + 10, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, 540, 400, 740, 400));
        for (int i = 1; i <= 46; i++) {
            double w = Math.toRadians(Math.min(98, 2 * i + 8));
            float x = 100 * (float) Math.cos(w), y = 100 * (float) Math.sin(w);
            a.dispatchTouchEvent(two(t, t + 10 + 5 * i, MotionEvent.ACTION_MOVE, 2, 640 - x, 400 - y, 640 + x, 400 + y));
        }
        look(a, "collage2");
        a.dispatchTouchEvent(two(t, t + 300, MotionEvent.ACTION_POINTER_UP | 1 << 8, 2, 640, 300, 640, 500));
        a.dispatchTouchEvent(two(t, t + 310, MotionEvent.ACTION_UP, 1, 640, 300, 0, 0));
        press(a, "Use it");
        Bitmap b = look(a, "collage3");
        assertEquals("at full strength", 0xFFCC3322, b.getPixel(200, 300));
        assertEquals("the second in front", 0xFF2255CC, b.getPixel(640, 400));
        assertEquals("snapped upright", 0xFF2255CC, b.getPixel(860, 80));
        assertEquals(0xFF2255CC, b.getPixel(420, 720));
        press(a, "Layers");
        look(a, "layers-collage");
        assertNotNull(find(a.getWindow().getDecorView(), "Choose Piece 2"));
        press(a, "Choose Piece 1");
        press(a, "Move, turn or resize");
        stroke(a, 300, 300, 900, 500);
        look(a, "collage4");
        press(a, "Use it");
        Bitmap moved = look(a, "collage5");
        assertEquals(Color.WHITE, moved.getPixel(150, 200));
        assertEquals(0xFFCC3322, moved.getPixel(1200, 650));
        assertEquals("still behind the other", 0xFF2255CC, moved.getPixel(640, 400));
        press(a, "Undo");
        assertTrue(sameDrawing(b, look(a, "collage6")));
    }

    @Test public void animatingWithTheStrip() throws Exception {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = c.get();
        look(a, "f0");
        press(a, "Animation");
        look(a, "f1");
        press(a, "Shapes");
        press(a, "Line");
        press(a, "Shapes");
        touch(a, MotionEvent.ACTION_DOWN, 300, 200);
        touch(a, MotionEvent.ACTION_UP, 700, 200);
        press(a, "+ Empty");
        touch(a, MotionEvent.ACTION_DOWN, 300, 300);
        touch(a, MotionEvent.ACTION_UP, 700, 300);
        press(a, "+ Copy");
        touch(a, MotionEvent.ACTION_DOWN, 300, 400);
        touch(a, MotionEvent.ACTION_UP, 700, 400);
        View all = a.getWindow().getDecorView();
        assertNotNull(find(all, "Frame 3 of 3"));
        press(a, "Frame before");
        press(a, "Faint: none");
        press(a, "Faint: before");
        waitForStorage();
        Bitmap b = look(a, "film-both");
        assertNotNull(find(all, "Faint: both sides"));
        int before = b.getPixel(500, 200), after = b.getPixel(500, 400);
        assertTrue("blue before", Color.blue(before) > Color.green(before) + 30);
        assertTrue("green after", Color.green(after) > Color.blue(after) + 20 && after != Color.WHITE);
        press(a, "Hold: 1");
        pressInDialog(2);
        assertNotNull(find(all, "Hold: 3"));
        press(a, "Later");
        assertNotNull("moved to the end", find(all, "Frame 3 of 3"));
        press(a, "Earlier");
        waitForStorage();
        look(a, "film-strip");

        org.robolectric.shadows.ShadowEnvironment.setExternalStorageState(android.os.Environment.MEDIA_MOUNTED);
        press(a, "Save GIF");
        pressInDialog(0);
        waitForStorage();
        File made = new File(android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_PICTURES), "Sketchbook/My sketchbook.gif");
        assertTrue(made.length() > 1000);
        if (System.getenv("SCREENSHOTS") != null) {
            java.nio.file.Files.copy(made.toPath(), new File(System.getenv("SCREENSHOTS"), "film.gif").toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }

        press(a, "Delete");
        pressInDialog(android.app.AlertDialog.BUTTON_POSITIVE);
        assertNotNull(find(all, "Frame 2 of 2"));
        press(a, "Effects");                            // a mode hides the strip, and brings it back
        press(a, "Negative effect");
        assertEquals(View.GONE, stripOf(all).getVisibility());
        press(a, "Cancel");
        assertEquals(View.VISIBLE, stripOf(all).getVisibility());
        c.pause().stop().destroy();
        waitForStorage();
        MainActivity again = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertNotNull("still animating", find(again.getWindow().getDecorView(), "Frame 2 of 2"));
        press(again, "Close");
        assertNull(find(again.getWindow().getDecorView(), "+ Copy"));
    }

    private static View stripOf(View all) {
        View v = find(all, "+ Copy");
        while (!(v.getParent() instanceof android.widget.FrameLayout)
                || v.getParent() instanceof android.widget.HorizontalScrollView) {
            v = (View) v.getParent();
        }
        return v;
    }

    @Test public void cuttingAShapeOutOfACollagePiece() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        View all = a.getWindow().getDecorView();
        look(a, "h0");
        choosePieceMode(a);
        choosePhoto(a, 0xFFCC3322, 21);                 // shown 720 x 480 in the middle of the page
        press(a, "Cut a shape");
        pressInDialog(CutShape.STAR.ordinal());
        look(a, "cutshape0");
        assertNotNull(find(all, "Shape: Star"));
        press(a, "Cut");
        assertNotNull("nothing drawn yet", find(all, "Shape: Star"));
        touch(a, MotionEvent.ACTION_DOWN, 640, 400);
        touch(a, MotionEvent.ACTION_MOVE, 900, 700);    // changes its mind
        touch(a, MotionEvent.ACTION_MOVE, 640, 200);
        look(a, "cutshape1");
        touch(a, MotionEvent.ACTION_UP, 640, 200);
        look(a, "cutshape2");
        press(a, "Cut");
        pressInDialog(0);
        look(a, "cutshape3");                           // to be put in place, at the size it had
        press(a, "Use it");
        Bitmap b = look(a, "cutshape4");
        // It was cut at 1200 x 800, so 200 has become 120.
        assertEquals(0xFFCC3322, b.getPixel(640, 400));
        assertEquals(0xFFCC3322, b.getPixel(640, 290));
        assertEquals("outside the star", Color.WHITE, b.getPixel(640, 270));
        assertEquals("between two points", Color.WHITE, b.getPixel(700, 310));
        press(a, "Undo");
        press(a, "Undo");
        press(a, "Undo");
        assertEquals("all gone again", Color.WHITE, look(a, "h1").getPixel(640, 400));

        choosePhoto(a, 0xFF2255CC, 22);                 // now a hole, and a change of shape
        press(a, "Cut a shape");
        pressInDialog(CutShape.HEART.ordinal());
        press(a, "Shape: Heart");
        pressInDialog(CutShape.CIRCLE.ordinal());
        stroke(a, 640, 400, 740, 400);
        press(a, "Cut");
        pressInDialog(1);
        press(a, "Use it");
        b = look(a, "cutshape5");
        assertEquals("the hole", Color.WHITE, b.getPixel(640, 400));
        assertEquals(0xFF2255CC, b.getPixel(720, 400));

        choosePhoto(a, 0xFF1E7B34, 23);                 // given up half way: nothing stays
        press(a, "Cut a shape");
        pressInDialog(CutShape.OVAL.ordinal());
        a.onBackPressed();                              // out of cutting, back to placing it
        assertNotNull(find(all, "Turn"));
        assertEquals("whole again", 0xFF1E7B34, look(a, "cutshape6").getPixel(640, 400));
        press(a, "Cancel");
        assertTrue(sameDrawing(b, look(a, "cutshape7")));
        press(a, "Layers");                             // a layer that is there already
        press(a, "Cut out");
        press(a, "Shape: Free line");
        pressInDialog(CutShape.RECTANGLE.ordinal());
        touch(a, MotionEvent.ACTION_DOWN, 440, 400);
        touch(a, MotionEvent.ACTION_UP, 500, 500);
        press(a, "Cut");
        pressInDialog(0);
        b = look(a, "cutshape8");
        assertEquals(0xFF2255CC, b.getPixel(490, 490));
        assertEquals(Color.WHITE, b.getPixel(720, 400));
        assertNull("done", find(all, "Cut"));
    }

    private static void choosePieceMode(MainActivity a) {
        press(a, "Menu");
        press(a, "Collage: add a picture");
    }

    @Test public void accidentalTouchesLeaveNoMark() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "g0");
        stroke(a, 500, 400, 700, 400);
        Bitmap before = look(a, "g1");
        clock += 5000;
        touch(a, MotionEvent.ACTION_DOWN, 3, 390);              // beside the toolbar
        touch(a, MotionEvent.ACTION_UP, 3, 390);
        touch(a, MotionEvent.ACTION_DOWN, 62, 300);
        touch(a, MotionEvent.ACTION_UP, 62, 300);
        touch(a, MotionEvent.ACTION_DOWN, 231, 25);             // the owner's swipe to leave
        touch(a, MotionEvent.ACTION_MOVE, 250, 45);
        touch(a, MotionEvent.ACTION_MOVE, 280, 77);
        touch(a, MotionEvent.ACTION_UP, 262, 43);
        touch(a, MotionEvent.ACTION_DOWN, 303, 86);
        touch(a, MotionEvent.ACTION_UP, 303, 86);
        clock += 5000;
        // A hand lies on the page while a button is pressed, in either order.
        long t = clock += 1000;
        a.dispatchTouchEvent(two(t, t, MotionEvent.ACTION_DOWN, 1, 800, 600, 0, 0));
        a.dispatchTouchEvent(two(t, t + 400, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, 800, 600, 30, 200));
        a.dispatchTouchEvent(two(t, t + 460, MotionEvent.ACTION_POINTER_UP | 1 << 8, 2, 800, 600, 30, 200));
        a.dispatchTouchEvent(two(t, t + 500, MotionEvent.ACTION_MOVE, 1, 850, 640, 0, 0));
        a.dispatchTouchEvent(two(t, t + 600, MotionEvent.ACTION_UP, 1, 850, 640, 0, 0));
        press(a, "Effects");                                    // closes what that opened, if it did
        press(a, "Undo");
        press(a, "Redo");
        t = clock += 5000;
        a.dispatchTouchEvent(two(t, t, MotionEvent.ACTION_DOWN, 1, 62, 300, 0, 0));
        a.dispatchTouchEvent(two(t, t + 50, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, 62, 300, 800, 600));
        a.dispatchTouchEvent(two(t, t + 90, MotionEvent.ACTION_POINTER_UP | 1 << 8, 2, 62, 300, 800, 600));
        a.dispatchTouchEvent(two(t, t + 99, MotionEvent.ACTION_UP, 1, 62, 300, 0, 0));
        Bitmap after = look(a, "g2");
        assertTrue(sameDrawing(before, after));

        // A thumb that rests on the toolbar does not stop the other hand.
        t = clock += 5000;
        a.dispatchTouchEvent(two(t, t, MotionEvent.ACTION_DOWN, 1, 62, 300, 0, 0));
        a.dispatchTouchEvent(two(t, t + 1500, MotionEvent.ACTION_POINTER_DOWN | 1 << 8, 2, 62, 300, 800, 600));
        a.dispatchTouchEvent(two(t, t + 1600, MotionEvent.ACTION_MOVE, 2, 62, 300, 900, 600));
        a.dispatchTouchEvent(two(t, t + 1700, MotionEvent.ACTION_POINTER_UP | 1 << 8, 2, 62, 300, 900, 600));
        a.dispatchTouchEvent(two(t, t + 1800, MotionEvent.ACTION_UP, 1, 62, 300, 0, 0));
        clock += 2000;
        assertTrue("drawn", look(a, "g3").getPixel(850, 600) != Color.WHITE);

        press(a, "Hide toolbar");
        look(a, "g4");
        touch(a, MotionEvent.ACTION_DOWN, 40, 350);             // just misses the little tab
        touch(a, MotionEvent.ACTION_UP, 40, 350);
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, ((View) find(a.getWindow().getDecorView(), "Undo").getParent()).getVisibility());
        press(a, "Menu");
        look(a, "menu-close");
        press(a, "Close Sketchbook");
        assertTrue(a.isFinishing());
    }

    @Test public void newPictureFromTheMenuKeepsTheOldOne() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        look(a, "n0");
        stroke(a, 500, 400, 700, 400);
        Bitmap old = look(a, "n1");
        press(a, "Menu");
        look(a, "menu-new");
        press(a, "New picture");
        waitForStorage();
        assertEquals("empty", Color.WHITE, look(a, "n2").getPixel(500, 400));
        assertNull("menu closed", find(a.getWindow().getDecorView(), "New picture"));
        press(a, "Pages");
        press(a, "Page before");
        waitForStorage();
        press(a, "Pages");                  // the panel stays open
        assertTrue("the old one is back", sameDrawing(old, look(a, "n3")));
    }
}
