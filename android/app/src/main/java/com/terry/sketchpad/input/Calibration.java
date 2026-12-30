package com.terry.sketchpad.input;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;

import java.util.Arrays;

/**
 * Corrects the difference between where the stylus is put and where the screen
 * feels it. Works in pixels of the whole screen, so it serves every page.
 *
 * One is kept for each way the tablet can be held, because turning it round
 * also turns the error round.
 */
public final class Calibration {
    /** x' = m0 x + m1 y + m2,  y' = m3 x + m4 y + m5 */
    private final float[] m;

    private Calibration(float[] m) {
        this.m = m;
    }

    public float x(float x, float y) {
        return m[0] * x + m[1] * y + m[2];
    }

    public float y(float x, float y) {
        return m[3] * x + m[4] * y + m[5];
    }

    // ----- working it out -----

    /**
     * @param felt   where touches arrived: x, y, x, y...
     * @param wanted where they were meant to be
     */
    public static Calibration fit(float[] felt, float[] wanted) {
        Calibration shift = shift(felt, wanted);
        Calibration full = full(felt, wanted);
        // Nobody hits a cross exactly. Stretching and turning are only believed if they explain
        // much more than such trembling would; otherwise they would make the corners worse.
        return full != null && full.sensible() && spread(full, felt, wanted) < 0.6 * spread(shift, felt, wanted)
                ? full : shift;
    }

    private static Calibration shift(float[] felt, float[] wanted) {
        int n = felt.length / 2;
        float[] dx = new float[n], dy = new float[n];
        for (int i = 0; i < n; i++) {
            dx[i] = wanted[2 * i] - felt[2 * i];
            dy[i] = wanted[2 * i + 1] - felt[2 * i + 1];
        }
        return new Calibration(new float[]{1, 0, mean(dx), 0, 1, mean(dy)});
    }

    /** Least squares for all six numbers. */
    private static Calibration full(float[] felt, float[] wanted) {
        int n = felt.length / 2;
        double cx = 0, cy = 0, wx = 0, wy = 0;
        for (int i = 0; i < n; i++) {
            cx += felt[2 * i] / n;
            cy += felt[2 * i + 1] / n;
            wx += wanted[2 * i] / n;
            wy += wanted[2 * i + 1] / n;
        }
        double xx = 0, xy = 0, yy = 0, ax = 0, ay = 0, bx = 0, by = 0;
        for (int i = 0; i < n; i++) {
            double x = felt[2 * i] - cx, y = felt[2 * i + 1] - cy;
            double u = wanted[2 * i] - wx, v = wanted[2 * i + 1] - wy;
            xx += x * x;
            xy += x * y;
            yy += y * y;
            ax += x * u;
            ay += y * u;
            bx += x * v;
            by += y * v;
        }
        double det = xx * yy - xy * xy;
        if (det < 1) {
            return null;
        }
        double a = (ax * yy - ay * xy) / det, b = (ay * xx - ax * xy) / det;
        double c = (bx * yy - by * xy) / det, d = (by * xx - bx * xy) / det;
        return new Calibration(new float[]{(float) a, (float) b, (float) (wx - a * cx - b * cy),
                (float) c, (float) d, (float) (wy - c * cx - d * cy)});
    }

    private boolean sensible() {
        return Math.abs(m[0] - 1) < 0.15f && Math.abs(m[4] - 1) < 0.15f
                && Math.abs(m[1]) < 0.15f && Math.abs(m[3]) < 0.15f;
    }

    private static double spread(Calibration c, float[] felt, float[] wanted) {
        double sum = 0;
        for (int i = 0; i < felt.length / 2; i++) {
            sum += Math.pow(c.miss(felt, wanted, i), 2);
        }
        return Math.sqrt(sum);
    }

    /** How far from its target touch number i is after correction. */
    public float miss(float[] felt, float[] wanted, int i) {
        float x = felt[2 * i], y = felt[2 * i + 1];
        return (float) Math.hypot(x(x, y) - wanted[2 * i], y(x, y) - wanted[2 * i + 1]);
    }

    private static float mean(float[] v) {
        float sum = 0;
        for (float f : v) {
            sum += f;
        }
        return sum / v.length;
    }

    public static float median(float[] v, int count) {
        float[] sorted = Arrays.copyOf(v, count);
        Arrays.sort(sorted);
        return count % 2 == 1 ? sorted[count / 2] : (sorted[count / 2 - 1] + sorted[count / 2]) / 2;
    }

    // ----- keeping it -----

    public String save() {
        StringBuilder s = new StringBuilder();
        for (float f : m) {
            s.append(s.length() == 0 ? "" : " ").append(f);
        }
        return s.toString();
    }

    /** Null for anything that save() did not write. */
    public static Calibration restore(String saved) {
        String[] parts = saved == null ? new String[0] : saved.split(" ");
        if (parts.length != 6) {
            return null;
        }
        float[] m = new float[6];
        try {
            for (int i = 0; i < 6; i++) {
                m[i] = Float.parseFloat(parts[i]);
                if (Float.isNaN(m[i]) || Float.isInfinite(m[i])) {
                    return null;
                }
            }
        } catch (NumberFormatException damaged) {
            return null;
        }
        Calibration c = new Calibration(m);
        return c.sensible() ? c : null;
    }

    private static SharedPreferences preferences(Context c) {
        return c.getSharedPreferences("calibration", Context.MODE_PRIVATE);
    }

    private static String key(Context c) {
        int turned = ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRotation();
        return turned == Surface.ROTATION_180 || turned == Surface.ROTATION_270 ? "other-way-up" : "usual";
    }

    /** For the way the tablet is held now, or null if there is none. */
    public static Calibration load(Context c) {
        return restore(preferences(c).getString(key(c), null));
    }

    /** @param calibration null to do without */
    public static void store(Context c, Calibration calibration) {
        if (calibration == null) {
            preferences(c).edit().remove(key(c)).apply();
        } else {
            preferences(c).edit().putString(key(c), calibration.save()).apply();
        }
    }

    /** To be called when a finger lands, since the tablet may have been turned round. */
    public static void prepare(StrokePointer pointer, View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        pointer.setCorrection(load(v.getContext()), at[0], at[1]);
    }
}
