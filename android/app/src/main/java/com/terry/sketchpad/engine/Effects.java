package com.terry.sketchpad.engine;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;

import java.nio.IntBuffer;

/**
 * The arithmetic behind the effects.
 *
 * Works on pixels as Android stores them: alpha in the top byte, then the
 * colours, already multiplied by alpha. Whether red or blue comes first
 * differs between systems, so it is looked up.
 */
public final class Effects {
    private static final int RED = redShift(), BLUE = 16 - RED;

    private static int redShift() {
        Bitmap b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        b.eraseColor(0xFFFF0000);
        int[] raw = new int[1];
        b.copyPixelsToBuffer(IntBuffer.wrap(raw));
        return (raw[0] & 255) == 255 ? 0 : 16;
    }

    private Effects() {
    }

    /**
     * Returns a new picture; the source stays as it is.
     *
     * @param strength 0 to 1
     * @param color    for the effects that are painted
     * @param scale    size of the source compared to the page, so that a small preview looks alike
     */
    public static Bitmap apply(Bitmap source, Effect effect, float strength, int color, float scale) {
        ColorMatrix colors = colors(effect, strength);
        if (colors != null || effect == Effect.MIRROR || effect == Effect.UPSIDE_DOWN) {
            Bitmap result = Bitmap.createBitmap(source.getWidth(), source.getHeight(), Bitmap.Config.ARGB_8888);
            Paint p = new Paint();
            Matrix m = new Matrix();
            if (colors != null) {
                p.setColorFilter(new ColorMatrixColorFilter(colors));
            } else if (effect == Effect.MIRROR) {
                m.setScale(-1, 1, source.getWidth() / 2f, 0);
            } else {
                m.setScale(1, -1, 0, source.getHeight() / 2f);
            }
            new Canvas(result).drawBitmap(source, m, p);
            return result;
        }
        int w = source.getWidth(), h = source.getHeight();
        int[] p = new int[w * h];
        source.copyPixelsToBuffer(IntBuffer.wrap(p));
        switch (effect) {
            case BLUR:
                blur(p, w, h, (1 + 59 * strength * strength) * scale);
                break;
            case SHARPEN:
                sharpen(p, w, h, 0.4f + 2.6f * strength, 5 * scale);
                break;
            case GLOW:
                glow(p, w, h, (8 + 72 * strength) * scale, color);
                break;
            case SHADOW:
                shadow(p, w, h, (4 + 36 * strength) * scale);
                break;
            case OUTLINE:
                outline(p, w, h, (2 + 38 * strength) * scale, color);
                break;
            case SKETCH:
                sketch(p, w, h, 1 + 5 * strength, 14 * scale);
                break;
            case POSTER:
                poster(p, Math.round(8 - 6 * strength));
                break;
            case PIXELS:
                mosaic(p, w, h, Math.max(2, Math.round((6 + 74 * strength) * scale)));
                break;
            default:
                throw new IllegalArgumentException(effect.name());
        }
        Bitmap result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        result.copyPixelsFromBuffer(IntBuffer.wrap(p));
        return result;
    }

    /** For effects that only change each colour into another one. */
    private static ColorMatrix colors(Effect effect, float strength) {
        ColorMatrix m = new ColorMatrix();
        float k, o;
        switch (effect) {
            case LIGHT:
                float by = (strength - 0.5f) * 1.6f;
                k = 1 - Math.abs(by);
                o = by > 0 ? 255 * by : 0;
                break;
            case CONTRAST:
                k = strength < 0.5f ? 0.2f + 1.6f * strength : 1 + 4 * (strength - 0.5f);
                o = 128 * (1 - k);
                break;
            case NEGATIVE:
                k = -1;
                o = 255;
                break;
            case COLOURS:
                m.setSaturation(strength < 0.5f ? 2 * strength : 1 + 4 * (strength - 0.5f));
                return m;
            case GREY:
                m.setSaturation(0);
                return m;
            case HUE:
                return turnColors(strength * 360);
            case OLD:
                float a = strength, b = 1 - strength;
                m.set(new float[]{
                        b + 0.393f * a, 0.769f * a, 0.189f * a, 0, 0,
                        0.349f * a, b + 0.686f * a, 0.168f * a, 0, 0,
                        0.272f * a, 0.534f * a, b + 0.131f * a, 0, 0,
                        0, 0, 0, 1, 0});
                return m;
            default:
                return null;
        }
        m.set(new float[]{k, 0, 0, 0, o, 0, k, 0, 0, o, 0, 0, k, 0, o, 0, 0, 0, 1, 0});
        return m;
    }

    /** Red to green to blue and round again, while greys and brightness stay. */
    private static ColorMatrix turnColors(float degrees) {
        float c = (float) Math.cos(Math.toRadians(degrees)), s = (float) Math.sin(Math.toRadians(degrees));
        float r = 0.213f, g = 0.715f, b = 0.072f;
        return new ColorMatrix(new float[]{
                r + c * (1 - r) - s * r, g - c * g - s * g, b - c * b + s * (1 - b), 0, 0,
                r - c * r + s * 0.143f, g + c * (1 - g) + s * 0.140f, b - c * b - s * 0.283f, 0, 0,
                r - c * r - s * (1 - r), g - c * g + s * g, b + c * (1 - b) + s * b, 0, 0,
                0, 0, 0, 1, 0});
    }

