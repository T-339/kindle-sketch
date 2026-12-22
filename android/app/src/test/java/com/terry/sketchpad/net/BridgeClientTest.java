package com.terry.sketchpad.net;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** The client against a scripted PC. */
public class BridgeClientTest implements BridgeClient.Listener {
    private ServerSocket server;
    private BridgeClient client;
    private Socket peer;
    private BufferedReader in;

    @Before public void open() throws IOException {
        server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        server.setSoTimeout(5000);
        client = new BridgeClient("id", "My tablet", this);
        client.setSurfaceSize(1280, 800);
    }

    @After public void close() throws IOException {
        client.stop();
        server.close();
        if (peer != null) {
            peer.close();
        }
    }

    @Override public void onBridgeChanged() {
    }

    private void accept(String reply) throws Exception {
        peer = server.accept();
        peer.setSoTimeout(5000);
        in = new BufferedReader(new InputStreamReader(peer.getInputStream(), "US-ASCII"));
        assertEquals("HELLO 1 id 1280 800 My%20tablet", in.readLine());
        send(reply);
    }

    private void send(String line) throws IOException {
        peer.getOutputStream().write((line + "\n").getBytes("US-ASCII"));
    }

    private void waitFor(BridgeClient.Link link) throws Exception {
        for (int i = 0; i < 1000 && client.link() != link; i++) {
            Thread.sleep(5);
        }
        assertEquals(link, client.link());
    }

    private void connect() throws Exception {
        client.start("127.0.0.1", server.getLocalPort());
        accept("WELCOME 1 My%20PC");
        waitFor(BridgeClient.Link.CONNECTED);
    }

    /** Reads messages up to one of the given kind, checking the numbering on the way. */
    private long seq;

    private List<String> readUntil(String kind) throws IOException {
        List<String> touches = new ArrayList<String>();
        String line;
        while ((line = in.readLine()) != null) {
            if (!line.equals("BYE")) {
                assertEquals("numbering in " + line, ++seq, Long.parseLong(line.split(" ")[1]));
            }
            if (!line.startsWith("P ")) {
                touches.add(line);
            }
            if (line.startsWith(kind)) {
                return touches;
            }
        }
        throw new IOException("closed before " + kind);
    }

    @Test public void strokesHaveTheirOwnNumbers() throws Exception {
        connect();
        for (int n = 0; n < 3; n++) {
            client.down(0, 0.1f, 0.2f, 1f);
            client.move(0, 0.3f, 0.4f, 1f);
            client.up(0, 0.5f, 1f, 1f);
        }
        for (int n = 1; n <= 3; n++) {
            List<String> stroke = readUntil("U");
            assertEquals(3, stroke.size());
            for (String line : stroke) {
                assertEquals(String.valueOf(n), line.split(" ")[2]);
            }
            assertTrue(stroke.get(0), stroke.get(0).endsWith("0.10000 0.20000 1.00000"));
        }
    }

    @Test public void touchesWithoutConnectionAreNotSentLater() throws Exception {
        client.down(0, 0.1f, 0.1f, 1f);
        connect();
        client.move(0, 0.2f, 0.2f, 1f);     // belongs to a stroke that began earlier
        client.up(0, 0.2f, 0.2f, 1f);
        client.down(0, 0.9f, 0.9f, 1f);
        List<String> first = readUntil("D");
        assertEquals(1, first.size());
    }

    @Test public void downWithoutUpCancelsTheOldStroke() throws Exception {
        connect();
        client.down(0, 0.1f, 0.1f, 1f);
        client.down(0, 0.5f, 0.5f, 1f);
        client.up(0, 0.5f, 0.5f, 1f);
        client.up(0, 0.5f, 0.5f, 1f);       // a second lift is ignored
        client.down(0, 0.5f, 0.5f, 1f);
        StringBuilder order = new StringBuilder();
        for (String line : readUntil("U")) {
            order.append(line.charAt(0));
        }
        order.append(readUntil("D").size());
        assertEquals("DCDU1", order.toString());
    }

