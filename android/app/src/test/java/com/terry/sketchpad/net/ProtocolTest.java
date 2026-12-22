package com.terry.sketchpad.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Locale;

public class ProtocolTest {
    private static String unit(float v) {
        StringBuilder b = new StringBuilder();
        Protocol.appendUnit(b, v);
        return b.toString();
    }

    @Test public void numbersAreTheSameInEveryLanguage() {
        Locale old = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            assertEquals("0.50000", unit(0.5f));
            assertEquals("0.00001", unit(0.00001f));
            assertEquals("1.00000", unit(1.5f));
            assertEquals("0.00000", unit(-3f));
            assertEquals("0.00000", unit(Float.NaN));
        } finally {
            Locale.setDefault(old);
        }
        for (int i = 0; i <= 100000; i += 7) {
            assertEquals(i / 100000.0, Double.parseDouble(unit(i / 100000f)), 0.000006);
        }
    }

    @Test public void textSurvives() {
        for (String s : new String[]{"", "Me & my PC", "Büro 100%", "a+b"}) {
            assertEquals(s, Protocol.decode(Protocol.encode(s)));
            assertEquals(-1, Protocol.encode(s).indexOf(' '));
        }
    }

    @Test public void discoveryAnswers() {
        Discovery.Found f = Discovery.parse("ASDB! 1 50515 My%20PC\n", "10.0.0.2");
        assertEquals("My PC", f.name);
        assertEquals(50515, f.port);
        assertNull(Discovery.parse("ASDB! 2 50515 PC", "x"));
        assertNull(Discovery.parse("ASDB! 1 99999 PC", "x"));
        assertNull(Discovery.parse("hello", "x"));
    }
}
