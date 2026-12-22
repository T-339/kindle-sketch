package com.terry.sketchpad.net;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sends strokes to the PC and keeps the connection alive.
 *
 * Touch methods are called on the UI thread and never wait for the network.
 * A stroke is sent only if its finger-down was sent on the same connection, so
 * the PC never sees half a stroke after a reconnect.
 */
public final class BridgeClient {
    public enum Link { OFF, CONNECTING, CONNECTED, REFUSED }

    /** Called on network threads. */
    public interface Listener {
        /** The connection or the PC's state changed; read it from the client. */
        void onBridgeChanged();
    }

    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int SILENCE_TIMEOUT_MS = 5000;
    private static final int CROWDED = 64;

    private static final class Item {
        final char kind;
        final long ms;
        float x, y, pressure;

        Item(char kind, long ms, float x, float y, float pressure) {
            this.kind = kind;
            this.ms = ms;
            this.x = x;
            this.y = y;
            this.pressure = pressure;
        }
    }

    private final Object lock = new Object();
    private final ArrayDeque<Item> queue = new ArrayDeque<Item>();
    private final String device;
    private final String name;
    private final Listener listener;

    private Thread thread;          // non-null while a connection is wanted
    private Socket socket;
    private boolean strokeOpen;     // finger-down queued, its end not yet
    private boolean goodbye;

    private volatile Link link = Link.OFF;
    private volatile String pcName = "";
    private volatile String state = "";
    private volatile String detail = "";
    private volatile String error = "";
    private volatile float[] area = {0f, 0f, 1f, 1f};
    private volatile int roundTripMs = -1;
    private int width = 1, height = 1;
    private int toldWidth, toldHeight;      // what the PC was told on this connection; 0 before that
    private volatile long pingSeq, pingSentAt;
    private volatile long startedAt;
    private volatile boolean canMove;       // the PC knows about hover, click and views
    private volatile boolean canZoom, canPan;
    private boolean panOpen;
    private boolean window;                 // what the PC should show: the whole program or the page
    private PictureClient pictures;

    public BridgeClient(String device, String name, Listener listener) {
        this.device = device;
        this.name = name;
        this.listener = listener;
    }

    public Link link() { return link; }
    public String pcName() { return pcName; }
    /** What the PC does with touches: pending, paused, drawing or blocked. */
    public String state() { return state; }
    public String detail() { return detail; }
    public String error() { return error; }
    /** Part of the surface in use: left, top, right, bottom, each 0..1. */
    public float[] area() { return area; }
    /** Milliseconds to the PC and back, or -1 when not known. */
    public int roundTripMs() { return roundTripMs; }

    /** False on a PC with an older Drawing Bridge, which only understands strokes. */
    public boolean canMove() { return canMove; }

    public boolean canZoom() { return canZoom; }

    /** Turns a time stamp of ours that the PC sent back into a time of this clock. */
    public long penTime(long ms) { return startedAt + ms; }

    /** Call before start(). */
    public void setPictureSink(PictureSink sink) {
        pictures = new PictureClient(sink);
    }

    /** The PC hears the size when connecting, so a change means connecting again. */
    public void setSurfaceSize(int width, int height) {
        synchronized (lock) {
            this.width = Math.max(1, width);
            this.height = Math.max(1, height);
            if (toldWidth != 0 && (toldWidth != this.width || toldHeight != this.height)) {
                toldWidth = 0;
                if (link != Link.OFF) {
                    closeQuietly(socket);
                }
            }
        }
    }

    /** Connects, and keeps reconnecting until stop() is called. */
    public void start(final String host, final int port) {
        stop();
        synchronized (lock) {
            goodbye = false;
            error = "";
            link = Link.CONNECTING;
            thread = new Thread(new Runnable() {
                @Override public void run() {
                    keepConnected(host, port);
                }
            }, "bridge");
            thread.start();
        }
        listener.onBridgeChanged();
    }

    /** Ends any stroke, says goodbye and closes. Returns at once. */
    public void stop() {
        synchronized (lock) {
            if (thread == null) {
                return;
            }
            endStroke('C', now(), 0, 0, 0);
            goodbye = true;
            thread.interrupt();     // in case it is waiting to retry
            thread = null;
            if (link != Link.CONNECTED && socket != null) {
                closeQuietly(socket);
            }
            link = Link.OFF;
            state = detail = "";
            lock.notifyAll();
        }
        listener.onBridgeChanged();
    }

    // ----- strokes, from the UI thread -----

    public void down(long ms, float x, float y, float pressure) {
        synchronized (lock) {
            if (link != Link.CONNECTED) {
                return;
            }
            endStroke('C', ms, 0, 0, 0);
            strokeOpen = true;
            put(new Item('D', ms, x, y, pressure));
        }
    }

    public void move(long ms, float x, float y, float pressure) {
        synchronized (lock) {
            if (!strokeOpen) {
                return;
            }
            Item last = queue.peekLast();
            if (queue.size() > CROWDED && last != null && last.kind == 'M') {
                last.x = x;         // the network is behind: thin out moves only
                last.y = y;
                last.pressure = pressure;
            } else {
                put(new Item('M', ms, x, y, pressure));
            }
        }
    }