    @Test public void stopEndsStrokeAndSaysGoodbye() throws Exception {
        connect();
        client.down(0, 0.1f, 0.1f, 1f);
        client.stop();
        List<String> all = readUntil("BYE");
        assertEquals("D", all.get(0).substring(0, 1));
        assertEquals("C", all.get(1).substring(0, 1));
        assertEquals("BYE", all.get(2));
        assertEquals(null, in.readLine());
        assertEquals(BridgeClient.Link.OFF, client.link());
    }

    @Test public void crowdedQueueKeepsEveryDownAndUp() throws Exception {
        connect();
        for (int n = 0; n < 20; n++) {
            client.down(0, 0f, 0f, 1f);
            for (int i = 0; i < 500; i++) {
                client.move(0, i / 500f, 0f, 1f);
            }
            client.up(0, 1f, 0f, 1f);
        }
        for (int n = 0; n < 20; n++) {
            List<String> stroke = readUntil("U");
            assertEquals('D', stroke.get(0).charAt(0));
            for (String line : stroke.subList(1, stroke.size() - 1)) {
                assertEquals('M', line.charAt(0));
            }
        }
    }

    @Test public void reconnectsAndStartsCleanly() throws Exception {
        connect();
        client.down(0, 0.1f, 0.1f, 1f);
        peer.close();
        accept("WELCOME 1 PC");
        waitFor(BridgeClient.Link.CONNECTED);
        seq = 0;
        client.move(0, 0.2f, 0.2f, 1f);
        client.down(0, 0.3f, 0.3f, 1f);
        List<String> first = readUntil("D");
        assertEquals(1, first.size());
        assertEquals("1", first.get(0).split(" ")[2]);
    }

    @Test public void refusalIsShownAndNotRetried() throws Exception {
        client.start("127.0.0.1", server.getLocalPort());
        accept("REFUSE Another%20tablet");
        waitFor(BridgeClient.Link.REFUSED);
        assertEquals("Another tablet", client.error());
        server.setSoTimeout(1500);
        try {
            server.accept();
            throw new AssertionError("connected again");
        } catch (java.net.SocketTimeoutException expected) {
            // Good.
        }
    }

    @Test public void stateAndAreaArrive() throws Exception {
        connect();
        send("AREA 0.10000 0.00000 0.90000 1.00000");
        send("STATE blocked Krita%20is%20minimised");
        for (int i = 0; i < 400 && client.state().isEmpty(); i++) {
            Thread.sleep(5);
        }
        assertEquals("blocked", client.state());
        assertEquals("Krita is minimised", client.detail());
        assertEquals(0.9f, client.area()[2], 0f);
    }

    @Test public void olderPcGetsOnlyStrokes() throws Exception {
        connect();
        client.hover(0, 0.1f, 0.1f);
        client.click(0, 0.1f, 0.1f);
        client.showWindow(true);
        client.down(0, 0.1f, 0.1f, 1f);
        assertEquals(1, readUntil("D").size());
    }

    @Test public void cursorMovesClicksAndViews() throws Exception {
        connect();
        send("CAN 00ff move picture");
        for (int i = 0; i < 400 && !client.canMove(); i++) {
            Thread.sleep(5);
        }
        assertTrue(readUntil("V").get(0).endsWith(" page"));
        assertFalse(client.canZoom());
        client.zoomStart(0, 0.5f, 0.5f);    // this PC would not understand it
        client.hover(0, 0.25f, 0.5f);
        client.click(0, 0.25f, 0.5f);
        List<String> lines = readUntil("K");
        assertTrue(lines.get(0), lines.get(0).matches("H \\d+ \\d+ 0.25000 0.50000"));
        assertTrue(lines.get(1), lines.get(1).matches("K \\d+ \\d+ 0.25000 0.50000"));
        client.down(0, 0.1f, 0.1f, 1f);
        client.hover(0, 0.9f, 0.9f);        // never in the middle of a stroke
        client.click(0, 0.9f, 0.9f);
        client.up(0, 0.1f, 0.1f, 1f);
        assertEquals(2, readUntil("U").size());
        client.down(0, 0.1f, 0.1f, 1f);
        client.showWindow(true);
        lines = readUntil("V");
        assertEquals("C", lines.get(1).substring(0, 1));
        assertTrue(lines.get(2).endsWith(" window"));
    }

