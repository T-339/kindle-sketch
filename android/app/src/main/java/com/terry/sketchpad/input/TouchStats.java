package com.terry.sketchpad.input;

import java.util.HashSet;
import java.util.Set;

/** Collects what the touchscreen reports, to find out what it can really sense. */
public final class TouchStats {
    /** Smallest and largest value seen, and how many different ones. */
    public static final class Range {
        private float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        private final Set<Integer> values = new HashSet<Integer>();

        void add(float v) {
            min = Math.min(min, v);
            max = Math.max(max, v);
            if (values.size() < 1000) {
                values.add(Math.round(v * 1000));
            }
        }

        public int distinct() {
            return values.size();
        }

        @Override public String toString() {
            return values.isEmpty() ? "-" : (distinct() == 1 ? "always " + round(min)
                    : round(min) + " to " + round(max) + ", " + distinct() + " different values");
        }

        private static String round(float v) {
            return String.valueOf(Math.round(v * 1000) / 1000f);
        }
    }

    public final Range pressure = new Range();
    public final Range size = new Range();
    public final Range width = new Range();
    public int downs, ups, cancels, samples, mostFingers;
    private long strokeStart, strokeEnd, totalTime;
    private int strokeSamples, timedSamples;

    public void down(long time) {
        downs++;
        strokeStart = strokeEnd = time;
        strokeSamples = 0;
    }

    public void sample(long time, float p, float s, float w) {
        samples++;
        strokeSamples++;
        strokeEnd = time;
        pressure.add(p);
        size.add(s);
        width.add(w);
    }

    public void end(boolean cancelled) {
        if (cancelled) {
            cancels++;
        } else {
            ups++;
        }
        totalTime += strokeEnd - strokeStart;
        timedSamples += strokeSamples;
    }

    /** Samples a second while a finger is moving, or 0 when not known yet. */
    public int samplesPerSecond() {
        return totalTime < 200 ? 0 : (int) (timedSamples * 1000L / totalTime);
    }

    /** A plain answer about pressure, held back until there is enough to go on. */
    public String verdict() {
        if (samples < 200) {
            return "Draw some more, pressing lightly and then firmly.";
        }
        if (pressure.distinct() > 8) {
            return "Pressure changes. If it follows how hard you press, and not only how much of "
                    + "your finger touches, it can control line width.";
        }
        if (pressure.distinct() > 1) {
            return "Pressure has only " + pressure.distinct() + " levels, too few for line width.";
        }
        if (size.distinct() > 4 || width.distinct() > 4) {
            return "No pressure sensing. The size of the touch changes, but that is not pressure.";
        }
        return "No pressure sensing: the screen always reports the same value.";
    }
}
