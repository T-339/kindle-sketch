package com.terry.sketchpad.net;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Receives the live picture of the PC, on a connection and thread of its own so
 * that a large picture never delays a stroke. See "The picture" in docs/PROTOCOL.md.
 */
final class PictureClient {
    private static final int FRESH = 1, NOTHING = 2;
    private static final int MAX_SIDE = 4096;

    private final PictureSink sink;
    private final Object lock = new Object();
    private Thread thread;
    private Socket socket;

    PictureClient(PictureSink sink) {
        this.sink = sink;
    }

    void start(final InetAddress host, final int port, final String token) {
        stop();
        synchronized (lock) {
            thread = new Thread(new Runnable() {
                @Override public void run() {
                    keepReceiving(host, port, token);
                }
            }, "picture");
            thread.setDaemon(true);
            thread.start();
        }
    }

    void stop() {
        synchronized (lock) {
            if (thread != null) {
                thread.interrupt();
                thread = null;
                close(socket);
            }
        }
    }

    private boolean isCurrent() {
        synchronized (lock) {
            return thread == Thread.currentThread();
        }
    }

    private void keepReceiving(InetAddress host, int port, String token) {
        while (true) {
            Socket s = new Socket();
            synchronized (lock) {
                if (!isCurrent()) {
                    return;
                }
                socket = s;
            }
            try {
                s.setTcpNoDelay(true);
                s.connect(new InetSocketAddress(host, port), 4000);
                s.getOutputStream().write(("PICTURE 1 " + token + "\n").getBytes("US-ASCII"));
                receive(s);
            } catch (IOException | RuntimeException lost) {
                // The strokes have their own connection, so just try again.
            } finally {
                close(s);
            }
            if (!isCurrent()) {
                return;
            }
            sink.noPicture();
            try {
                Thread.sleep(1000);
            } catch (InterruptedException stopped) {
                return;
            }
        }
    }

    private void receive(Socket s) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream(), 65536));
        OutputStream out = s.getOutputStream();
        Inflater inflater = new Inflater();
        byte[] packed = new byte[65536], pixels = new byte[65536];
        int width = 0, height = 0;
        try {
            while (isCurrent()) {
                int kind = in.readUnsignedByte();
                int number = in.readInt();
                int w = in.readUnsignedShort(), h = in.readUnsignedShort();
                float[] part = {in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat()};
                int cursorX = in.readShort(), cursorY = in.readShort();
                long ms = in.readLong();
                int pieces = in.readUnsignedShort();
                if (kind == NOTHING) {
                    sink.noPicture();
                } else {
                    if (kind == FRESH) {
                        check(w > 0 && h > 0 && w <= MAX_SIDE && h <= MAX_SIDE);
                        width = w;
                        height = h;
                        sink.newPicture(w, h);
                    }
                    check(w == width && h == height);
                }
                for (int i = 0; i < pieces; i++) {
                    int x = in.readUnsignedShort(), y = in.readUnsignedShort();
                    int pw = in.readUnsignedShort(), ph = in.readUnsignedShort();
                    int size = in.readInt(), full = pw * ph * 2;
                    check(pw > 0 && ph > 0 && x + pw <= width && y + ph <= height
                            && size > 0 && size <= full + 1024);
                    packed = size > packed.length ? new byte[size] : packed;
                    pixels = full > pixels.length ? new byte[full] : pixels;
                    in.readFully(packed, 0, size);
                    inflater.reset();
                    inflater.setInput(packed, 0, size);
                    check(inflater.inflate(pixels, 0, full) == full);
                    sink.piece(x, y, pw, ph, pixels);
                }
                if (kind != NOTHING) {
                    sink.pictureDone(part, cursorX, cursorY, ms);
                }
                // Answering only now keeps the PC from sending faster than we can show.
                out.write((number + "\n").getBytes("US-ASCII"));
            }
        } catch (DataFormatException damaged) {
            throw new IOException("damaged picture");
        } finally {
            inflater.end();
        }
    }

    private static void check(boolean good) throws IOException {
        if (!good) {
            throw new IOException("damaged picture");
        }
    }

    private static void close(Socket s) {
        try {
            if (s != null) {
                s.close();
            }
        } catch (IOException ignored) {
            // Nothing useful can be done.
        }
    }
}
