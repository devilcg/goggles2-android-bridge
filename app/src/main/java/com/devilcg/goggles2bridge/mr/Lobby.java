// SPDX-License-Identifier: GPL-3.0-or-later
// Pilots racing together on one Wi-Fi: every phone sends its state ~10 times a second (UDP broadcast, see NetLink)
// and hears the others. The same course (by name) and the same number of laps make competitors: their drones are
// drawn in each other's goggles, the standings are worked out the same on every phone, and a race starts on all of
// them at once (the lowest pilot id sends the time of GO once every competitor holds at the start). Pure Java.
package com.devilcg.goggles2bridge.mr;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class Lobby {
    static final int MAGIC = 0x41524D31;          // "ARM1"
    static final byte STATE = 1, START = 2;
    static final double TIMEOUT_S = 3, START_LEAD_S = 1.5, START_EVERY_S = 6;
    public static final int[] COLOURS = {0xFFFF7A00, 0xFFFF3D5A, 0xFF2EE59D, 0xFF3C8CFF, 0xFFFFD166, 0xFFFF5CE1, 0xFF00E5FF, 0xFFB06CFF};

    /** One pilot as last heard (or this phone). */
    public static final class Pilot {
        public int id, colour;
        public String name = "", course = "";
        public int raceLaps, phase, lap, progress;   // progress: gates passed in this race (start included)
        public float raceTime, progT, total = Float.NaN, best = Float.NaN;   // seconds
        public final float[] pos = new float[3];
        public boolean tracking, ready;
        public int channel;                          // analog VTX channel (Vtx code), 0 = not said
        public double heard;                         // local time of the last packet
        public double posT;

        public boolean finished() { return phase == Game.Phase.FINISHED.ordinal() && !Float.isNaN(total); }
        public boolean racing() { return phase == Game.Phase.RACING.ordinal() || finished(); }
    }

    public final Pilot me = new Pilot();
    private final Map<Integer, Pilot> others = new HashMap<>();
    private double lastStartSent = -1e9;
    private long startWallMs;                         // last START heard or sent
    private double startHeardAt = -1e9;

    public Lobby(int id, String name, String course, int raceLaps) {
        me.id = id;
        me.name = name.length() > 16 ? name.substring(0, 16) : name;
        me.course = course;
        me.raceLaps = raceLaps;
        me.colour = 0;
    }

    /** A pilot's colour: this phone orange, the others by id. */
    static int colourFor(int id) { return 1 + Math.floorMod(id * 0x9E3779B1, COLOURS.length - 1); }

    /** This phone's state from the game, before sending. */
    public synchronized void fill(Game.Snapshot s, Game.Progress p) {
        me.phase = s.phase.ordinal();
        me.lap = s.lap;
        me.raceTime = (float) s.raceTime;
        me.best = (float) s.best;
        me.total = s.phase == Game.Phase.FINISHED ? (float) s.raceTime : Float.NaN;
        me.progress = p.gates;
        me.progT = (float) p.time;
        me.ready = p.ready;
        me.tracking = s.pose != null;
        if (s.pose != null) {
            double[] c = s.pose.position();
            for (int k = 0; k < 3; k++) me.pos[k] = (float) c[k];
        }
    }

    // ---------------------------------------------------------------- packets

    public synchronized byte[] state(int seq) {
        byte[] name = me.name.getBytes(StandardCharsets.UTF_8), course = me.course.getBytes(StandardCharsets.UTF_8);
        ByteBuffer b = ByteBuffer.allocate(80 + name.length + course.length);
        b.putInt(MAGIC).put(STATE).putInt(me.id).putInt(seq);
        b.put((byte) name.length).put(name).put((byte) course.length).put(course);
        b.put((byte) me.raceLaps).put((byte) me.phase).put((byte) me.lap).putShort((short) me.progress);
        b.putFloat(me.raceTime).putFloat(me.progT).putFloat(me.total).putFloat(me.best);
        b.putFloat(me.pos[0]).putFloat(me.pos[1]).putFloat(me.pos[2]);
        b.put((byte) ((me.tracking ? 1 : 0) | (me.ready ? 2 : 0)));
        b.put((byte) me.channel);
        return java.util.Arrays.copyOf(b.array(), b.position());
    }

    static byte[] start(int id, String course, int raceLaps, long goWallMs) {
        byte[] c = course.getBytes(StandardCharsets.UTF_8);
        ByteBuffer b = ByteBuffer.allocate(32 + c.length);
        b.putInt(MAGIC).put(START).putInt(id).put((byte) c.length).put(c).put((byte) raceLaps).putLong(goWallMs);
        return java.util.Arrays.copyOf(b.array(), b.position());
    }

    /** A packet heard at local time {@code now}; returns the wall-clock time of GO (ms) when it is a START for this
     *  race, else 0. */
    public synchronized long receive(byte[] data, int len, double now) {
        try {
            ByteBuffer b = ByteBuffer.wrap(data, 0, len);
            if (b.getInt() != MAGIC) return 0;
            byte type = b.get();
            int id = b.getInt();
            if (id == me.id) return 0;
            if (type == START) {
                String course = str(b);
                int laps = b.get();
                long go = b.getLong();
                if (!course.equals(me.course) || laps != me.raceLaps) return 0;
                startWallMs = go;
                startHeardAt = now;
                return go;
            }
            if (type != STATE) return 0;
            b.getInt();                                       // seq
            Pilot p = others.get(id);
            if (p == null) { p = new Pilot(); p.id = id; p.colour = colourFor(id); others.put(id, p); }
            p.name = str(b);
            p.course = str(b);
            p.raceLaps = b.get();
            p.phase = b.get();
            p.lap = b.get();
            p.progress = b.getShort();
            p.raceTime = b.getFloat();
            p.progT = b.getFloat();
            p.total = b.getFloat();
            p.best = b.getFloat();
            for (int k = 0; k < 3; k++) p.pos[k] = b.getFloat();
            int f = b.get();
            p.tracking = (f & 1) != 0;
            p.ready = (f & 2) != 0;
            p.channel = b.hasRemaining() ? b.get() : 0;          // older phones do not send it
            p.heard = now;
            if (p.tracking) p.posT = now;
            return 0;
        } catch (RuntimeException e) {                        // short or damaged packet
            return 0;
        }
    }

    private static String str(ByteBuffer b) {
        int n = b.get() & 0xFF;
        byte[] s = new byte[n];
        b.get(s);
        return new String(s, StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- who is here

    /** Pilots heard in the last 3 s. */
    public synchronized List<Pilot> heard(double now) {
        List<Pilot> l = new ArrayList<>();
        for (Pilot p : others.values()) if (now - p.heard < TIMEOUT_S) l.add(p);
        l.sort((a, b) -> Integer.compare(a.id, b.id));
        return l;
    }

    /** Pilots on the same course with the same race (or both practising). */
    public synchronized List<Pilot> rivals(double now) {
        List<Pilot> l = new ArrayList<>();
        for (Pilot p : heard(now)) if (p.course.equals(me.course) && p.raceLaps == me.raceLaps) l.add(p);
        return l;
    }

    /** Race with rivals: this phone waits for the shared start instead of counting down on its own. */
    public synchronized boolean holdStart(double now) { return me.raceLaps > 0 && !rivals(now).isEmpty(); }

    /** How many of the pilots in this race (this phone included) hold at the start. */
    public synchronized int[] readyCount(double now) {
        List<Pilot> r = rivals(now);
        int n = me.ready ? 1 : 0;
        for (Pilot p : r) if (p.ready) n++;
        return new int[]{n, r.size() + 1};
    }

    /** The START packet to send now, or null: sent by the lowest id once everyone holds at the start. */
    public synchronized byte[] maybeStart(double now, long wallMs) {
        if (!holdStart(now) || !me.ready || now - lastStartSent < START_EVERY_S || now - startHeardAt < START_EVERY_S) return null;
        List<Pilot> r = rivals(now);
        for (Pilot p : r) if (!p.ready || p.id < me.id) return null;
        lastStartSent = now;
        startWallMs = wallMs + (long) ((Game.COUNTDOWN_S + START_LEAD_S) * 1000);
        return start(me.id, me.course, me.raceLaps, startWallMs);
    }

    public synchronized long startWallMs() { return startWallMs; }

    // ---------------------------------------------------------------- video channels

    /** Everyone heard (this phone first) with the channel each should fly on: a plan the same on every phone. */
    public synchronized List<Pilot> channelPlan(double now, int[] out) {
        List<Pilot> all = new ArrayList<>();
        all.add(me);
        all.addAll(heard(now));
        int[] ids = new int[all.size()], cur = new int[all.size()];
        for (int i = 0; i < ids.length; i++) { ids[i] = all.get(i).id; cur[i] = all.get(i).channel; }
        int[] plan = Vtx.plan(ids, cur);
        System.arraycopy(plan, 0, out, 0, Math.min(out.length, plan.length));
        return all;
    }

    /** Pilots heard on a channel that spoils this phone's (same or within 25 MHz). */
    public synchronized List<Pilot> clashes(double now) {
        List<Pilot> l = new ArrayList<>();
        for (Pilot p : heard(now)) if (Vtx.clash(p.channel, me.channel)) l.add(p);
        return l;
    }

    // ---------------------------------------------------------------- standings

    /** This race's order: finished pilots by total time, then the most gates, then who got there first. */
    public synchronized List<Pilot> standings(double now) {
        List<Pilot> l = new ArrayList<>(rivals(now));
        l.add(me);
        Collections.sort(l, (a, b) -> {
            if (a.finished() != b.finished()) return a.finished() ? -1 : 1;
            if (a.finished()) return Float.compare(a.total, b.total);
            if (a.progress != b.progress) return Integer.compare(b.progress, a.progress);
            return Float.compare(a.progT, b.progT);
        });
        return l;
    }

    /** 1-based place of this phone, 0 when racing alone. */
    public synchronized int place(double now) {
        if (rivals(now).isEmpty()) return 0;
        return standings(now).indexOf(me) + 1;
    }
}
