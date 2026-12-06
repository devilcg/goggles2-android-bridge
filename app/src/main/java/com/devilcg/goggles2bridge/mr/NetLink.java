// SPDX-License-Identifier: GPL-3.0-or-later
// The Wi-Fi side of racing together: UDP broadcast on port 47474 (every phone on the same network, or on one phone's
// hotspot). Sends this phone's state 10 times a second and hands every packet heard to the Lobby.
package com.devilcg.goggles2bridge.mr;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class NetLink {
    public static final int PORT = 47474;

    /** Hands the START time of a shared race (wall clock ms). */
    public interface StartListener { void start(long goWallMs); }

    private final Lobby lobby;
    private final StartListener onStart;
    private DatagramSocket socket;
    private volatile boolean running;
    private Thread rx, tx;
    private final java.util.function.Supplier<Boolean> fill;   // refreshes lobby.me; false while nothing to send
    public volatile int sent, received;

    public NetLink(Lobby lobby, java.util.function.Supplier<Boolean> fill, StartListener onStart) {
        this.lobby = lobby;
        this.fill = fill;
        this.onStart = onStart;
    }

    public boolean start() {
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.bind(new java.net.InetSocketAddress(PORT));
            socket.setSoTimeout(300);
        } catch (Exception e) {
            if (socket != null) socket.close();
            socket = null;
            return false;
        }
        running = true;
        rx = new Thread(() -> {
            byte[] buf = new byte[512];
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            while (running) {
                try {
                    socket.receive(p);
                    received++;
                    long go = lobby.receive(p.getData(), p.getLength(), MrSession.now());
                    if (go != 0 && onStart != null) onStart.start(go);
                } catch (SocketTimeoutException ignored) {
                    // keep listening
                } catch (Exception e) {
                    if (!running) break;
                }
            }
        }, "mr-net-rx");
        tx = new Thread(() -> {
            int seq = 0;
            while (running) {
                try {
                    if (fill.get()) send(lobby.state(seq++));
                    byte[] st = lobby.maybeStart(MrSession.now(), System.currentTimeMillis());
                    if (st != null) {
                        for (int i = 0; i < 3; i++) send(st);           // say it a few times: UDP may drop one
                        if (onStart != null) onStart.start(lobby.startWallMs());
                    }
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    break;
                } catch (Exception ignored) {
                    // a send failed (no network for a moment)
                }
            }
        }, "mr-net-tx");
        rx.start();
        tx.start();
        return true;
    }

    private void send(byte[] data) throws java.io.IOException {
        for (InetAddress a : broadcasts()) {
            socket.send(new DatagramPacket(data, data.length, a, PORT));
            sent++;
        }
    }

    private List<InetAddress> cached;
    private long cachedAt;

    /** The broadcast address of every network this phone is on (Wi-Fi, hotspot), else 255.255.255.255. */
    private List<InetAddress> broadcasts() throws java.io.IOException {
        long t = System.currentTimeMillis();
        if (cached != null && t - cachedAt < 5000) return cached;
        List<InetAddress> l = new ArrayList<>();
        for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!n.isUp() || n.isLoopback()) continue;
            for (InterfaceAddress a : n.getInterfaceAddresses()) if (a.getBroadcast() != null) l.add(a.getBroadcast());
        }
        if (l.isEmpty()) l.add(InetAddress.getByName("255.255.255.255"));
        cached = l;
        cachedAt = t;
        return l;
    }

    public void stop() {
        running = false;
        if (socket != null) socket.close();
        try {
            if (rx != null) rx.join(500);
            if (tx != null) { tx.interrupt(); tx.join(500); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        socket = null;
    }
}
