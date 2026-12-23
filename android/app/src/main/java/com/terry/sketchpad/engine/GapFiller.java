package com.terry.sketchpad.engine;

import java.util.Arrays;

/**
 * Fills a gap in a picture with texture from around it.
 *
 * Every spot in and near the gap looks for the small patch elsewhere in the
 * picture that resembles its surroundings most, and the gap takes the colours
 * of those patches. This is repeated from a tiny version of the picture up to
 * the full size. Grass, sky, walls and water come out well; it cannot know
 * what an object behind the gap looked like.
 *
 * The search is "PatchMatch" (Barnes and others, 2009).
 */
public final class GapFiller {
    public interface Progress {
        /** Returns false to give up. */
        boolean at(float done);
    }

    private static final int R = 3;                 // patches are 7 x 7
    private static final byte KNOWN = 0, GAP = 1, OUTSIDE = 2;

    private int seed = 12345;
    private final Progress progress;
    private float work, workDone;

    private GapFiller(Progress progress) {
        this.progress = progress;
    }

    /**
     * Fills the marked pixels in place. Pixels that are not fully opaque count
     * as outside the picture: they are neither filled nor used.
     *
     * @return false if it was given up, with the pixels unchanged
     */
    public static boolean fill(int[] pixels, int width, int height, boolean[] gap, Progress progress) {
        int left = width, top = height, right = -1, bottom = -1;
        for (int y = 0, i = 0; y < height; y++) {
            for (int x = 0; x < width; x++, i++) {
                if (gap[i]) {
                    left = Math.min(left, x);
                    right = Math.max(right, x);
                    top = Math.min(top, y);
                    bottom = y;
                }
            }
        }
        if (right < 0) {
            return true;
        }
        int around = Math.max(80, Math.min(300, Math.max(right - left, bottom - top)));
        left = Math.max(0, left - around);
        top = Math.max(0, top - around);
        right = Math.min(width, right + around + 1);
        bottom = Math.min(height, bottom + around + 1);
        Level full = new Level(right - left, bottom - top);
        for (int y = 0, i = 0; y < full.h; y++) {
            for (int x = 0; x < full.w; x++, i++) {
                int from = (y + top) * width + x + left;
                full.rgb[i] = pixels[from];
                full.state[i] = pixels[from] >>> 24 != 255 ? OUTSIDE : gap[from] ? GAP : KNOWN;
            }
        }
        if (!new GapFiller(progress).solve(full)) {
            return false;
        }
        for (int y = 0, i = 0; y < full.h; y++) {
            for (int x = 0; x < full.w; x++, i++) {
                if (full.state[i] == GAP) {
                    pixels[(y + top) * width + x + left] = full.rgb[i];
                }
            }
        }
        return true;
    }

    /** Widens the marked area, because outlines drawn by hand are never exact. */
    public static void grow(boolean[] marked, int width, int height, int by) {
        spread(marked, width, height, by, true);
        spread(marked, width, height, by, false);
    }

    private static void spread(boolean[] marked, int width, int height, int by, boolean across) {
        int lines = across ? height : width, length = across ? width : height, step = across ? 1 : width;
        boolean[] line = new boolean[length];
        for (int n = 0; n < lines; n++) {
            int start = across ? n * width : n, last = -by - 1;
            for (int i = 0; i < length; i++) {
                line[i] = marked[start + i * step];
            }
            for (int i = 0; i < length; i++) {
                last = line[i] ? i : last;
                marked[start + i * step] = i - last <= by;
            }
            last = length + by;
            for (int i = length - 1; i >= 0; i--) {
                last = line[i] ? i : last;
                marked[start + i * step] |= last - i <= by;
            }
        }
    }

    private static final class Level {
        final int w, h;
        final int[] rgb;
        final byte[] state;
        boolean[] source;       // a whole patch of known picture lies around here
        int[] sources;
        int[] targets;          // spots whose patch touches the gap
        int[] match;            // for each target spot, the middle of the patch that suits it; else -1
        int[] error;
        float[] trust;          // more near the edge of the gap, so that the picture grows inwards

        Level(int w, int h) {
            this.w = w;
            this.h = h;
            rgb = new int[w * h];
            state = new byte[w * h];
        }

        Level half() {
            Level s = new Level((w + 1) / 2, (h + 1) / 2);
            for (int y = 0; y < s.h; y++) {
                for (int x = 0; x < s.w; x++) {
                    int r = 0, g = 0, b = 0, n = 0;
                    boolean gap = false, outside = false;
                    for (int k = 0; k < 4; k++) {
                        int i = Math.min(h - 1, 2 * y + (k >> 1)) * w + Math.min(w - 1, 2 * x + (k & 1));
                        gap |= state[i] == GAP;
                        outside |= state[i] == OUTSIDE;
                        if (state[i] == KNOWN) {
                            r += rgb[i] >> 16 & 255;
                            g += rgb[i] >> 8 & 255;
                            b += rgb[i] & 255;
                            n++;
                        }
                    }
                    s.state[y * s.w + x] = gap ? GAP : outside ? OUTSIDE : KNOWN;
                    s.rgb[y * s.w + x] = n == 0 ? 0xff808080
                            : 0xff000000 | r / n << 16 | g / n << 8 | b / n;
                }
            }
            return s;
        }