    // ----- blurring -----

    /** Three running averages each way come close to a real, round blur. */
    static void blur(int[] p, int w, int h, float radius) {
        int half = Math.round(radius / 2);
        int[] other = half < 1 ? null : new int[p.length];
        for (int i = 0; i < 3 && half > 0; i++) {
            average(p, other, w, h, half);      // turns rows into columns, so that
            average(other, p, h, w, half);      // the second time does the other direction
        }
    }

    private static void average(int[] in, int[] out, int w, int h, int half) {
        int n = 2 * half + 1, share = (1 << 24) / n, round = 1 << 23;
        for (int y = 0; y < h; y++) {
            int row = y * w, last = row + w - 1;
            int a = 0, b = 0, c = 0, d = 0;
            for (int i = -half; i <= half; i++) {
                int v = in[Math.max(row, Math.min(last, row + i))];
                a += v >>> 24;
                b += v >> 16 & 255;
                c += v >> 8 & 255;
                d += v & 255;
            }
            for (int x = 0, to = y; x < w; x++, to += h) {
                out[to] = (a * share + round >>> 24) << 24 | (b * share + round >>> 24) << 16
                        | (c * share + round >>> 24) << 8 | d * share + round >>> 24;
                int gone = in[Math.max(row, row + x - half)], comes = in[Math.min(last, row + x + half + 1)];
                if (gone != comes) {
                    a += (comes >>> 24) - (gone >>> 24);
                    b += (comes >> 16 & 255) - (gone >> 16 & 255);
                    c += (comes >> 8 & 255) - (gone >> 8 & 255);
                    d += (comes & 255) - (gone & 255);
                }
            }
        }
    }

    private static void sharpen(int[] p, int w, int h, float amount, float radius) {
        int[] soft = p.clone();
        blur(soft, w, h, Math.max(2, radius));
        for (int i = 0; i < p.length; i++) {
            int v = p[i], s = soft[i], alpha = v >>> 24, out = alpha << 24;
            for (int k = 0; k < 24 && alpha > 0; k += 8) {
                int c = v >> k & 255;
                c += Math.round((c - (s >> k & 255)) * amount);
                out |= Math.max(0, Math.min(alpha, c)) << k;
            }
            p[i] = out;
        }
    }

    // ----- painted behind the layer's own pixels -----

