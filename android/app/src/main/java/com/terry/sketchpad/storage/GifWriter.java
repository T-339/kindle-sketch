package com.terry.sketchpad.storage;

import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/** Writes an endlessly repeating GIF. Every frame gets the 256 colours that suit it best. */
public final class GifWriter {
    /** A picture turned into GIF data, which can be written more than once. */
    public static final class Frame {
        private final byte[] palette, data;
        private final int width, height;

        private Frame(int width, int height, byte[] palette, byte[] data) {
            this.width = width;
            this.height = height;
            this.palette = palette;
            this.data = data;
        }
    }

    private final OutputStream out;
    private boolean begun;

    public GifWriter(OutputStream out) {
        this.out = out;
    }

    /** @param hundredths how long the frame stays, in 1/100 second */
    public void write(Frame f, int hundredths) throws IOException {
        if (!begun) {
            begun = true;
            out.write("GIF89a".getBytes("US-ASCII"));
            two(f.width);
            two(f.height);
            out.write(new byte[]{0x70, 0, 0});                      // no colours shared by all frames
            out.write(new byte[]{0x21, (byte) 0xFF, 11});
            out.write("NETSCAPE2.0".getBytes("US-ASCII"));
            out.write(new byte[]{3, 1, 0, 0, 0});                   // for ever
        }
        out.write(new byte[]{0x21, (byte) 0xF9, 4, 4});
        two(hundredths);
        out.write(new byte[]{0, 0, 0x2C, 0, 0, 0, 0});
        two(f.width);
        two(f.height);
        out.write(0x87);                                            // 256 colours of its own
        out.write(f.palette);
        out.write(8);
        for (int at = 0; at < f.data.length; at += 255) {
            int n = Math.min(255, f.data.length - at);
            out.write(n);
            out.write(f.data, at, n);
        }
        out.write(0);
    }

    public void finish() throws IOException {
        out.write(0x3B);
        out.flush();
    }

    private void two(int v) throws IOException {
        out.write(v);
        out.write(v >> 8);
    }

    // ----- colours -----