        int gapSide() {
            int left = w, right = -1, top = h, bottom = -1;
            for (int i = 0; i < state.length; i++) {
                if (state[i] == GAP) {
                    left = Math.min(left, i % w);
                    right = Math.max(right, i % w);
                    top = Math.min(top, i / w);
                    bottom = i / w;
                }
            }
            return Math.max(right - left, bottom - top) + 1;
        }

        void prepare() {
            source = new boolean[w * h];
            sources = new int[w * h];
            targets = new int[w * h];
            match = new int[w * h];
            error = new int[w * h];
            int ns = 0, nt = 0;
            for (int y = 0, i = 0; y < h; y++) {
                for (int x = 0; x < w; x++, i++) {
                    match[i] = -1;
                    boolean whole = x >= R && y >= R && x < w - R && y < h - R, gap = false;
                    for (int v = Math.max(0, y - R); v <= Math.min(h - 1, y + R); v++) {
                        for (int u = Math.max(0, x - R); u <= Math.min(w - 1, x + R); u++) {
                            byte s = state[v * w + u];
                            whole &= s == KNOWN;
                            gap |= s == GAP;
                        }
                    }
                    if (whole) {
                        source[i] = true;
                        sources[ns++] = i;
                    }
                    if (gap && state[i] != OUTSIDE) {
                        targets[nt++] = i;
                    }
                }
            }
            sources = Arrays.copyOf(sources, ns);
            targets = Arrays.copyOf(targets, nt);
            findTrust();
        }

        private void findTrust() {
            trust = new float[w * h];
            int[] now = new int[w * h];
            int count = 0;
            for (int i : targets) {
                if (state[i] == KNOWN) {
                    trust[i] = 1;
                    now[count++] = i;
                }
            }
            for (int at = 0; at < count; at++) {        // outwards from the edge, step by step
                int i = now[at], x = i % w;
                float next = Math.max(1e-6f, trust[i] * 0.85f);
                int[] beside = {x > 0 ? i - 1 : i, x < w - 1 ? i + 1 : i, i >= w ? i - w : i, i + w < w * h ? i + w : i};
                for (int n : beside) {
                    if (state[n] == GAP && trust[n] == 0) {
                        trust[n] = next;
                        now[count++] = n;
                    }
                }
            }
        }

        /** A first guess: colours seep in from the edge. */
        void seep() {
            boolean[] have = new boolean[w * h];
            for (int i = 0; i < have.length; i++) {
                have[i] = state[i] == KNOWN;
            }
            boolean more = true;
            while (more) {
                more = false;
                boolean[] now = have.clone();
                for (int i : targets) {
                    if (now[i] || state[i] != GAP) {
                        continue;
                    }
                    int r = 0, g = 0, b = 0, n = 0, x = i % w, y = i / w;
                    for (int v = Math.max(0, y - 1); v <= Math.min(h - 1, y + 1); v++) {
                        for (int u = Math.max(0, x - 1); u <= Math.min(w - 1, x + 1); u++) {
                            int j = v * w + u;
                            if (now[j]) {
                                r += rgb[j] >> 16 & 255;
                                g += rgb[j] >> 8 & 255;
                                b += rgb[j] & 255;
                                n++;
                            }
                        }
                    }
                    if (n > 0) {
                        rgb[i] = 0xff000000 | r / n << 16 | g / n << 8 | b / n;
                        have[i] = true;
                        more = true;
                    }
                }
            }
        }

        /** How different two patches are; stops counting once it is worse than the limit. */
        int difference(int target, int from, int limit) {
            int tx = target % w, ty = target / w, sum = 0;
            int left = Math.max(-R, -tx), right = Math.min(R, w - 1 - tx);
            for (int v = Math.max(-R, -ty); v <= Math.min(R, h - 1 - ty); v++) {
                int a = target + v * w, b = from + v * w;
                for (int u = left; u <= right; u++) {
                    if (state[a + u] != OUTSIDE) {
                        int p = rgb[a + u], q = rgb[b + u];
                        int dr = (p >> 16 & 255) - (q >> 16 & 255);
                        int dg = (p >> 8 & 255) - (q >> 8 & 255);
                        int db = (p & 255) - (q & 255);
                        sum += dr * dr + dg * dg + db * db;
                    }
                }
                if (sum >= limit) {
                    return sum;
                }
            }
            return sum;
        }
    }

