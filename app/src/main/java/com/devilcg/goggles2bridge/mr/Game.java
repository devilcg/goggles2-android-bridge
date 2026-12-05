// SPDX-License-Identifier: GPL-3.0-or-later
// The lap game (mr_gates.py Session, play mode): pose from the markers -> smoothed pose, next gate, gate passes,
// lap times, and the lines of the heads-up display. Laps run back to back: after the last gate the gates reset and
// the next lap starts at once (no keyboard in the goggles). Thread-safe: the tracker thread calls update(), the
// OpenGL thread takes snapshots, the screen calls restart().
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class Game {
    static final double POSE_HOLD_S = 0.4;       // keep the last pose this long when no marker is seen
    static final double MESSAGE_S = 2.5;

    public enum Status { TRACKING, HOLDING, LOST }

    /** What one picture needs: everything copied, safe to use on another thread. */
    public static final class Snapshot {
        public final Pose pose;                  // null: nothing to draw
        public final Status status;
        public final int[] seen;
        public final boolean[] passed;
        public final int next;                   // -1: none
        public final List<String> hud;

        Snapshot(Pose pose, Status status, int[] seen, boolean[] passed, int next, List<String> hud) {
            this.pose = pose; this.status = status; this.seen = seen; this.passed = passed; this.next = next; this.hud = hud;
        }
    }

    private final Course course;
    private Pose pose;
    private double poseT = -1e9;
    private Status status = Status.LOST;
    private int[] seen = new int[0];
    private double lapStart;
    private final List<Double> laps = new ArrayList<>();
    private String message = "";
    private double messageT = -1e9;

    public Game(Course course, double now) {
        this.course = course;
        this.lapStart = now;
    }

    public Course course() { return course; }

    /** One tracker result: {@code measured} is a fresh pose from the markers, or null (none seen / rejected). */
    public synchronized void update(Pose measured, int[] seenIds, double now) {
        seen = seenIds == null ? new int[0] : seenIds.clone();
        if (measured != null) {
            pose = pose == null || now - poseT > POSE_HOLD_S ? measured : pose.smoothTo(measured);
            poseT = now;
            status = Status.TRACKING;
            int next = nextGate();
            if (next >= 0 && course.gates.get(next).checkPass(pose.position()) && nextGate() < 0) {
                laps.add(now - lapStart);
                say(String.format(Locale.US, "LAP %.2f s", laps.get(laps.size() - 1)), now);
                course.restart();
                lapStart = now;
            }
        } else if (pose != null && now - poseT < POSE_HOLD_S) {
            status = Status.HOLDING;
        } else {
            pose = null;
            status = Status.LOST;
        }
    }

    public synchronized void restart(double now) {
        course.restart();
        laps.clear();
        lapStart = now;
        say("RESTART", now);
    }

    public synchronized List<Double> laps() { return new ArrayList<>(laps); }

    private void say(String s, double now) { message = s; messageT = now; }

    private int nextGate() {
        List<Gate> g = course.gates;
        for (int i = 0; i < g.size(); i++) if (!g.get(i).passed) return i;
        return -1;
    }

    public synchronized Snapshot snapshot(double now) {
        List<Gate> g = course.gates;
        boolean[] passed = new boolean[g.size()];
        int done = 0;
        for (int i = 0; i < passed.length; i++) if (passed[i] = g.get(i).passed) done++;
        List<String> hud = new ArrayList<>();
        StringBuilder ids = new StringBuilder();
        for (int id : seen) ids.append(ids.length() > 0 ? "," : "").append(id);
        hud.add(status == Status.TRACKING ? "MARKERS " + ids : status == Status.HOLDING ? "MARKER HOLD"
                : "NO MARKER - show the course markers");
        hud.add(String.format(Locale.US, "GATE %d/%d   TIME %.1f s", done, g.size(), now - lapStart));
        if (!laps.isEmpty()) {
            double best = Double.MAX_VALUE;
            for (double l : laps) best = Math.min(best, l);
            hud.add(String.format(Locale.US, "LAST %.2f s   BEST %.2f s   LAPS %d", laps.get(laps.size() - 1), best, laps.size()));
        }
        if (!message.isEmpty() && now - messageT < MESSAGE_S) hud.add(message);
        return new Snapshot(status == Status.LOST ? null : pose, status, seen.clone(), passed, nextGate(), hud);
    }
}
