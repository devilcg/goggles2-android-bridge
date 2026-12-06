// SPDX-License-Identifier: GPL-3.0-or-later
// A course's leaderboard, kept on the phone: the ten best laps, the ten best races per number of laps, and the ghost
// (the flight path of the best lap ever, replayed while flying). Plain text so it fits in the app's preferences.
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

public final class Records {
    public static final int KEEP = 10;
    static final int GHOST_MAX = 3000;          // samples (t, x, y, z): 5 min at 10 Hz

    public static final class Entry {
        public final double time;
        public final long when;                 // epoch ms
        Entry(double time, long when) { this.time = time; this.when = when; }
    }

    private final List<Entry> laps = new ArrayList<>();
    private final List<Entry> scores = new ArrayList<>();   // arcade time attack, highest first (time = score)
    private final Map<Integer, List<Entry>> races = new TreeMap<>();
    private float[] ghost = new float[0];        // t, x, y, z per sample; t from the start of the lap
    private double ghostTime = Double.NaN;
    private Runnable onChange;

    public void onChange(Runnable r) { onChange = r; }

    private void changed() { if (onChange != null) onChange.run(); }

    public synchronized List<Entry> laps() { return new ArrayList<>(laps); }

    public synchronized List<Entry> races(int lapCount) {
        List<Entry> l = races.get(lapCount);
        return l == null ? new ArrayList<>() : new ArrayList<>(l);
    }

    public synchronized int[] raceLapCounts() {
        int[] k = new int[races.size()];
        int i = 0;
        for (int n : races.keySet()) k[i++] = n;
        return k;
    }

    /** Best lap ever on this course, NaN when none. */
    public synchronized double bestLap() { return laps.isEmpty() ? Double.NaN : laps.get(0).time; }

    /** A lap flown: its place on the board (1 = course record), or 0 when not in the ten. */
    public int addLap(double t, long when) {
        int r;
        synchronized (this) { r = insert(laps, t, when); }
        if (r > 0) changed();
        return r;
    }

    /** A race finished: its place among races of that many laps, or 0. */
    public int addRace(int lapCount, double t, long when) {
        int r;
        synchronized (this) { r = insert(races.computeIfAbsent(lapCount, k -> new ArrayList<>()), t, when); }
        if (r > 0) changed();
        return r;
    }

    private static int insert(List<Entry> l, double t, long when) {
        if (!(t > 0) || Double.isInfinite(t)) return 0;
        int i = 0;
        while (i < l.size() && l.get(i).time <= t) i++;
        if (i >= KEEP) return 0;
        l.add(i, new Entry(t, when));
        while (l.size() > KEEP) l.remove(l.size() - 1);
        return i + 1;
    }

    /** An arcade run ended with {@code score}: its place among the ten best, or 0. */
    public int addScore(int score, long when) {
        int r = 0;
        synchronized (this) {
            if (score > 0) {
                int i = 0;
                while (i < scores.size() && scores.get(i).time >= score) i++;
                if (i < KEEP) {
                    scores.add(i, new Entry(score, when));
                    while (scores.size() > KEEP) scores.remove(scores.size() - 1);
                    r = i + 1;
                }
            }
        }
        if (r > 0) changed();
        return r;
    }

    public synchronized int bestScore() { return scores.isEmpty() ? 0 : (int) scores.get(0).time; }

    public synchronized List<Entry> scores() { return new ArrayList<>(scores); }

    public synchronized double ghostTime() { return ghostTime; }

    /** The path of a lap of {@code time} s; kept as the ghost when it is the fastest so far. */
    public boolean offerGhost(float[] trail, int n, double time) {
        synchronized (this) {
            if (n < 8 || !(time > 0) || (!Double.isNaN(ghostTime) && time >= ghostTime)) return false;
            int step = Math.max(1, (n / 4 + GHOST_MAX - 1) / GHOST_MAX);
            float[] g = new float[((n / 4 + step - 1) / step) * 4];
            for (int i = 0, o = 0; i < n / 4; i += step, o += 4) System.arraycopy(trail, i * 4, g, o, 4);
            ghost = g;
            ghostTime = time;
        }
        changed();
        return true;
    }

