// SPDX-License-Identifier: GPL-3.0-or-later
// The lap game. Gate 0 is the start / finish: the first pass through it starts the clock, then the other gates in
// order, then gate 0 again ends the lap and starts the next one at once (no keyboard in the goggles). Pose from the
// markers is smoothed and kept 0.4 s when they are out of sight. Thread-safe: the tracker thread calls update(),
// the OpenGL thread takes snapshots, the screen calls restart().
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.List;

public final class Game {
    static final double POSE_HOLD_S = 0.4;       // keep the last pose this long when no marker is seen
    static final double TOAST_S = 2.5;

    public enum Status { TRACKING, HOLDING, LOST }

    /** What one picture needs: everything copied, safe to use on another thread. */
    public static final class Snapshot {
        public final Pose pose;                  // null: nothing to draw
        public final Status status;
        public final int[] seen;
        public final boolean[] passed;
        public final int next;                   // gate to fly next (0 = start / finish)
        public final boolean started;            // the clock runs
        public final int lap;                    // lap being flown (1, 2, ...), 0 before the start
        public final double lapTime, best, last, delta;   // seconds; NaN when not known
        public final int gatesDone;
        public final String toast;               // short message for 2.5 s, or null
        public final boolean toastGood;

        Snapshot(Pose pose, Status status, int[] seen, boolean[] passed, int next, boolean started, int lap, double lapTime,
                 double best, double last, double delta, int gatesDone, String toast, boolean toastGood) {
            this.pose = pose; this.status = status; this.seen = seen; this.passed = passed; this.next = next;
            this.started = started; this.lap = lap; this.lapTime = lapTime; this.best = best; this.last = last;
            this.delta = delta; this.gatesDone = gatesDone; this.toast = toast; this.toastGood = toastGood;
        }

        /** HUD lines for a plain text display (tests, logs). */
        public List<String> lines() {
            List<String> l = new ArrayList<>();
            l.add(status == Status.TRACKING ? "TRACKING " + seen.length : status == Status.HOLDING ? "HOLD" : "NO MARKER");
            l.add(started ? String.format(java.util.Locale.US, "LAP %d  GATE %d/%d  %.2f s", lap, gatesDone, passed.length, lapTime)
                    : "FLY THROUGH START");
            if (!Double.isNaN(best)) l.add(String.format(java.util.Locale.US, "BEST %.2f  LAST %.2f", best, last));
            if (toast != null) l.add(toast);
            return l;
        }
    }

    private final Course course;
    private Pose pose;
    private double poseT = -1e9;
    private Status status = Status.LOST;
    private int[] seen = new int[0];
    private boolean started;
    private int lap;
    private double lapStart;
    private final List<Double> laps = new ArrayList<>();
    private double best = Double.NaN, last = Double.NaN, delta = Double.NaN;
    private String toast;
    private boolean toastGood;
    private double toastT = -1e9;

    public Game(Course course, double now) {
        this.course = course;
    }

    public Course course() { return course; }

    /** One tracker result: {@code measured} is a fresh pose from the markers, or null (none seen / rejected). */
    public synchronized void update(Pose measured, int[] seenIds, double now) {
        seen = seenIds == null ? new int[0] : seenIds.clone();
        if (measured != null) {
            pose = pose == null || now - poseT > POSE_HOLD_S ? measured : pose.smoothTo(measured);
            poseT = now;
            status = Status.TRACKING;
            fly(pose.position(), now);
        } else if (pose != null && now - poseT < POSE_HOLD_S) {
            status = Status.HOLDING;
        } else {
            pose = null;
            status = Status.LOST;
        }
    }

    private void fly(double[] cam, double now) {
        List<Gate> g = course.gates;
        if (g.isEmpty()) return;
        int target = nextGate();
        if (!g.get(target).checkPass(cam)) return;
        if (!started) {
            started = true;
            lap = 1;
            lapStart = now;
            say("GO!", true, now);
        } else if (target == 0) {                // finish line: lap done, next lap starts here
            last = now - lapStart;
            delta = Double.isNaN(best) ? Double.NaN : last - best;
            boolean pb = Double.isNaN(best) || last < best;
            if (pb) best = last;
            laps.add(last);
            lap++;
            lapStart = now;
            say(pb ? "BEST LAP" : "LAP", pb, now);
            course.restart();
            g = course.gates;
            g.get(0).passed = true;
            return;
        }
        if (target == 0) g.get(0).passed = true;
    }

    public synchronized void restart(double now) {
        course.restart();
        laps.clear();
        started = false;
        lap = 0;
        best = last = delta = Double.NaN;
        say("RESTART", true, now);
    }

    public synchronized List<Double> laps() { return new ArrayList<>(laps); }

    private void say(String s, boolean good, double now) { toast = s; toastGood = good; toastT = now; }

    /** Gate to fly next: 0 before the start; then 1, 2, ...; then 0 (the finish). */
    private int nextGate() {
        List<Gate> g = course.gates;
        if (!started) return 0;
        for (int i = 1; i < g.size(); i++) if (!g.get(i).passed) return i;
        return 0;
    }

    public synchronized Snapshot snapshot(double now) {
        List<Gate> g = course.gates;
        boolean[] passed = new boolean[g.size()];
        int done = 0;
        for (int i = 0; i < passed.length; i++) if (passed[i] = g.get(i).passed) done++;
        return new Snapshot(status == Status.LOST ? null : pose, status, seen.clone(), passed, nextGate(), started, lap,
                started ? now - lapStart : 0, best, last, delta, done,
                toast != null && now - toastT < TOAST_S ? toast : null, toastGood);
    }
}
