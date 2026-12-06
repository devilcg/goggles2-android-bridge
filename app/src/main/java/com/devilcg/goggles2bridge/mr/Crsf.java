// SPDX-License-Identifier: GPL-3.0-or-later
// CRSF telemetry (ExpressLRS, TBS Crossfire) as an EdgeTX radio passes it on over USB ("Telemetry Mirror"): frames of
// [address][length][type][payload][crc8 DVB-S2]. We read what a pilot's drone sends anyway: the attitude (Betaflight:
// pitch, roll, yaw in 1/10000 rad), the battery, and the link statistics. Plain Java, unit-tested.
package com.devilcg.goggles2bridge.mr;

public final class Crsf {
    public static final int ATTITUDE = 0x1E, BATTERY = 0x08, LINK_STATS = 0x14, FLIGHT_MODE = 0x21;

    /** What came in. Values are as sent; NaN / -1 until a frame of that kind arrived. */
    public static final class State {
        public double pitch = Double.NaN, roll = Double.NaN, yaw = Double.NaN;   // radians
        public double attitudeT = -1;                                             // seconds, our clock
        public int attitudeFrames;
        public double voltage = Double.NaN, current = Double.NaN;                // volts, amps
        public int remaining = -1, linkQuality = -1, rssiDbm = 0;
        public String flightMode = "";
        public double lastFrameT = -1;
    }

    public interface Listener { void attitude(double pitch, double roll, double yaw, double t); }

    private final byte[] buf = new byte[64];
    private int n, want;
    public final State state = new State();
    private final Listener listener;
    public int badCrc;

    public Crsf(Listener l) { this.listener = l; }

    /** Feed bytes as they come; frames are decoded as soon as they are complete. */
    public synchronized void feed(byte[] b, int off, int len, double t) {
        for (int i = off; i < off + len; i++) {
            int v = b[i] & 0xFF;
            if (n == 0) {                                 // address: radio, module, flight controller, broadcast
                if (address(v)) buf[n++] = (byte) v;
                continue;
            }
            if (n == 1) {
                if (v < 2 || v > 62) {                    // not a length: resync (this byte may start the next frame)
                    n = 0;
                    if (address(v)) buf[n++] = (byte) v;
                    continue;
                }
                want = v + 2;
                buf[n++] = (byte) v;
                continue;
            }
            buf[n++] = (byte) v;
            if (n == want) {
                frame(t);
                n = 0;
            }
        }
    }

    private void frame(double t) {
        int len = buf[1] & 0xFF;                          // type + payload + crc
        int crc = 0;
        for (int i = 2; i < 2 + len - 1; i++) crc = crc8(crc, buf[i] & 0xFF);
        if (crc != (buf[1 + len] & 0xFF)) { badCrc++; return; }
        int type = buf[2] & 0xFF, p = 3;
        state.lastFrameT = t;
        switch (type) {
            case ATTITUDE:
                if (len < 1 + 6 + 1) return;
                state.pitch = s16(p) / 10000.0;
                state.roll = s16(p + 2) / 10000.0;
                state.yaw = s16(p + 4) / 10000.0;
                state.attitudeT = t;
                state.attitudeFrames++;
                if (listener != null) listener.attitude(state.pitch, state.roll, state.yaw, t);
                break;
            case BATTERY:
                if (len < 1 + 8 + 1) return;
                state.voltage = u16(p) / 10.0;
                state.current = u16(p + 2) / 10.0;
                state.remaining = buf[p + 7] & 0xFF;
                break;
            case LINK_STATS:
                if (len < 1 + 10 + 1) return;
                state.rssiDbm = -(buf[p] & 0xFF);
                state.linkQuality = buf[p + 2] & 0xFF;
                break;
            case FLIGHT_MODE: {
                StringBuilder sb = new StringBuilder();
                for (int i = p; i < 2 + len - 1 && buf[i] != 0; i++) sb.append((char) (buf[i] & 0xFF));
                state.flightMode = sb.toString();
                break;
            }
            default:
                break;
        }
    }

    private static boolean address(int v) { return v == 0xEA || v == 0xEE || v == 0xC8 || v == 0x00 || v == 0xEC; }

    private int s16(int i) { return (short) (((buf[i] & 0xFF) << 8) | (buf[i + 1] & 0xFF)); }
    private int u16(int i) { return ((buf[i] & 0xFF) << 8) | (buf[i + 1] & 0xFF); }

    static int crc8(int crc, int b) {
        crc ^= b;
        for (int i = 0; i < 8; i++) crc = (crc & 0x80) != 0 ? ((crc << 1) ^ 0xD5) & 0xFF : (crc << 1) & 0xFF;
        return crc;
    }

    /** A complete frame (for tests and tools): address, type, payload -> bytes with length and CRC. */
    static byte[] encode(int address, int type, byte[] payload) {
        byte[] f = new byte[payload.length + 4];
        f[0] = (byte) address;
        f[1] = (byte) (payload.length + 2);
        f[2] = (byte) type;
        System.arraycopy(payload, 0, f, 3, payload.length);
        int crc = 0;
        for (int i = 2; i < f.length - 1; i++) crc = crc8(crc, f[i] & 0xFF);
        f[f.length - 1] = (byte) crc;
        return f;
    }
}