    public void up(long ms, float x, float y, float pressure) {
        synchronized (lock) {
            endStroke('U', ms, x, y, pressure);
        }
    }

    public void cancel(long ms) {
        synchronized (lock) {
            endStroke('C', ms, 0, 0, 0);
        }
    }

    /** Moves the PC's cursor without drawing. */
    public void hover(long ms, float x, float y) {
        synchronized (lock) {
            if (link != Link.CONNECTED || !canMove || strokeOpen) {
                return;
            }
            Item last = queue.peekLast();
            if (last != null && last.kind == 'H') {
                last.x = x;         // only where the cursor is now matters
                last.y = y;
            } else {
                put(new Item('H', ms, x, y, 0));
            }
        }
    }

    public void click(long ms, float x, float y) {
        synchronized (lock) {
            if (link == Link.CONNECTED && canMove && !strokeOpen) {
                put(new Item('K', ms, x, y, 0));
            }
        }
    }

    /** Two fingers were put down, with their centre here. */
    public void zoomStart(long ms, float x, float y) {
        synchronized (lock) {
            if (link == Link.CONNECTED && canZoom) {
                endStroke('C', ms, 0, 0, 0);
                put(new Item('Z', ms, x, y, 1));
            }
        }
    }

    /** @param scale how much further apart they are than at the last call */
    public void zoom(long ms, float x, float y, float scale) {
        synchronized (lock) {
            if (link != Link.CONNECTED || !canZoom || strokeOpen) {
                return;
            }
            Item last = queue.peekLast();
            if (last != null && last.kind == 'Z' && last.pressure != 1) {
                last.pressure *= scale;
            } else {
                put(new Item('Z', ms, x, y, scale));
            }
        }
    }

    /** Two fingers take hold of the page here. */
    public void panStart(long ms, float x, float y) {
        synchronized (lock) {
            if (link == Link.CONNECTED && canPan) {
                endStroke('C', ms, 0, 0, 0);
                panOpen = true;
                put(new Item('g', ms, x, y, 0));
            }
        }
    }

    public void pan(long ms, float x, float y) {
        synchronized (lock) {
            if (!panOpen) {
                return;
            }
            Item last = queue.peekLast();
            if (last != null && last.kind == 'G') {
                last.x = x;         // only where the page is now matters
                last.y = y;
            } else {
                put(new Item('G', ms, x, y, 0));
            }
        }
    }

    public void panEnd(long ms, float x, float y) {
        synchronized (lock) {
            if (panOpen) {
                panOpen = false;
                put(new Item('e', ms, x, y, 0));
            }
        }
    }

    /** What the surface stands for: the whole program (true) or only the page. */
    public void showWindow(boolean window) {
        synchronized (lock) {
            this.window = window;
            if (link == Link.CONNECTED && canMove) {
                endStroke('C', now(), 0, 0, 0);
                put(new Item(window ? 'W' : 'V', now(), 0, 0, 0));
            }
        }
    }

    private void endStroke(char kind, long ms, float x, float y, float pressure) {
        if (strokeOpen) {
            strokeOpen = false;
            put(new Item(kind, ms, x, y, pressure));
        }
    }

    private void put(Item item) {
        queue.add(item);
        lock.notifyAll();
    }

    // ----- connection thread -----

    private boolean isCurrent() {
        return thread == Thread.currentThread();
    }

    private void keepConnected(String host, int port) {
        int failures = 0;
        while (true) {
            Socket s = new Socket();
            synchronized (lock) {
                if (!isCurrent()) {
                    return;
                }
                socket = s;
                toldWidth = 0;
            }
            boolean greeted = false;
            String problem;
            try {
                s.setTcpNoDelay(true);
                s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
                s.setSoTimeout(SILENCE_TIMEOUT_MS);
                greeted = converse(s);
                problem = "The PC closed the connection";
            } catch (IOException | RuntimeException e) {
                greeted = link == Link.CONNECTED;
                problem = greeted ? "Connection lost" : "No answer from " + host;
            } finally {
                closeQuietly(s);
            }
            synchronized (lock) {
                if (!isCurrent()) {
                    return;
                }
                queue.clear();
                strokeOpen = false;
                state = detail = "";
                roundTripMs = -1;
                canMove = canZoom = canPan = panOpen = false;
                if (link == Link.REFUSED) {
                    thread = null;
                } else {
                    link = Link.CONNECTING;
                    error = problem;
                }
            }
            listener.onBridgeChanged();
            if (link == Link.REFUSED) {
                return;
            }
            failures = greeted ? 0 : failures + 1;
            try {
                Thread.sleep(Math.min(3000, 500 + 500 * failures));
            } catch (InterruptedException stopped) {
                return;
            }
        }
    }