    @Test public void pinch() throws Exception {
        connect();
        send("CAN 00ff move picture zoom");
        for (int i = 0; i < 400 && !client.canZoom(); i++) {
            Thread.sleep(5);
        }
        readUntil("V");
        client.down(0, 0.1f, 0.1f, 1f);
        client.zoomStart(0, 0.25f, 0.5f);
        client.zoom(0, 0.25f, 0.5f, 1.25f);
        client.zoom(0, 0.25f, 0.5f, 0.8f);
        client.zoom(0, 0.25f, 0.5f, 2f);
        client.click(0, 0.1f, 0.1f);
        List<String> lines = readUntil("K");
        assertTrue(lines.get(1).startsWith("C "));
        assertTrue(lines.get(2), lines.get(2).matches("Z \\d+ \\d+ 0.25000 0.50000 10000"));
        double total = 1;
        for (String l : lines.subList(3, lines.size() - 1)) {
            total *= Integer.parseInt(l.split(" ")[5]) / 10000.0;
        }
        assertEquals(2, total, 0.001);
    }

    @Test public void movingThePage() throws Exception {
        connect();
        send("CAN 00ff move picture zoom pan");
        for (int i = 0; i < 400 && !client.canZoom(); i++) {
            Thread.sleep(5);
        }
        readUntil("V");
        client.pan(0, 0.9f, 0.9f);              // nothing was taken hold of
        client.panEnd(0, 0.9f, 0.9f);
        client.panStart(0, 0.25f, 0.5f);
        client.pan(0, 0.3f, 0.5f);
        client.pan(0, 0.35f, 0.5f);
        client.panEnd(0, 0.5f, 0.5f);
        client.panEnd(0, 0.9f, 0.9f);
        client.click(0, 0.1f, 0.1f);
        List<String> lines = readUntil("K");
        assertTrue(lines.get(0), lines.get(0).matches("G \\d+ \\d+ 0.25000 0.50000 start"));
        String beforeEnd = lines.get(lines.size() - 3);
        assertTrue(beforeEnd, beforeEnd.matches("G \\d+ \\d+ 0.35000 0.50000 move"));
        String end = lines.get(lines.size() - 2);
        assertTrue(end, end.matches("G \\d+ \\d+ 0.50000 0.50000 end"));
    }

    @Test public void newSizeIsTold() throws Exception {
        client.setSurfaceSize(1280, 752);
        client.setSurfaceSize(1280, 800);
        connect();
        client.setSurfaceSize(1280, 800);       // the same: the connection stays
        client.down(0, 0.1f, 0.1f, 1f);
        readUntil("D");
        client.setSurfaceSize(1196, 800);
        Socket old = peer;
        peer = server.accept();
        peer.setSoTimeout(5000);
        in = new BufferedReader(new InputStreamReader(peer.getInputStream(), "US-ASCII"));
        assertEquals("HELLO 1 id 1196 800 My%20tablet", in.readLine());
        old.close();
    }

    @Test public void silentPcIsNoticed() throws Exception {
        connect();
        long start = System.currentTimeMillis();
        while (client.link() == BridgeClient.Link.CONNECTED && System.currentTimeMillis() - start < 8000) {
            Thread.sleep(20);
        }
        assertEquals(BridgeClient.Link.CONNECTING, client.link());
        assertEquals("Connection lost", client.error());
    }
}
