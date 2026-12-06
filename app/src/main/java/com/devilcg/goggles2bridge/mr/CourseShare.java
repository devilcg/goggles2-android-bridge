// SPDX-License-Identifier: GPL-3.0-or-later
// Sends a course file to the phones nearby over Wi-Fi (UDP broadcast on port 47475): the JSON is cut into small
// pieces that are sent round and round for a while, so a phone that starts listening late or drops a piece still gets
// all of it. A receiver puts the pieces together and checks them (CRC-32) before it offers the course. Plain Java.
package com.devilcg.goggles2bridge.mr;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;

public final class CourseShare {
    public static final int PORT = 47475;
    static final int MAGIC = 0x41524331;          // "ARC1"
    static final int PIECE = 900;                 // bytes of JSON per packet (fits one Wi-Fi frame)

    /** A complete course heard from another phone. */
    public static final class Offer {
        public final String name, title, from, json;
        public final long crc;
        Offer(String name, String title, String from, String json, long crc) {
            this.name = name; this.title = title; this.from = from; this.json = json; this.crc = crc;
        }
    }

    public interface Listener { void offer(Offer o); }

    static long crc(byte[] b) {
        CRC32 c = new CRC32();
        c.update(b);
        return c.getValue();
    }

    /** The packets of one course. */
    public static List<byte[]> packets(String name, String title, String from, String json) {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        byte[] n = cut(name, 60), t = cut(title, 80), f = cut(from, 40);
        long crc = crc(body);
        int total = (body.length + PIECE - 1) / PIECE;
        List<byte[]> out = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            int off = i * PIECE, len = Math.min(PIECE, body.length - off);
            ByteBuffer b = ByteBuffer.allocate(24 + n.length + t.length + f.length + len);
            b.putInt(MAGIC).putInt((int) crc).putShort((short) i).putShort((short) total).putInt(body.length);
            b.put((byte) n.length).put(n).put((byte) t.length).put(t).put((byte) f.length).put(f);
            b.putShort((short) len).put(body, off, len);
            out.add(java.util.Arrays.copyOf(b.array(), b.position()));
        }
        return out;
    }

    private static byte[] cut(String s, int max) {
        byte[] b = (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
        return b.length <= max ? b : java.util.Arrays.copyOf(b, max);
    }

    /** Puts pieces together; each course is offered once. */
    public static final class Assembler {
        private final Map<Integer, byte[][]> parts = new HashMap<>();
        private final Set<Integer> done = new HashSet<>();

        /** A packet; the course when this piece completes it (and the check passes), else null. */
        public synchronized Offer add(byte[] data, int len) {
            try {
                ByteBuffer b = ByteBuffer.wrap(data, 0, len);
                if (b.getInt() != MAGIC) return null;
                int crc = b.getInt();
                int idx = b.getShort(), total = b.getShort(), size = b.getInt();
                if (done.contains(crc) || total <= 0 || total > 200 || idx < 0 || idx >= total || size > total * PIECE) return null;
                String name = str(b), title = str(b), from = str(b);
                int plen = b.getShort();
                byte[] piece = new byte[plen];
                b.get(piece);
                byte[][] p = parts.computeIfAbsent(crc, k -> new byte[total + 1][]);
                if (p.length != total + 1) return null;
                p[idx] = piece;
                for (int i = 0; i < total; i++) if (p[i] == null) return null;
                ByteBuffer all = ByteBuffer.allocate(size);
                for (int i = 0; i < total; i++) all.put(p[i]);
                byte[] body = all.array();
                parts.remove(crc);
                if ((int) crc(body) != crc) return null;          // a damaged piece: wait for the next round
                done.add(crc);
                return new Offer(name, title, from, new String(body, StandardCharsets.UTF_8), crc & 0xFFFFFFFFL);
            } catch (RuntimeException e) {
                return null;
            }
        }

        private static String str(ByteBuffer b) {
            byte[] s = new byte[b.get() & 0xFF];
            b.get(s);
            return new String(s, StandardCharsets.UTF_8);
        }
    }

    // ---------------------------------------------------------------- network

    private DatagramSocket socket;
    private volatile boolean running;
    private Thread thread;

    /** Sends the course round and round for {@code seconds}; {@code done} runs at the end (or after stop()). */
    public boolean send(List<byte[]> packets, double seconds, Runnable done) {
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
        } catch (Exception e) {
            return false;
        }
        running = true;
        thread = new Thread(() -> {
            long end = System.currentTimeMillis() + (long) (seconds * 1000);
            try {
                List<InetAddress> to = broadcasts();
                while (running && System.currentTimeMillis() < end) {
                    for (byte[] p : packets) {
                        for (InetAddress a : to) socket.send(new DatagramPacket(p, p.length, a, PORT));
                        Thread.sleep(15);
                    }
                    Thread.sleep(150);
                }
            } catch (Exception ignored) {
                // stopped or the network went away
            } finally {
                running = false;
                socket.close();
                if (done != null) done.run();
            }
        }, "course-send");
        thread.start();
        return true;
    }

    /** Listens for courses until stop(). */
    public boolean receive(Listener l) {
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.bind(new java.net.InetSocketAddress(PORT));
            socket.setSoTimeout(300);
        } catch (Exception e) {
            if (socket != null) socket.close();
            return false;
        }
        running = true;
        final Assembler asm = new Assembler();
        thread = new Thread(() -> {
            byte[] buf = new byte[2048];
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            while (running) {
                try {
                    socket.receive(p);
                    Offer o = asm.add(p.getData(), p.getLength());
                    if (o != null) l.offer(o);
                } catch (SocketTimeoutException ignored) {
                    // keep listening
                } catch (Exception e) {
                    if (!running) break;
                }
            }
            socket.close();
        }, "course-receive");
        thread.start();
        return true;
    }

    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
    }

    static List<InetAddress> broadcasts() throws java.io.IOException {
        List<InetAddress> l = new ArrayList<>();
        for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!n.isUp() || n.isLoopback()) continue;
            for (InterfaceAddress a : n.getInterfaceAddresses()) if (a.getBroadcast() != null) l.add(a.getBroadcast());
        }
        if (l.isEmpty()) l.add(InetAddress.getByName("255.255.255.255"));
        return l;
    }
}