    /** Where the ghost is {@code t} s into the lap (x, y, z), or null past its finish / with no ghost. */
    public synchronized double[] ghostAt(double t) {
        int n = ghost.length / 4;
        if (n < 2 || t < 0 || t > ghostTime) return null;
        int lo = 0, hi = n - 1;
        if (t <= ghost[0]) return new double[]{ghost[1], ghost[2], ghost[3]};
        if (t >= ghost[hi * 4]) return new double[]{ghost[hi * 4 + 1], ghost[hi * 4 + 2], ghost[hi * 4 + 3]};
        while (hi - lo > 1) {
            int m = (lo + hi) >>> 1;
            if (ghost[m * 4] <= t) lo = m; else hi = m;
        }
        double t0 = ghost[lo * 4], t1 = ghost[hi * 4], k = t1 > t0 ? (t - t0) / (t1 - t0) : 0;
        double[] p = new double[3];
        for (int j = 0; j < 3; j++) p[j] = ghost[lo * 4 + 1 + j] + (ghost[hi * 4 + 1 + j] - ghost[lo * 4 + 1 + j]) * k;
        return p;
    }

    public synchronized void clear() {
        laps.clear();
        races.clear();
        scores.clear();
        ghost = new float[0];
        ghostTime = Double.NaN;
        changed();
    }

    // ---------------------------------------------------------------- text form
    // L 12.345@1733480000000,13.1@...
    // R3 40.2@...,41@...
    // G 12.345|t x y z,t x y z,...

    public synchronized String save() {
        StringBuilder b = new StringBuilder();
        b.append('L').append(' ');
        entries(b, laps);
        b.append('\n');
        for (Map.Entry<Integer, List<Entry>> e : races.entrySet()) {
            b.append('R').append(e.getKey()).append(' ');
            entries(b, e.getValue());
            b.append('\n');
        }
        if (!scores.isEmpty()) {
            b.append("S ");
            entries(b, scores);
            b.append('\n');
        }
        if (!Double.isNaN(ghostTime)) {
            b.append("G ").append(String.format(Locale.US, "%.3f", ghostTime)).append('|');
            for (int i = 0; i < ghost.length; i += 4) {
                if (i > 0) b.append(',');
                b.append(String.format(Locale.US, "%.2f %.3f %.3f %.3f", ghost[i], ghost[i + 1], ghost[i + 2], ghost[i + 3]));
            }
            b.append('\n');
        }
        return b.toString();
    }

    private static void entries(StringBuilder b, List<Entry> l) {
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) b.append(',');
            b.append(String.format(Locale.US, "%.3f@%d", l.get(i).time, l.get(i).when));
        }
    }

    /** Reads {@link #save()} text; anything it cannot read is left out. */
    public static Records load(String text) {
        Records r = new Records();
        if (text == null) return r;
        for (String line : text.split("\n")) {
            try {
                if (line.startsWith("L ")) parse(line.substring(2), r.laps);
                else if (line.startsWith("S ")) {
                    parse(line.substring(2), r.scores);
                    java.util.Collections.reverse(r.scores);
                }
                else if (line.startsWith("R")) {
                    int sp = line.indexOf(' ');
                    List<Entry> l = new ArrayList<>();
                    parse(line.substring(sp + 1), l);
                    if (!l.isEmpty()) r.races.put(Integer.parseInt(line.substring(1, sp)), l);
                } else if (line.startsWith("G ")) {
                    int bar = line.indexOf('|');
                    double gt = Double.parseDouble(line.substring(2, bar));
                    String[] s = line.substring(bar + 1).split(",");
                    float[] g = new float[s.length * 4];
                    for (int i = 0; i < s.length; i++) {
                        String[] q = s[i].trim().split(" ");
                        for (int j = 0; j < 4; j++) g[i * 4 + j] = Float.parseFloat(q[j]);
                    }
                    r.ghost = g;
                    r.ghostTime = gt;
                }
            } catch (RuntimeException ignored) {
                // a damaged line: skip it
            }
        }
        return r;
    }

    private static void parse(String s, List<Entry> l) {
        for (String e : s.split(",")) {
            int at = e.indexOf('@');
            if (at <= 0) continue;
            l.add(new Entry(Double.parseDouble(e.substring(0, at)), Long.parseLong(e.substring(at + 1).trim())));
        }
        l.sort((a, b) -> Double.compare(a.time, b.time));
        while (l.size() > KEEP) l.remove(l.size() - 1);
    }
}