    private boolean solve(Level full) {
        java.util.ArrayList<Level> levels = new java.util.ArrayList<Level>();
        levels.add(full);
        while (true) {
            Level last = levels.get(levels.size() - 1);
            if (last.gapSide() <= 10 || Math.min(last.w, last.h) < 48) {
                break;
            }
            levels.add(last.half());
        }
        for (int n = levels.size() - 1; n >= 0; n--) {
            levels.get(n).prepare();
            work += levels.get(n).targets.length * (float) rounds(n) * searches(n);
        }
        Level below = null;
        for (int n = levels.size() - 1; n >= 0; n--) {
            Level l = levels.get(n);
            if (l.sources.length < 20) {        // hardly any picture to take from
                l.seep();
                below = null;
                continue;
            }
            if (below == null) {
                l.seep();
                for (int i : l.targets) {
                    l.match[i] = l.sources[random(l.sources.length)];
                }
            } else {
                enlarge(below, l);
                blend(l);
            }
            for (int round = 0; round < rounds(n); round++) {
                if (!search(l, searches(n), n == 0)) {
                    return false;
                }
                blend(l);
            }
            below = l;
        }
        return true;
    }

    /** The larger the picture, the less there is left to find out, and the longer it takes. */
    private static int rounds(int level) {
        return level == 0 ? 1 : level == 1 ? 3 : 8;
    }

    private static int searches(int level) {
        return level == 0 ? 1 : level == 1 ? 2 : 4;
    }

    private void enlarge(Level from, Level to) {
        for (int i : to.targets) {
            int x = i % to.w, y = i / to.w;
            int m = from.match[y / 2 * from.w + x / 2];
            int at = -1;
            if (m >= 0) {
                int u = m % from.w * 2 + (x & 1), v = m / from.w * 2 + (y & 1);
                at = u < to.w && v < to.h ? v * to.w + u : -1;
            }
            to.match[i] = at >= 0 && to.source[at] ? at : to.sources[random(to.sources.length)];
            to.error[i] = 1;
        }
    }

    private boolean search(Level l, int times, boolean onlyNear) {
        for (int i : l.targets) {
            l.error[i] = l.difference(i, l.match[i], Integer.MAX_VALUE);
        }
        for (int time = 0; time < times; time++) {
            int step = time % 2 == 0 ? 1 : -1, count = l.targets.length;
            for (int k = 0; k < count; k++) {
                if (k % 4096 == 0 && !progress.at(Math.min(1, (workDone + k) / work))) {
                    return false;
                }
                int i = l.targets[step > 0 ? k : count - 1 - k];
                int x = i % l.w;
                if (x - step >= 0 && x - step < l.w && l.match[i - step] >= 0) {
                    offer(l, i, l.match[i - step], step, 0);
                }
                int above = i - step * l.w;
                if (above >= 0 && above < l.match.length && l.match[above] >= 0) {
                    offer(l, i, l.match[above], 0, step);
                }
                for (int far = onlyNear ? 4 : Math.max(l.w, l.h); far > 0; far /= 2) {
                    offer(l, i, l.match[i], random(2 * far + 1) - far, random(2 * far + 1) - far);
                }
            }
            workDone += count;
        }
        return true;
    }

    private static void offer(Level l, int target, int near, int dx, int dy) {
        int x = near % l.w + dx, y = near / l.w + dy;
        if (x < 0 || y < 0 || x >= l.w || y >= l.h) {
            return;
        }
        int from = y * l.w + x;
        if (from != l.match[target] && l.source[from]) {
            int e = l.difference(target, from, l.error[target]);
            if (e < l.error[target]) {
                l.error[target] = e;
                l.match[target] = from;
            }
        }
    }

    /** Each pixel of the gap becomes the average of what all patches over it propose. */
    private static void blend(Level l) {
        double sum = 1;
        for (int i : l.targets) {
            sum += l.error[i];
        }
        float usual = (float) (sum / Math.max(1, l.targets.length)) * 0.3f + 1;
        float[] weight = new float[l.w * l.h];
        for (int i : l.targets) {
            float e = 1 + l.error[i] / usual;
            weight[i] = l.trust[i] / (e * e);
        }
        int[] result = new int[l.targets.length];
        for (int k = 0; k < result.length; k++) {
            int i = l.targets[k];
            if (l.state[i] != GAP) {
                continue;
            }
            int x = i % l.w, y = i / l.w;
            float r = 0, g = 0, b = 0, all = 0;
            for (int v = Math.max(-R, -y); v <= Math.min(R, l.h - 1 - y); v++) {
                for (int u = Math.max(-R, -x); u <= Math.min(R, l.w - 1 - x); u++) {
                    int t = i + v * l.w + u;
                    if (l.match[t] >= 0) {
                        int c = l.rgb[l.match[t] - v * l.w - u];        // known picture, never the gap
                        float w = weight[t];
                        r += w * (c >> 16 & 255);
                        g += w * (c >> 8 & 255);
                        b += w * (c & 255);
                        all += w;
                    }
                }
            }
            result[k] = all <= 0 ? l.rgb[i] : 0xff000000 | Math.round(r / all) << 16
                    | Math.round(g / all) << 8 | Math.round(b / all);
        }
        for (int k = 0; k < result.length; k++) {
            if (l.state[l.targets[k]] == GAP) {
                l.rgb[l.targets[k]] = result[k];
            }
        }
    }

    private int random(int below) {
        seed ^= seed << 13;
        seed ^= seed >>> 17;
        seed ^= seed << 5;
        return (seed >>> 1) % below;
    }
}