    private static int[] shape(int[] p) {
        int[] mask = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            mask[i] = p[i] & 0xFF000000;
        }
        return mask;
    }

    /** The colour at each strength from 0 to 255, ready multiplied. */
    private static int[] shades(int color) {
        int[] all = new int[256];
        int r = color >> 16 & 255, g = color >> 8 & 255, b = color & 255;
        for (int a = 0; a < 256; a++) {
            all[a] = a << 24 | b * a / 255 << BLUE | g * a / 255 << 8 | r * a / 255 << RED;
        }
        return all;
    }

    private static int over(int top, int below) {
        int rest = 255 - (top >>> 24);
        if (rest == 0 || below == 0) {
            return top;
        }
        if (rest == 255) {
            return below;
        }
        int out = 0;
        for (int k = 0; k < 32; k += 8) {
            out |= Math.min(255, (top >>> k & 255) + ((below >>> k & 255) * rest + 127) / 255) << k;
        }
        return out;
    }

    private static void glow(int[] p, int w, int h, float radius, int color) {
        int[] light = shape(p), shades = shades(color), curve = new int[256];
        blur(light, w, h, radius);
        for (int i = 0; i < 256; i++) {
            curve[i] = shades[(int) Math.round(255 * (1 - Math.exp(-i / 50.0)))];    // so that thin lines glow too
        }
        for (int i = 0; i < p.length; i++) {
            p[i] = over(p[i], curve[light[i] >>> 24]);
        }
    }

    private static void shadow(int[] p, int w, int h, float distance) {
        int[] dark = shape(p);
        blur(dark, w, h, distance * 0.8f);
        int by = Math.max(1, Math.round(distance * 0.7f));
        for (int y = h - 1; y >= 0; y--) {
            for (int x = w - 1; x >= 0; x--) {
                int a = x < by || y < by ? 0 : (dark[(y - by) * w + x - by] >>> 24) * 140 / 255;
                p[y * w + x] = over(p[y * w + x], a << 24);
            }
        }
    }

    /** Works out how far each pixel is from the drawing, in steps of 5 straight, 7 aslant and 11 between. */
    private static void outline(int[] p, int w, int h, float width, int color) {
        final int far = 1 << 20;
        int[] d = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            d[i] = p[i] >>> 24 > 31 ? 0 : far;
        }
        for (int pass = 0; pass < 2; pass++) {
            int s = pass == 0 ? 1 : -1;
            for (int n = 0; n < h; n++) {
                int y = pass == 0 ? n : h - 1 - n;
                boolean one = n > 0, two = n > 1;
                for (int k = 0; k < w; k++) {
                    int x = pass == 0 ? k : w - 1 - k, i = y * w + x, v = d[i];
                    if (v == 0) {
                        continue;
                    }
                    boolean before = k > 0, after = k < w - 1;
                    if (before) {
                        v = Math.min(v, d[i - s] + 5);
                    }
                    if (one) {
                        int up = i - s * w;
                        v = Math.min(v, d[up] + 5);
                        v = before ? Math.min(v, d[up - s] + 7) : v;
                        v = after ? Math.min(v, d[up + s] + 7) : v;
                        v = k > 1 ? Math.min(v, d[up - 2 * s] + 11) : v;
                        v = k < w - 2 ? Math.min(v, d[up + 2 * s] + 11) : v;
                        if (two) {
                            v = before ? Math.min(v, d[up - s * w - s] + 11) : v;
                            v = after ? Math.min(v, d[up - s * w + s] + 11) : v;
                        }
                    }
                    d[i] = v;
                }
            }
        }
        int[] shades = shades(color);
        for (int i = 0; i < p.length; i++) {
            float a = width + 0.5f - d[i] / 5f;
            if (a > 0) {
                p[i] = over(p[i], shades[Math.min(255, Math.round(a * 255))]);
            }
        }
    }

    // ----- drawn anew -----

    /** Dark where a pixel is darker than what is around it, and see-through elsewhere. */
    private static void sketch(int[] p, int w, int h, float amount, float radius) {
        int[] around = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            int v = p[i];
            int grey = ((v >> RED & 255) * 77 + (v >> 8 & 255) * 151 + (v >> BLUE & 255) * 28 >> 8) + 255 - (v >>> 24);
            p[i] = around[i] = Math.min(255, grey);
        }
        blur(around, w, h, Math.max(2, radius));
        for (int i = 0; i < p.length; i++) {
            int b = Math.max(1, around[i]);
            float dark = 255 - Math.min(255, p[i] * 255f / b) - 3;
            p[i] = Math.max(0, Math.min(255, Math.round(dark * amount))) << 24;
        }
    }

    private static void poster(int[] p, int levels) {
        int[] step = new int[256];
        for (int i = 0; i < 256; i++) {
            step[i] = Math.min(levels - 1, i * levels / 256) * 255 / (levels - 1);
        }
        for (int i = 0; i < p.length; i++) {
            int v = p[i], a = v >>> 24;
            if (a == 255) {
                p[i] = 0xFF000000 | step[v >> 16 & 255] << 16 | step[v >> 8 & 255] << 8 | step[v & 255];
            } else if (a > 0) {
                int out = a << 24;
                for (int k = 0; k < 24; k += 8) {
                    out |= step[Math.min(255, (v >> k & 255) * 255 / a)] * a / 255 << k;
                }
                p[i] = out;
            }
        }
    }

    private static void mosaic(int[] p, int w, int h, int side) {
        for (int top = 0; top < h; top += side) {
            for (int left = 0; left < w; left += side) {
                int right = Math.min(w, left + side), bottom = Math.min(h, top + side);
                int a = 0, b = 0, c = 0, d = 0, n = (right - left) * (bottom - top);
                for (int y = top; y < bottom; y++) {
                    for (int i = y * w + left; i < y * w + right; i++) {
                        int v = p[i];
                        a += v >>> 24;
                        b += v >> 16 & 255;
                        c += v >> 8 & 255;
                        d += v & 255;
                    }
                }
                int mean = a / n << 24 | b / n << 16 | c / n << 8 | d / n;
                for (int y = top; y < bottom; y++) {
                    java.util.Arrays.fill(p, y * w + left, y * w + right, mean);
                }
            }
        }
    }

    // ----- helpers -----

    /** The part of a layer that has something on it; empty if there is nothing. */
    public static Rect used(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int left = w, top = h, right = 0, bottom = 0;
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            int first = 0, last = w - 1;
            while (first < w && row[first] == 0) {
                first++;
            }
            if (first == w) {
                continue;
            }
            while (row[last] == 0) {
                last--;
            }
            left = Math.min(left, first);
            right = Math.max(right, last + 1);
            top = Math.min(top, y);
            bottom = y + 1;
        }
        return right == 0 ? new Rect() : new Rect(left, top, right, bottom);
    }

    /** Smaller by halving again and again, which keeps thin lines visible. */
    public static Bitmap shrink(Bitmap b, int width, int height) {
        Bitmap now = b;
        while (true) {
            boolean last = now.getWidth() < 2 * width || now.getHeight() < 2 * height;
            Bitmap next = Bitmap.createScaledBitmap(now, last ? width : now.getWidth() / 2,
                    last ? height : now.getHeight() / 2, true);
            if (now != b && next != now) {
                now.recycle();
            }
            now = next;
            if (last) {
                return now != b ? now : b.copy(Bitmap.Config.ARGB_8888, true);
            }
        }
    }
}
