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
        public final double[] ghost;             // the best lap's ghost now (world x, y, z), or null
        public final double courseRecord;        // best lap ever on this course (NaN: none)
        public final int lapRank, raceRank;      // last lap's / the race's place on the board (0: not in the ten)
        public final double[] raceBoard;         // race result: the best races of this many laps
        public final Music music;
        public final int score, combo, coins, coinsLap;      // combo: gates in a row (0 once it lapsed)
        public final boolean[] coinTaken;
        public final String pop;                  // "PERFECT +300" and the like, for 1.2 s
        public final boolean arcade;
        public final double timeLeft;             // arcade: seconds left (NaN before the start)
        public final int arcadeBest, arcadeRank;
        public final List<Burst> bursts;
        public final double hitAge;               // seconds since an obstacle was touched (large: none lately)
        public final int hits;                    // obstacles touched in this run
        public final double obstacleT;            // the game clock, for drawing the moving obstacles
        public final String placing;              // placement mode: the gate / obstacle type to drop, else null
        public final double placeHold;            // 0..1 while hovering still, 1 = dropped
        public final int placed;                  // dropped in this placement session
        public final double gold, silver;         // star times of the course (s)
        public final int stars;                   // stars earned on this course (best lap ever)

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
            this.countdown = g.phase == Phase.COUNTDOWN ? Math.min(3, (int) Math.ceil(COUNTDOWN_S - (now - g.countStart))) : 0;
            double[] lt = new double[g.raceTimes.size()];
            for (int i = 0; i < lt.length; i++) lt[i] = g.raceTimes.get(i);
            this.lapTimes = lt;
            this.resultLeft = g.phase == Phase.FINISHED ? Math.max(0, RESULT_S - (now - g.finishTime)) : 0;
            this.gatesDone = done;
            this.toast = g.toast != null && now - g.toastT < TOAST_S ? g.toast : null;
            this.toastGood = g.toastGood;
            this.ghost = g.started && g.phase != Phase.FINISHED ? g.records.ghostAt(now - g.lapStart) : null;
            this.courseRecord = g.records.bestLap();
            this.lapRank = g.lapRank;
            this.raceRank = g.raceRank;
            List<Records.Entry> rb = g.raceLaps > 0 ? g.records.races(g.raceLaps) : new ArrayList<>();
            this.raceBoard = new double[rb.size()];
            for (int i = 0; i < rb.size(); i++) raceBoard[i] = rb.get(i).time;
            boolean flying = g.raceLaps > 0 ? g.phase == Phase.RACING : g.started;
            this.arcade = g.arcade;
            this.timeLeft = g.arcade && g.started ? Math.max(0, g.deadline - now) : Double.NaN;
            this.music = !flying ? Music.OFF : (g.raceLaps > 0 && g.lap >= g.raceLaps && g.started) || timeLeft < 6 ? Music.FAST
                    : Music.ON;
            this.score = g.score;
            this.combo = now - g.lastGateT < COMBO_S ? g.combo : 0;
            this.coins = g.coinsTotal;
            this.coinsLap = g.coinsLap;
            this.coinTaken = g.coinTaken.clone();
            this.pop = g.pop != null && now - g.popT < 1.2 ? g.pop : null;
            this.arcadeBest = g.records.bestScore();
            this.arcadeRank = g.arcadeRank;
            List<Burst> bl = new ArrayList<>();
            for (Burst b : g.bursts) if (now - b.t < 0.7) bl.add(b);
            this.bursts = bl;
            this.hitAge = now - g.hitT;
            this.hits = g.hits;
            this.obstacleT = now;
            this.placing = g.placing;
            this.placeHold = g.placing == null || g.hoverSince < 0 ? 0 : Math.min(1, (now - g.hoverSince) / PLACE_HOLD_S);
            this.placed = g.placed;
            double[] goals = g.goals();
            this.gold = goals[0];
            this.silver = goals[1];
            this.stars = Stars.count(g.course, g.records.bestLap());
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

    /** Background music: off, on, faster on the final lap. */
    public enum Music { OFF, ON, FAST }

    /** Sounds the game asks for, in order (drained by the player). */
    public enum Sound { COUNT, GO, GATE, LAP, BEST, RECORD, FINAL, FINISH, FALSE_START, COIN, PERFECT, TICK, TIMEUP, HIT, STAR }

    /** A gate passed this moment: a neon ring bursts out of it (gold when perfect). */
    public static final class Burst {
        public final double[] centre, normal, across;
        public final double size, t;
        public final boolean perfect;
        Burst(Gate g, double t, boolean perfect) {
            centre = g.centre(); normal = g.normal(); across = g.across(); size = g.size(); this.t = t; this.perfect = perfect;
        }
    }

    static final double COMBO_S = 4.5, ARCADE_START_S = 20, ARCADE_GATE_S = 3, ARCADE_PERFECT_S = 4, ARCADE_MAX_S = 30;
    static final double PERFECT = 0.35, COIN_R = 0.2, HIT_PENALTY_S = 2, HIT_COOLDOWN_S = 1;

    /** Race progress for the standings: gates passed since GO (start included), at what race time, and whether the
     *  drone holds at the start ready for a shared countdown. */
    public static final class Progress {
        public final int gates;
        public final double time;
        public final boolean ready;
        Progress(int gates, double time, boolean ready) { this.gates = gates; this.time = time; this.ready = ready; }
    }

    private final Course course;
    private final Records records;
    private final boolean arcade;
    private double[][] coins;
    private boolean[] coinTaken;
    private double[] lastCam;
    private int score, combo, coinsTotal, coinsLap, arcadeRank, lastTick;
    private double lastGateT = -1e9, popT = -1e9, deadline;
    private String pop;
    private double hitT = -1e9;
    // placement mode: hover still to drop a gate / obstacle where the drone is
    static final double PLACE_HOLD_S = 2.0, PLACE_STILL_M = 0.12, PLACE_GAP_M = 0.6;
    private volatile String placing;
    private double hoverSince = -1;
    private double[] holdAt, lastPlaced;
    private int placed;
    private final List<String> placedKinds = new ArrayList<>();      // "g" or "o", for undo
    private int hits;
    private final List<Burst> bursts = new ArrayList<>();
    private volatile boolean holdStart;          // racing others: wait for the shared GO
    private int progress;
    private double progressT;
    private final List<Sound> sounds = new ArrayList<>();
    private int lastCount;
    private float[] trail = new float[4 * 256];
    private int trailN;
    private double trailT = -1;
    private int lapRank, raceRank;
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
    public Game(Course course, double now, int raceLaps) { this(course, now, raceLaps, new Records()); }

    /** With this course's {@code records} (leaderboard and ghost), kept between runs by the caller. */
    public Game(Course course, double now, int raceLaps, Records records) {
        this.course = course;
        this.records = records == null ? new Records() : records;
        this.arcade = raceLaps < 0;
        this.coins = placeCoins(course);
        this.coinTaken = new boolean[coins.length];
        this.raceLaps = Math.max(0, raceLaps);      // < 0: arcade time attack (laps without end, against the clock)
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
            if (placing != null) hover(pose, now);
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
                if (!holdStart && status == Status.TRACKING && trackedSince >= 0 && now - trackedSince >= READY_S) {
                    phase = Phase.COUNTDOWN;
                    countStart = now;
                    lastCount = 0;
                    raceRank = 0;
                }
                break;
            case COUNTDOWN: {
                if (now - countStart >= COUNTDOWN_S) {
                    phase = Phase.RACING;
                    goTime = countStart + COUNTDOWN_S;          // shared starts: the same instant on every phone
                    raceTimes.clear();
                    progress = 0;
                    progressT = 0;
                    say("GO!", true, now);
                    sound(Sound.GO);
                    break;
                }
                int k = Math.min(3, (int) Math.ceil(COUNTDOWN_S - (now - countStart)));
                if (k != lastCount) { lastCount = k; sound(Sound.COUNT); }
                break;
            }
            case PRACTICE:
                if (arcade && started) {
                    double left = deadline - now;
                    int sec = (int) Math.ceil(left);
                    if (left <= 0) {
                        phase = Phase.FINISHED;
                        finishTime = now;
                        total = score;
                        started = false;
                        arcadeRank = records.addScore(score, System.currentTimeMillis());
                        say("TIME UP", false, now);
                        sound(Sound.TIMEUP);
                    } else if (sec <= 5 && sec != lastTick) {
                        lastTick = sec;
                        sound(Sound.TICK);
                    }
                }
                break;
            case FINISHED:
                if (arcade && now - finishTime >= RESULT_S) {
                    course.restart();
                    started = false;
                    lap = 0;
                    phase = Phase.PRACTICE;
                    break;
                }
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
                if (!holdStart) {                   // alone: the countdown starts again; racing others: GO stays
                    countStart = now;
                    lastCount = 0;
                }
                say("FALSE START", false, now);
                sound(Sound.FALSE_START);
            }
            return;
        }
        if (started) {
            record(cam, now - lapStart);
            collectCoins(cam, now);
        }
        touchObstacles(cam, now);
        lastCam = cam.clone();
        int target = nextGate();
        if (!hit[target]) return;
        g.get(target).passed = true;
        if (phase == Phase.RACING) { progress++; progressT = now - goTime; }
        if (!started) startRun(now);
        scoreGate(g.get(target), cam, now);
        if (!started) {
            started = true;
            lap = 1;
            lapStart = now;
            newTrail(cam);
            if (phase == Phase.PRACTICE) { say("GO!", true, now); sound(Sound.GO); }
            else if (raceLaps == 1) { say("FINAL LAP", true, now); sound(Sound.FINAL); }
            else sound(Sound.GATE);
        } else if (target != 0) {
            sound(Sound.GATE);
        } else {                                 // finish line: lap done, next lap starts here
            last = now - lapStart;
            delta = Double.isNaN(best) ? Double.NaN : last - best;
            boolean pb = Double.isNaN(best) || last < best;
            if (pb) best = last;
            laps.add(last);
            double courseBest = records.bestLap();
            record(cam, last);
            records.offerGhost(trail, trailN, last);
            newTrail(cam);
            lapRank = records.addLap(last, System.currentTimeMillis());
            boolean courseRecord = lapRank == 1 && !Double.isNaN(courseBest);
            int starsBefore = Stars.count(course, courseBest), starsNow = Stars.count(course, records.bestLap());
            String starToast = starsNow > starsBefore ? (starsNow == 3 ? "★★★ GOLD!" : starsNow == 2 ? "★★ SILVER!" : "★ FIRST STAR!") : null;
            course.restart();
            g = course.gates;
            g.get(0).passed = true;
            coinTaken = new boolean[coins.length];
            coinsLap = 0;
            if (phase == Phase.RACING) {
                raceTimes.add(last);
                if (raceTimes.size() >= raceLaps) {
                    phase = Phase.FINISHED;
                    finishTime = now;
                    total = now - goTime;
                    started = false;
                    raceRank = records.addRace(raceLaps, total, System.currentTimeMillis());
                    say("FINISH", true, now);
                    sound(Sound.FINISH);
                    return;
                }
                lap++;
                lapStart = now;
                say(lap == raceLaps ? "FINAL LAP" : starToast != null ? starToast : courseRecord ? "COURSE RECORD" : pb ? "BEST LAP" : "LAP",
                        pb || lap == raceLaps, now);
                sound(lap == raceLaps ? Sound.FINAL : starToast != null ? Sound.STAR : courseRecord ? Sound.RECORD : pb ? Sound.BEST : Sound.LAP);
                return;
            }
            lap++;
            lapStart = now;
            say(starToast != null ? starToast : courseRecord ? "COURSE RECORD" : pb ? "BEST LAP" : "LAP", pb, now);
            sound(starToast != null ? Sound.STAR : courseRecord ? Sound.RECORD : pb ? Sound.BEST : Sound.LAP);
        }
    }

    public synchronized void restart(double now) {
        course.restart();
        laps.clear();
        raceTimes.clear();
        started = false;
        lap = 0;
        lapRank = raceRank = arcadeRank = 0;
        trailN = 0;
        score = coinsTotal = coinsLap = combo = 0;
        coinTaken = new boolean[coins.length];
        if (arcade) phase = Phase.PRACTICE;
        best = last = delta = Double.NaN;
        if (raceLaps > 0) {
            phase = Phase.WAITING;
            trackedSince = status == Status.TRACKING ? now : -1;
        }
        say("RESTART", true, now);
    }

    public synchronized List<Double> laps() { return new ArrayList<>(laps); }

    public Records records() { return records; }

    // ---------------------------------------------------------------- coins, score, arcade

    /** Coins along the racing line every ~0.6 m, none right at a gate. */
    static double[][] placeCoins(Course course) {
        Track t = new Track(course);
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < t.pts.length; i += 5) {
            double[] p = t.pts[i];
            boolean near = false;
            for (Gate g : course.gates()) if (V.norm(V.sub(p, g.centre())) < 0.45 || V.norm(V.sub(p, g.base)) < 0.3) near = true;
            if (!near && p[2] > 0.08) out.add(p.clone());
        }
        return out.toArray(new double[0][]);
    }

    public double[][] coins() { return coins; }

    private double[] goals;
    private int goalsVersion = -1;

    /** The course's star times, worked out again when the course changes. */
    double[] goals() {
        if (goals == null || goalsVersion != course.version) { goals = Stars.goals(course); goalsVersion = course.version; }
        return goals;
    }

    /** Gates were added while flying: new coins along the new line, the lap starts over. */
    public synchronized void courseChanged() {
        coins = placeCoins(course);
        coinTaken = new boolean[coins.length];
        coinsLap = 0;
        started = false;
        lap = 0;
        trailN = 0;
    }

    /** A new practice lap run, race or arcade run starts at the start gate. */
    private void startRun(double now) {
        coinTaken = new boolean[coins.length];
        coinsLap = 0;
        combo = 0;
        hits = 0;
        if (arcade || phase == Phase.RACING) { score = 0; coinsTotal = 0; }
        if (arcade) { deadline = now + ARCADE_START_S; lastTick = 0; arcadeRank = 0; }
    }

    private void collectCoins(double[] cam, double now) {
        double[] a = lastCam != null && V.norm(V.sub(cam, lastCam)) < 1.5 ? lastCam : cam;
        double[] ab = V.sub(cam, a);
        double len2 = V.dot(ab, ab);
        for (int i = 0; i < coins.length; i++) {
            if (coinTaken[i]) continue;
            double k = len2 < 1e-9 ? 0 : Math.max(0, Math.min(1, V.dot(V.sub(coins[i], a), ab) / len2));
            if (V.norm(V.sub(coins[i], V.add(a, V.mul(ab, k)))) > COIN_R) continue;
            coinTaken[i] = true;
            coinsLap++;
            coinsTotal++;
            score += 10;
            sound(Sound.COIN);
        }
    }

    // ---------------------------------------------------------------- placement mode

    /** Starts (type) or ends (null) placement mode: hover still for 2 s to drop one where the drone is. */
    public synchronized void placing(String type) {
        placing = type;
        hoverSince = -1;
        if (type == null) { lastPlaced = null; }
    }

    public String placingType() { return placing; }

    private void hover(Pose p, double now) {
        double[] c = p.position();
        if (holdAt == null || V.norm(V.sub(c, holdAt)) > PLACE_STILL_M) {   // moving: start over from here
            holdAt = c;
            hoverSince = lastPlaced != null && V.norm(V.sub(c, lastPlaced)) < PLACE_GAP_M ? -1 : now;
            return;
        }
        if (hoverSince < 0 || now - hoverSince < PLACE_HOLD_S) return;
        double[] fwd = V.mtv(p.R, new double[]{0, 0, 1});
        double yaw = CourseDraft.round(Math.toDegrees(Math.atan2(-fwd[0], fwd[1])), 15);
        String type = placing;
        if (CourseDraft.isObstacle(type)) {
            course.addObstacle(new Obstacle.Spec(type, round(c[0]), round(c[1]), yaw, Math.max(0.15, round(c[2])), Double.NaN, Double.NaN));
            placedKinds.add("o");
        } else {
            double zc = c[2];
            if ("double".equals(type)) {                        // the camera goes through the top square
                Gate d = new Gate(new Course.GateSpec(type, 0, 0, 0), 1);
                zc -= d.zcTop - d.zc;
            }
            Gate def = new Gate(new Course.GateSpec(type, 0, 0, 0), 1);
            zc = Math.max(def.size / 2 + 0.05, zc);
            course.addGate(new Course.GateSpec(type, round(c[0]), round(c[1]), yaw, "flag".equals(type) ? Double.NaN : round(zc),
                    Double.NaN, 0, 0.5, 0.5, null));
            placedKinds.add("g");
        }
        placed++;
        lastPlaced = c;
        hoverSince = -1;
        sound(Sound.STAR);
        pop = (CourseDraft.isObstacle(type) ? "OBSTACLE " : "GATE ") + placed + " PLACED";
        popT = now;
    }

    private static double round(double v) { return Math.round(v * 100) / 100.0; }

    /** Takes back the last one dropped in this placement session. */
    public synchronized boolean undoPlaced() {
        if (placedKinds.isEmpty()) return false;
        String k = placedKinds.remove(placedKinds.size() - 1);
        boolean ok = "o".equals(k) ? course.removeLastObstacle() : course.removeLastGate();
        if (ok) placed--;
        lastPlaced = null;
        return ok;
    }

    /** An obstacle touched: 2 s on the clock (lap, race; off the arcade time), the combo gone, a few points off. */
    private void touchObstacles(double[] cam, double now) {
        for (Obstacle o : course.obstacles()) {
            boolean t = o.touches(cam, now);                    // every call: the laser follows the crossing side
            if (!t || now - o.lastHit < HIT_COOLDOWN_S) continue;
            o.lastHit = now;
            hitT = now;
            sound(Sound.HIT);
            combo = 0;
            if (!started) continue;                              // free flying before the start: only the bump
            hits++;
            score = Math.max(0, score - 50);
            lapStart -= HIT_PENALTY_S;
            if (phase == Phase.RACING) goTime -= HIT_PENALTY_S;
            if (arcade) deadline -= HIT_PENALTY_S;
            pop = "HIT +2s";
            popT = now;
        }
    }

    private void scoreGate(Gate gate, double[] cam, double now) {
        double off = gate.offCentre(cam);
        boolean perfect = off < PERFECT;
        combo = now - lastGateT < COMBO_S ? combo + 1 : 1;
        lastGateT = now;
        int pts = (100 + (perfect ? 100 : 0)) * Math.min(combo, 5);
        score += pts;
        pop = (perfect ? "PERFECT +" : "+") + pts;
        popT = now;
        bursts.add(new Burst(gate, now, perfect));
        while (bursts.size() > 8) bursts.remove(0);
        if (perfect) sound(Sound.PERFECT);
        if (arcade && started) deadline = Math.min(now + ARCADE_MAX_S, deadline + (perfect ? ARCADE_PERFECT_S : ARCADE_GATE_S));
    }

    /** Racing others: hold at the start until {@link #syncStart}. */
    public void holdStart(boolean hold) { holdStart = hold; }

    /** The shared GO at local time {@code goAt}: the countdown runs to it (a race waiting or counting down). */
    public synchronized void syncStart(double goAt, double now) {
        if (phase != Phase.WAITING && phase != Phase.COUNTDOWN) return;
        if (goAt - now > COUNTDOWN_S + 3 || goAt < now) return;      // stale or far off: ignore
        if (phase == Phase.WAITING) lastCount = 0;
        phase = Phase.COUNTDOWN;
        countStart = goAt - COUNTDOWN_S;
        raceRank = 0;
    }

    public synchronized Progress progress(double now) {
        boolean ready = phase == Phase.WAITING && status == Status.TRACKING && trackedSince >= 0 && now - trackedSince >= READY_S;
        return new Progress(progress, progressT, ready);
    }

    /** Sounds asked for since the last call. */
    public synchronized List<Sound> sounds() {
        List<Sound> l = new ArrayList<>(sounds);
        sounds.clear();
        return l;
    }

    private void sound(Sound s) { if (sounds.size() < 16) sounds.add(s); }

    // the path of the lap being flown (for the ghost): t, x, y, z every 0.1 s
    private void newTrail(double[] cam) {
        trailN = 0;
        trailT = -1;
        record(cam, 0);
    }

    private void record(double[] cam, double t) {
        if (trailT >= 0 && t - trailT < 0.1 && t > trailT) return;
        if (trailN >= 4 * 20000) return;                     // past half an hour this is not a lap
        if (trailN + 4 > trail.length) trail = java.util.Arrays.copyOf(trail, trail.length * 2);
        trail[trailN++] = (float) t;
        trail[trailN++] = (float) cam[0];
        trail[trailN++] = (float) cam[1];
        trail[trailN++] = (float) cam[2];
        trailT = t;
    }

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