    /** Returns true if the PC accepted us and later closed the connection. */
    private boolean converse(final Socket s) throws IOException {
        OutputStream out = s.getOutputStream();
        String hello;
        synchronized (lock) {
            toldWidth = width;
            toldHeight = height;
            hello = Protocol.hello(device, width, height, name);
        }
        write(out, hello + "\n");
        final BufferedReader in = new BufferedReader(
                new InputStreamReader(s.getInputStream(), "US-ASCII"), 1024);
        String[] reply = nextLine(in);
        if (reply == null) {
            return false;
        }
        if (reply[0].equals("REFUSE")) {
            synchronized (lock) {
                if (isCurrent()) {
                    link = Link.REFUSED;
                    error = reply.length > 1 ? Protocol.decode(reply[1]) : "Refused";
                }
            }
            return false;
        }
        if (!reply[0].equals("WELCOME")) {
            throw new IOException("unexpected reply");
        }
        synchronized (lock) {
            if (!isCurrent()) {
                return false;
            }
            queue.clear();
            strokeOpen = false;
            pcName = reply.length > 2 ? Protocol.decode(reply[2]) : "PC";
            error = "";
            link = Link.CONNECTED;
        }
        listener.onBridgeChanged();
        final AtomicBoolean lost = new AtomicBoolean();     // rather than closed by the PC
        Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    readReplies(in, s);
                } catch (IOException | RuntimeException e) {
                    lost.set(true);
                } finally {
                    closeQuietly(s);
                    synchronized (lock) {
                        lock.notifyAll();
                    }
                }
            }
        }, "bridge-reader");
        reader.setDaemon(true);
        reader.start();
        try {
            sendLoop(s, out);
        } finally {
            if (pictures != null) {
                pictures.stop();
            }
        }
        if (lost.get()) {
            throw new IOException("connection lost");
        }
        return true;
    }

    private void sendLoop(Socket s, OutputStream out) throws IOException {
        StringBuilder text = new StringBuilder(4096);
        long seq = 0, stroke = 0, started = 0, ended = 0;
        long first = now(), nextPing = first;
        startedAt = first;
        while (true) {
            text.setLength(0);
            boolean last;
            synchronized (lock) {
                while (queue.isEmpty() && !goodbye && isCurrent() && !s.isClosed()) {
                    long wait = nextPing - now();
                    if (wait <= 0) {
                        break;
                    }
                    try {
                        lock.wait(wait);
                    } catch (InterruptedException stopping) {
                        break;      // stop() has set goodbye
                    }
                }
                if (s.isClosed()) {
                    return;
                }
                last = goodbye || !isCurrent();
                Item item;
                while ((item = queue.poll()) != null) {
                    if (item.kind == 'D') {
                        stroke++;
                        started++;
                    } else if (item.kind == 'U' || item.kind == 'C') {
                        ended++;
                    }
                    Protocol.appendTouch(text, item.kind, ++seq, stroke,
                            Math.max(0, item.ms - first), item.x, item.y, item.pressure);
                }
            }
            if (last) {
                write(out, text.append("BYE\n").toString());
                return;
            }
            if (now() >= nextPing) {
                text.append("P ").append(++seq).append(' ').append(now() - first).append(' ')
                        .append(started).append(' ').append(ended).append('\n');
                pingSentAt = now();
                pingSeq = seq;
                nextPing = now() + Protocol.HEARTBEAT_MS;
            }
            if (text.length() > 0) {
                write(out, text.toString());
            }
        }
    }

    private void readReplies(BufferedReader in, Socket s) throws IOException {
        String[] reply;
        while ((reply = nextLine(in)) != null) {
            if (reply[0].equals("A") && reply.length > 1) {
                if (reply[1].equals(String.valueOf(pingSeq))) {
                    roundTripMs = (int) (now() - pingSentAt);
                }
                continue;           // twice a second: not worth a redraw
            }
            if (reply[0].equals("STATE") && reply.length > 2) {
                state = reply[1];
                detail = Protocol.decode(reply[2]);
            } else if (reply[0].equals("CAN") && reply.length > 1) {
                synchronized (lock) {
                    canMove = true;
                    canZoom = Arrays.asList(reply).contains("zoom");
                    canPan = Arrays.asList(reply).contains("pan");
                    showWindow(window);
                }
                if (pictures != null) {
                    pictures.start(s.getInetAddress(), s.getPort(), reply[1]);
                }
            } else if (reply[0].equals("AREA") && reply.length > 4) {
                float[] a = new float[4];
                for (int i = 0; i < 4; i++) {
                    a[i] = Float.parseFloat(reply[i + 1]);
                }
                area = a;
            }
            listener.onBridgeChanged();
        }
    }

    private static String[] nextLine(BufferedReader in) throws IOException {
        String line = in.readLine();
        return line == null ? null : line.split(" ");
    }

    private static void write(OutputStream out, String text) throws IOException {
        out.write(text.getBytes("US-ASCII"));   // one call, so one packet when it fits
        out.flush();
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // Nothing useful can be done.
        }
    }

    /** Same clock as MotionEvent times on Android (uptime). */
    private static long now() {
        return System.nanoTime() / 1000000L;
    }
}
