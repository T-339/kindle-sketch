package com.terry.sketchpad.net;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.List;

/** Finds the PC on the local network. */
public final class Discovery {
    public static final class Found {
        public final String address;
        public final int port;
        public final String name;

        Found(String address, int port, String name) {
            this.address = address;
            this.port = port;
            this.name = name;
        }
    }

    private Discovery() {
    }

    /** Asks up to four times over about two seconds. Returns null if nobody answers. */
    public static Found find(List<InetAddress> targets, int udpPort) throws IOException {
        byte[] question = "ASDB? 1\n".getBytes("US-ASCII");
        DatagramSocket socket = new DatagramSocket();
        try {
            socket.setBroadcast(true);
            socket.setSoTimeout(500);
            for (int attempt = 0; attempt < 4; attempt++) {
                for (InetAddress target : targets) {
                    try {
                        socket.send(new DatagramPacket(question, question.length, target, udpPort));
                    } catch (IOException unreachable) {
                        // Another address may still work.
                    }
                }
                try {
                    DatagramPacket answer = new DatagramPacket(new byte[256], 256);
                    socket.receive(answer);
                    Found found = parse(new String(answer.getData(), 0, answer.getLength(), "US-ASCII"),
                            answer.getAddress().getHostAddress());
                    if (found != null) {
                        return found;
                    }
                } catch (SocketTimeoutException nobodyYet) {
                    // Ask again.
                }
            }
            return null;
        } finally {
            socket.close();
        }
    }

    static Found parse(String text, String address) {
        String[] parts = text.trim().split(" ");
        if (parts.length != 4 || !parts[0].equals("ASDB!") || !parts[1].equals("1")) {
            return null;
        }
        try {
            int port = Integer.parseInt(parts[2]);
            return port > 0 && port < 65536
                    ? new Found(address, port, Protocol.decode(parts[3])) : null;
        } catch (NumberFormatException damaged) {
            return null;
        }
    }
}
