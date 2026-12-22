package com.terry.sketchpad;

import static org.junit.Assert.assertEquals;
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

    /** The same start on the real Android 4.4 framework code. */
    @Test @Config(sdk = 19) @GraphicsMode(GraphicsMode.Mode.LEGACY)
    public void everythingStartsOnKitKat() throws Exception {
        ActivityController<MainActivity> m = Robolectric.buildActivity(MainActivity.class).setup();
        stroke(m.get(), 300, 200, 700, 200);
        for (String b : new String[]{"Undo", "Redo", "Colour", "Size", "Eraser", "Pen", "Menu",
                "Show whole page", "Hide toolbar", "Show toolbar", "Menu", "Clear page"}) {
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
}
