package com.terry.sketchpad.input;

/**
 * The line under the finger, shown at once and taken away again when the PC's
 * picture has caught up with it.
 */
public final class InkTrail {
    private float[] x = new float[512], y = new float[512];
    private long[] time = new long[512];
    private boolean[] start = new boolean[512];     // begins a stroke: not joined to the one before
    private int from, count;

    public int size() { return count; }
    public float x(int i) { return x[from + i]; }
    public float y(int i) { return y[from + i]; }
    public boolean startsStroke(int i) { return i == 0 || start[from + i]; }

    public void add(float px, float py, long ms, boolean starts) {
        if (from + count == x.length) {
            makeRoom();
        }
        int i = from + count++;
        x[i] = px;
        y[i] = py;
        time[i] = ms;
        start[i] = starts;
    }

    private void makeRoom() {
        int length = count > x.length / 2 ? x.length * 2 : x.length;
        float[] nx = new float[length], ny = new float[length];
        long[] nt = new long[length];
        boolean[] ns = new boolean[length];
        System.arraycopy(x, from, nx, 0, count);
        System.arraycopy(y, from, ny, 0, count);
        System.arraycopy(time, from, nt, 0, count);
        System.arraycopy(start, from, ns, 0, count);
        x = nx;
        y = ny;
        time = nt;
        start = ns;
        from = 0;
    }

    /**
     * Removes what is no longer needed. The last removed point is kept while its
     * stroke goes on after it, so that no hole opens. Returns true if any went.
     */
    public boolean removeUntil(long ms) {
        int n = 0;
        while (n < count && time[from + n] <= ms) {
            n++;
        }
        if (n > 0 && n < count && !start[from + n]) {
            n--;
        }
        from += n;
        count -= n;
        return n > 0;
    }

    /** Forgets the stroke that was begun last. */
    public void dropLastStroke() {
        while (count > 0 && !start[from + --count]) {
            continue;
        }
    }

    public void clear() {
        from = count = 0;
    }
}
