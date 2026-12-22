package com.terry.sketchpad.net;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;

/** Messages exchanged with the PC. See docs/PROTOCOL.md. */
public final class Protocol {
    public static final int VERSION = 1;
    public static final int TCP_PORT = 50515;
    public static final int UDP_PORT = 50516;
    public static final int HEARTBEAT_MS = 400;

    private Protocol() {
    }

    public static String hello(String device, int width, int height, String name) {
        return "HELLO " + VERSION + ' ' + device + ' ' + width + ' ' + height + ' ' + encode(name);
    }

    /** Appends one message about the finger, ending in a newline. W and V choose the view. */
    static void appendTouch(StringBuilder out, char kind, long seq, long stroke, long ms,
                            float x, float y, float pressure) {
        if (kind == 'W' || kind == 'V') {
            out.append("V ").append(seq).append(' ').append(ms).append(kind == 'W' ? " window\n" : " page\n");
            return;
        }
        if (kind == 'H' || kind == 'K') {
            out.append(kind).append(' ').append(seq).append(' ').append(ms);
            appendUnit(out.append(' '), x);
            appendUnit(out.append(' '), y);
            out.append('\n');
            return;
        }
        if (kind == 'g' || kind == 'G' || kind == 'e') {    // two fingers move the page
            out.append("G ").append(seq).append(' ').append(ms);
            appendUnit(out.append(' '), x);
            appendUnit(out.append(' '), y);
            out.append(kind == 'g' ? " start\n" : kind == 'G' ? " move\n" : " end\n");
            return;
        }
        if (kind == 'Z') {              // two fingers; the pressure field holds the scale
            out.append("Z ").append(seq).append(' ').append(ms);
            appendUnit(out.append(' '), x);
            appendUnit(out.append(' '), y);
            out.append(' ').append(Math.max(100, Math.min(1000000, Math.round(pressure * 10000)))).append('\n');
            return;
        }
        out.append(kind).append(' ').append(seq).append(' ').append(stroke).append(' ').append(ms);
        if (kind != 'C') {
            appendUnit(out.append(' '), x);
            appendUnit(out.append(' '), y);
            appendUnit(out.append(' '), pressure);
        }
        out.append('\n');
    }

    /**
     * Writes 0..1 with five decimals. String.format would be slow here and
     * would write a decimal comma on tablets set to some languages.
     */
    static void appendUnit(StringBuilder out, float value) {
        int n = value > 0 ? Math.round(Math.min(value, 1f) * 100000f) : 0; // NaN gives 0
        if (n >= 100000) {
            out.append("1.00000");
            return;
        }
        out.append("0.");
        for (int digit = 10000; digit > 0; digit /= 10) {
            out.append((char) ('0' + n / digit % 10));
        }
    }

    public static String encode(String text) {
        try {
            String result = URLEncoder.encode(text, "UTF-8").replace("+", "%20");
            return result.isEmpty() ? "-" : result;
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static String decode(String text) {
        try {
            return "-".equals(text) ? "" : URLDecoder.decode(text, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException damaged) {
            return text;
        }
    }
}