    /** @param b without see-through parts */
    public static Frame frame(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] pixels = new int[w * h];
        b.getPixels(pixels, 0, w, 0, 0, w, h);
        // Similar colours are counted together: 32 steps each of red, green and blue.
        int[] count = new int[32768];
        for (int p : pixels) {
            count[bucket(p)]++;
        }
        int used = 0;
        for (int c : count) {
            used += c > 0 ? 1 : 0;
        }
        int[] buckets = new int[used];
        for (int i = 0, n = 0; i < count.length; i++) {
            if (count[i] > 0) {
                buckets[n++] = i;
            }
        }
        byte[] index = new byte[32768];
        int colors = divide(buckets, count, index);
        long[] sums = new long[colors * 3];
        int[] members = new int[colors];
        for (int p : pixels) {
            int i = index[bucket(p)] & 255;
            sums[3 * i] += p >> 16 & 255;
            sums[3 * i + 1] += p >> 8 & 255;
            sums[3 * i + 2] += p & 255;
            members[i]++;
        }
        byte[] palette = new byte[768];
        for (int i = 0; i < colors * 3; i++) {
            palette[i] = (byte) ((sums[i] + members[i / 3] / 2) / members[i / 3]);
        }
        byte[] indexes = new byte[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            indexes[i] = index[bucket(pixels[i])];
        }
        return new Frame(w, h, palette, pack(indexes));
    }

    private static int bucket(int p) {
        return p >> 9 & 0x7C00 | p >> 6 & 0x3E0 | p >> 3 & 31;
    }

    private static int part(int bucket, int channel) {
        return bucket >> 10 - 5 * channel & 31;
    }

    /** Splits the colours into up to 256 groups, always the group that is worst off. Returns how many. */
    private static int divide(int[] buckets, int[] count, byte[] index) {
        int[] from = new int[256], to = new int[256], channel = new int[256];
        long[] need = new long[256];
        int groups = 1;
        to[0] = buckets.length;
        measure(buckets, count, from, to, channel, need, 0);
        while (groups < 256) {
            int worst = 0;
            for (int i = 1; i < groups; i++) {
                worst = need[i] > need[worst] ? i : worst;
            }
            if (need[worst] == 0) {
                break;
            }
            int cut = split(buckets, count, from[worst], to[worst], channel[worst]);
            from[groups] = cut;
            to[groups] = to[worst];
            to[worst] = cut;
            measure(buckets, count, from, to, channel, need, worst);
            measure(buckets, count, from, to, channel, need, groups);
            groups++;
        }
        for (int g = 0; g < groups; g++) {
            for (int i = from[g]; i < to[g]; i++) {
                index[buckets[i]] = (byte) g;
            }
        }
        return groups;
    }

    private static void measure(int[] buckets, int[] count, int[] from, int[] to, int[] channel, long[] need, int g) {
        long pixels = 0;
        for (int i = from[g]; i < to[g]; i++) {
            pixels += count[buckets[i]];
        }
        int widest = 0;
        for (int c = 0; c < 3; c++) {
            int min = 31, max = 0;
            for (int i = from[g]; i < to[g]; i++) {
                int v = part(buckets[i], c);
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
            if (max - min > widest) {
                widest = max - min;
                channel[g] = c;
            }
        }
        // The square root, so that a small spot of colour is not lost beside a large white page.
        need[g] = to[g] - from[g] < 2 ? 0 : 1 + (long) (widest * widest * Math.sqrt(pixels));
    }

    /** Sorts one group by a channel and returns where half of its pixels are reached. */
    private static int split(int[] buckets, int[] count, int from, int to, int channel) {
        int[] start = new int[33];
        long pixels = 0;
        for (int i = from; i < to; i++) {
            start[part(buckets[i], channel) + 1]++;
            pixels += count[buckets[i]];
        }
        for (int i = 1; i < 33; i++) {
            start[i] += start[i - 1];
        }
        int[] sorted = new int[to - from];
        for (int i = from; i < to; i++) {
            sorted[start[part(buckets[i], channel)]++] = buckets[i];
        }
        System.arraycopy(sorted, 0, buckets, from, sorted.length);
        int first = part(sorted[0], channel), last = part(sorted[sorted.length - 1], channel);
        long sum = 0;
        for (int i = 0; i < sorted.length - 1; i++) {
            sum += count[sorted[i]];
            int here = part(sorted[i], channel), next = part(sorted[i + 1], channel);
            // Only between different values, and not later than before the last one.
            if (here != next && (sum * 2 >= pixels || next == last)) {
                return from + i + 1;
            }
        }
        return first == last ? from + sorted.length / 2 : from + 1;
    }

    // ----- packing, as GIF wants it (LZW) -----

    private static byte[] pack(byte[] v) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(v.length / 8 + 100);
        final int clear = 256, end = 257, slots = 1 << 14;
        int[] keys = new int[slots], codes = new int[slots];
        int bits = 9, next = 258, held = clear, holding = 9;
        int now = v[0] & 255;
        java.util.Arrays.fill(keys, -1);
        for (int i = 1; i < v.length; i++) {
            int c = v[i] & 255, key = now << 8 | c;
            int slot = (key * 0x9E3779B1) >>> 18;
            while (keys[slot] != -1 && keys[slot] != key) {
                slot = slot + 1 & slots - 1;
            }
            if (keys[slot] == key) {
                now = codes[slot];
                continue;
            }
            held |= now << holding;
            holding += bits;
            while (holding >= 8) {
                out.write(held);
                held >>>= 8;
                holding -= 8;
            }
            if (next < 4096) {
                if (next == 1 << bits) {
                    bits++;
                }
                keys[slot] = key;
                codes[slot] = next++;
            } else {
                held |= clear << holding;
                holding += bits;
                while (holding >= 8) {
                    out.write(held);
                    held >>>= 8;
                    holding -= 8;
                }
                java.util.Arrays.fill(keys, -1);
                bits = 9;
                next = 258;
            }
            now = c;
        }
        held |= now << holding;
        holding += bits;
        while (holding >= 8) {
            out.write(held);
            held >>>= 8;
            holding -= 8;
        }
        if (next == 1 << bits && bits < 12) {
            bits++;
        }
        held |= end << holding;
        holding += bits;
        while (holding > 0) {
            out.write(held);
            held >>>= 8;
            holding -= 8;
        }
        return out.toByteArray();
    }
}
