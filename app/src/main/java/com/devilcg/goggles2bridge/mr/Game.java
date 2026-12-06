// SPDX-License-Identifier: GPL-3.0-or-later
// The lap game. Gate 0 is the start / finish: a pass through it starts the lap clock, then the other gates in order,
// then gate 0 again ends the lap and starts the next one (no keyboard in the goggles).
//   Practice: laps without end.
//   Race (N laps): once the markers are seen for a second a 3-2-1 countdown runs; crossing the start before GO is a
//   false start (the countdown starts again). The race clock runs from GO; after N laps the result shows for 10 s and
//   the next countdown follows.
// Pose from the markers is smoothed, carried forward at its own speed to the moment each frame is drawn, and through
// up to 0.5 s without markers (blur, out of sight), where passes still count. Thread-safe: the tracker thread calls
// update(), the OpenGL thread takes snapshots, the screen calls restart().
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class Game {
    static final double POSE_HOLD_S = 0.5;       // predict the pose this long when no marker is seen
    static final double TOAST_S = 2.5;
    static final double READY_S = 1.0;           // markers seen this long before the countdown
    static final double COUNTDOWN_S = 3.0;
    static final double RESULT_S = 10.0;

    public enum Status { TRACKING, HOLDING, LOST }

    public enum Phase { PRACTICE, WAITING, COUNTDOWN, RACING, FINISHED }

    /** What one picture needs: everything copied, safe to use on another thread. */
    public static final class Snapshot {
        public final Pose pose;                  // null: nothing to draw
        public final Status status;
        public final Phase phase;
        public final int raceLaps;               // 0: practice
        public final int[] seen;
        public final boolean[] passed;
        public final int next;                   // gate to fly next (0 = start / finish)
        public final boolean started;            // the lap clock runs
        public final boolean gyro;               // the gates turn with the drone's attitude (radio telemetry)
        public final int lap;                    // lap being flown (1, 2, ...), 0 before the start
        public final double lapTime, best, last, delta;   // seconds; NaN when not known
        public final double raceTime;            // race: from GO (stopped at the finish)
        public final int countdown;              // 3, 2, 1 during the countdown, else 0
        public final double[] lapTimes;          // race: the laps flown
        public final double resultLeft;          // race result: seconds until the next countdown
        public final int gatesDone;
        public final String toast;               // short message for 2.5 s, or null
        public final boolean toastGood;

        Snapshot(Game g, double now, boolean[] passed, int done) {
            this.pose = g.status == Status.LOST ? null : g.predicted(now);
            this.status = g.status;
            this.phase = g.phase;
            this.raceLaps = g.raceLaps;
            this.seen = g.seen.clone();
            this.passed = passed;
            this.next = g.nextGate();
            this.started = g.started;
            this.gyro = g.fusion.ready() && now - g.attT < ATTITUDE_FRESH_S;
            this.lap = g.lap;
            this.lapTime = g.started ? now - g.lapStart : 0;
            this.best = g.best;
            this.last = g.last;
            this.delta = g.delta;
            this.raceTime = g.phase == Phase.RACING ? now - g.goTime : g.phase == Phase.FINISHED ? g.total : 0;
            this.countdown = g.phase == Phase.COUNTDOWN ? (int) Math.ceil(COUNTDOWN_S - (now - g.countStart)) : 0;
            double[] lt = new double[g.raceTimes.size()];
            for (int i = 0; i < lt.length; i++) lt[i] = g.raceTimes.get(i);
            this.lapTimes = lt;
            this.resultLeft = g.phase == Phase.FINISHED ? Math.max(0, RESULT_S - (now - g.finishTime)) : 0;
            this.gatesDone = done;
            this.toast = g.toast != null && now - g.toastT < TOAST_S ? g.toast : null;
            this.toastGood = g.toastGood;
        }

        /** HUD lines for a plain text display (tests, logs). */
        public List<String> lines() {
            List<String> l = new ArrayList<>();
            l.add(status == Status.TRACKING ? "TRACKING " + seen.length : status == Status.HOLDING ? "HOLD" : "NO MARKER");
            l.add(phase + (countdown > 0 ? " " + countdown : "") + (started ? String.format(Locale.US, "  LAP %d  GATE %d/%d  %.2f s",
                    lap, gatesDone, passed.length, lapTime) : ""));
            if (!Double.isNaN(best)) l.add(String.format(Locale.US, "BEST %.2f  LAST %.2f", best, last));
            if (toast != null) l.add(toast);
            return l;
        }
    }

    private final Course course;
    private final int raceLaps;
    private Pose pose;
    private final Motion motion = new Motion();
    private final AttitudeFusion fusion = new AttitudeFusion();
    private double attP, attR, attY, attT = -1e9;          // latest flight-controller attitude (radio telemetry)
    static final double ATTITUDE_FRESH_S = 0.25;
    private double poseT = -1e9, trackedSince = -1;
    private Status status = Status.LOST;
    private Phase phase;
    private int[] seen = new int[0];
    private boolean started;
    private int lap;
    private double lapStart, countStart, goTime, finishTime, total;
    private final List<Double> laps = new ArrayList<>(), raceTimes = new ArrayList<>();
    private double best = Double.NaN, last = Double.NaN, delta = Double.NaN;
    private String toast;
    private boolean toastGood;
    private double toastT = -1e9;

    /** Practice: laps without end. */
    public Game(Course course, double now) { this(course, now, 0); }

    /** {@code raceLaps} > 0: race of that many laps with a countdown; 0: practice. */
    public Game(Course course, double now, int raceLaps) {
        this.course = course;
        this.raceLaps = Math.max(0, raceLaps);
        this.phase = this.raceLaps > 0 ? Phase.WAITING : Phase.PRACTICE;
    }

    public Course course() { return course; }

    /** One tracker result: {@code measured} is a fresh pose from the markers, or null (none seen / rejected). */
    public synchronized void update(Pose measured, int[] seenIds, double now) {
        seen = seenIds == null ? new int[0] : seenIds.clone();
        if (measured != null) {
            if (now - attT < 0.15) fusion.observe(measured.R, attP, attR, attY);   // learn camera vs. attitude
            boolean fresh = pose == null || now - poseT > POSE_HOLD_S;
            pose = fresh ? measured : pose.smoothTo(measured);
            if (fresh) motion.reset();
            motion.measured(pose, now);
            poseT = now;
            if (status != Status.TRACKING && trackedSince < 0) trackedSince = now;
            status = Status.TRACKING;
            tick(now);
            fly(pose.position(), now);
        } else if (pose != null && now - poseT < POSE_HOLD_S) {
            status = Status.HOLDING;
            tick(now);
            Pose p = predicted(now);                              // flying on through a blurred gate still counts
            if (p != null) fly(p.position(), now);
        } else {
            pose = null;
            status = Status.LOST;
            trackedSince = -1;
            tick(now);
        }
    }

    /** Time-driven steps of a race: ready -> countdown -> GO, result -> next countdown. */
    private void tick(double now) {
        switch (phase) {
            case WAITING:
                if (status == Status.TRACKING && trackedSince >= 0 && now - trackedSince >= READY_S) {
                    phase = Phase.COUNTDOWN;
                    countStart = now;
                }
                break;
            case COUNTDOWN:
                if (now - countStart >= COUNTDOWN_S) {
                    phase = Phase.RACING;
                    goTime = now;
                    raceTimes.clear();
                    say("GO!", true, now);
                }
                break;
            case FINISHED:
                if (now - finishTime >= RESULT_S) {
                    course.restart();
                    started = false;
                    lap = 0;
                    phase = Phase.WAITING;
                    trackedSince = status == Status.TRACKING ? now - READY_S : -1;
                }
                break;
            default:
                break;
        }
    }

    private void fly(double[] cam, double now) {
        List<Gate> g = course.gates;
        if (g.isEmpty()) return;
        boolean[] hit = new boolean[g.size()];          // every gate follows the camera, so gates close together
        for (int i = 0; i < hit.length; i++) hit[i] = g.get(i).crossed(cam);   // still see their crossing
        if (phase == Phase.WAITING || phase == Phase.FINISHED) return;
        if (phase == Phase.COUNTDOWN) {                      // crossing the start before GO
            if (hit[0]) {
                countStart = now;
                say("FALSE START", false, now);
            }
            return;
        }
        int target = nextGate();
        if (!hit[target]) return;
        g.get(target).passed = true;
        if (!started) {
            started = true;
            lap = 1;
            lapStart = now;
            if (phase == Phase.PRACTICE) say("GO!", true, now);
            else if (raceLaps == 1) say("FINAL LAP", true, now);
        } else if (target == 0) {                // finish line: lap done, next lap starts here
            last = now - lapStart;
            delta = Double.isNaN(best) ? Double.NaN : last - best;
            boolean pb = Double.isNaN(best) || last < best;
            if (pb) best = last;
            laps.add(last);
            course.restart();
            g = course.gates;
            g.get(0).passed = true;
            if (phase == Phase.RACING) {
                raceTimes.add(last);
                if (raceTimes.size() >= raceLaps) {
                    phase = Phase.FINISHED;
                    finishTime = now;
                    total = now - goTime;
                    started = false;
                    say("FINISH", true, now);
                    return;
                }
                lap++;
                lapStart = now;
                say(lap == raceLaps ? "FINAL LAP" : pb ? "BEST LAP" : "LAP", pb || lap == raceLaps, now);
                return;
            }
            lap++;
            lapStart = now;
            say(pb ? "BEST LAP" : "LAP", pb, now);
        }
    }

    public synchronized void restart(double now) {
        course.restart();
        laps.clear();
        raceTimes.clear();
        started = false;
        lap = 0;
        best = last = delta = Double.NaN;
        if (raceLaps > 0) {
            phase = Phase.WAITING;
            trackedSince = status == Status.TRACKING ? now : -1;
        }
        say("RESTART", true, now);
    }

    public synchronized List<Double> laps() { return new ArrayList<>(laps); }

    /** The pose carried forward to {@code now} (the detection is older than the frame being drawn). With the drone's
     *  attitude from the radio, the camera turns with it: smoother, sooner, and right through marker gaps. */
    private Pose predicted(double now) {
        Pose p = motion.predict(now, POSE_HOLD_S);
        if (p == null) p = pose;
        if (p != null && now - attT < ATTITUDE_FRESH_S) {
            double[] R = fusion.cameraR(attP, attR, attY);
            if (R != null) p = new Pose(R, V.mul(V.mv(R, p.position()), -1));
        }
        return p;
    }

    /** The flight controller's attitude (radians, as Betaflight sends it over CRSF), from the telemetry thread. */
    public synchronized void attitude(double pitch, double roll, double yaw, double t) {
        attP = pitch; attR = roll; attY = yaw; attT = t;
    }

    /** True once the drone's attitude explains the marker poses well enough to steer the gates. */
    public synchronized boolean gyroReady() { return fusion.ready(); }

    /** Learnt camera uptilt in degrees (NaN until ready). */
    public synchronized double cameraTilt() { return fusion.tiltDeg(); }

    private void say(String s, boolean good, double now) { toast = s; toastGood = good; toastT = now; }

    /** A short message in the goggles (lens calibration and the like). */
    public synchronized void notice(String s, boolean good, double now) { say(s, good, now); }

    /** Gate to fly next: 0 before the start; then 1, 2, ...; then 0 (the finish). */
    private int nextGate() {
        List<Gate> g = course.gates;
        if (!started) return 0;
        for (int i = 1; i < g.size(); i++) if (!g.get(i).passed) return i;
        return 0;
    }

    public synchronized Snapshot snapshot(double now) {
        tick(now);
        List<Gate> g = course.gates;
        boolean[] passed = new boolean[g.size()];
        int done = 0;
        for (int i = 0; i < passed.length; i++) if (passed[i] = g.get(i).passed) done++;
        return new Snapshot(this, now, passed, done);
    }
}
