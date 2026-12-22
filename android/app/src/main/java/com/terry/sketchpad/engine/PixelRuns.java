package com.terry.sketchpad.engine;

/**
 * Packs pixels as (count, colour) pairs. Drawings are mostly empty or one
 * colour, so undo steps usually shrink to a small fraction of their size.
 */
final class PixelRuns {
    private PixelRuns() {
    }

    /** Returns the packed pixels, or a plain copy if packing would not help. */
    static int[] pack(int[] pixels, int[] scratch) {
        int n = 0;
        for (int i = 0; i < pixels.length; ) {
            int colour = pixels[i], start = i;
            do {
                i++;
            } while (i < pixels.length && pixels[i] == colour);
            if (n + 2 >= pixels.length) {
                return pixels.clone();
            }
            scratch[n++] = i - start;
            scratch[n++] = colour;
        }
        int[] packed = new int[n];
        System.arraycopy(scratch, 0, packed, 0, n);
        return packed;
    }

    /** A packed array is always shorter than the pixels, so length tells them apart. */
    static void unpack(int[] packed, int[] pixels) {
        if (packed.length == pixels.length) {
            System.arraycopy(packed, 0, pixels, 0, pixels.length);
            return;
        }
        int at = 0;
        for (int i = 0; i < packed.length; i += 2) {
            int end = at + packed[i];
            java.util.Arrays.fill(pixels, at, end, packed[i + 1]);
            at = end;
        }
    }
}
