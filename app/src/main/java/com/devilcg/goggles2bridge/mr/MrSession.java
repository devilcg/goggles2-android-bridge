// SPDX-License-Identifier: GPL-3.0-or-later
// One run with MR gates on: the course and its lap game, kept while the encoder restarts (a new GlScaler and
// MrRenderer each time), so a lap is not lost when the encoder steps down. Also the lens: a saved calibration for this
// video source (calib.json text), or a field of view; and a lens calibration the pilot can start while flying.
package com.devilcg.goggles2bridge.mr;

import android.os.SystemClock;

public final class MrSession {
    /** Field of view used without a calibration: a phone camera, and a wide analog FPV camera. */
    public static final double PHONE_HFOV = 70, FPV_HFOV = 110;

    /** Told when a marker map measurement ends (tracker thread): the result, or null when it was cancelled / failed. */
    public interface MapListener { void done(MarkerMap.Result r); }

    /** Told when a lens calibration ends (on the tracker thread): calib.json text, or null when it failed. */
    public interface CalibrationListener { void done(String calibJson); }

    public final Game game;
    /** The radio's telemetry (attitude, battery, link): fed by a TelemetryLink when the radio is on USB. */
    public final Crsf crsf;
    /** Chiptune music and effects on the phone. */
    public final Sfx sfx = new Sfx();
    private volatile TelemetryLink link;
    private final double lensDeg;
    private volatile String calib;
    private volatile boolean calibrating;
    private volatile CalibrationListener listener;
    private volatile boolean mapping, finishMap;
    private volatile Lobby lobby;
    private volatile NetLink net;
    private final String courseName;
    private final int raceLaps;
    private volatile MapListener mapListener;
    private static Boolean openCv;

    /** {@code lensDeg} <= 0: automatic (phone camera 70°, receiver 110°). {@code raceLaps}: 0 practice, else a race.
     *  {@code calibJson}: this source's saved lens calibration, or null. */
    public MrSession(Course course, double lensDeg, int raceLaps, String calibJson) {
        this(course, lensDeg, raceLaps, calibJson, new Records());
    }

    /** With the course's {@code records} (leaderboard and ghost; saved by the caller through {@link Records#onChange}). */
    public MrSession(Course course, double lensDeg, int raceLaps, String calibJson, Records records) {
        this.game = new Game(course, now(), raceLaps, records);
        this.courseName = course.name;
        this.raceLaps = raceLaps;
        this.crsf = new Crsf(game::attitude);
        this.lensDeg = lensDeg;
        this.calib = calibJson;
    }

    static double now() { return SystemClock.elapsedRealtimeNanos() / 1e9; }

    /** Loads OpenCV's native library once; false if it is missing for this phone's CPU. */
    public static synchronized boolean loadOpenCv() {
        if (openCv == null) {
            try {
                System.loadLibrary("opencv_java4");
                openCv = true;
            } catch (UnsatisfiedLinkError e) {
                openCv = false;
            }
        }
        return openCv;
    }

    public double hfov(boolean fpvCamera) { return lensDeg > 0 ? lensDeg : fpvCamera ? FPV_HFOV : PHONE_HFOV; }

    public MrRenderer renderer(boolean fpvCamera) { return new MrRenderer(this, hfov(fpvCamera)); }

    public void restart() { game.restart(now()); }

    // ---------------------------------------------------------------- racing together (Wi-Fi)

    /** Joins the pilots on this Wi-Fi as {@code name}; false if the network port could not be opened. */
    public boolean startMulti(int id, String name, int vtxChannel) {
        stopMulti();
        Lobby l = new Lobby(id, name, courseName, raceLaps);
        l.me.channel = vtxChannel;
        NetLink n = new NetLink(l, () -> {
            double t = now();
            l.fill(game.snapshot(t), game.progress(t));
            return true;
        }, go -> {
            double t = now();
            game.syncStart(t + (go - System.currentTimeMillis()) / 1000.0, t);
        });
        if (!n.start()) return false;
        lobby = l;
        net = n;
        return true;
    }

    public void stopMulti() {
        NetLink n = net;
        net = null;
        lobby = null;
        game.holdStart(false);
        if (n != null) n.stop();
    }

    /** This pilot's analog VTX channel (Vtx code), shared with the others. */
    public void setChannel(int code) {
        Lobby l = lobby;
        if (l != null) l.me.channel = code;
    }

    /** The lobby while racing together, else null. */
    public Lobby lobby() { return lobby; }

    /** When the run ends: the radio, the network and the sound. */
    public void release() {
        stopMulti();
        stopTelemetry();
        sfx.release();
    }

    public String calib() { return calib; }

    /** Starts reading the radio's telemetry; false if the port could not be opened. */
    public boolean startTelemetry(TelemetryLink l) {
        stopTelemetry();
        if (!l.start()) return false;
        link = l;
        return true;
    }

    public void stopTelemetry() {
        TelemetryLink l = link;
        link = null;
        if (l != null) l.stop();
    }

    public TelemetryLink telemetry() { return link; }

    /** Radio telemetry heard within the last 2 s. */
    public boolean telemetryLive() { return link != null && crsf.state.lastFrameT > 0 && now() - crsf.state.lastFrameT < 2; }

    public boolean calibrating() { return calibrating; }

    // ---------------------------------------------------------------- marker map

    public boolean mapping() { return mapping; }

    public void setMapListener(MapListener l) { mapListener = l; }

    /** Starts measuring where the markers are: walk the room with two or more markers in view at a time. */
    public void startMapping() { calibrating = false; finishMap = false; mapping = true; }

    public void cancelMapping() { mapping = false; }

    /** Use what is measured so far (the course markers joined yet). */
    public void finishMapping() { finishMap = true; }

    boolean finishRequested() { return finishMap; }

    /** From the renderer when the measurement ends. */
    void mappingDone(MarkerMap.Result r) {
        mapping = false;
        finishMap = false;
        game.notice(r != null ? "MARKER MAP SAVED" : "MARKER MAP FAILED", r != null, now());
        MapListener l = mapListener;
        if (l != null) l.done(r);
    }

    public void setCalibrationListener(CalibrationListener l) { listener = l; }

    /** Starts a lens calibration: the tracker looks for the ChArUco board instead of the course markers. */
    public void startCalibration() { mapping = false; calibrating = true; }

    public void cancelCalibration() { calibrating = false; }

    /** From the renderer when the calibration ends. */
    void calibrationDone(String json) {
        calibrating = false;
        if (json != null) calib = json;
        game.notice(json != null ? "LENS CALIBRATED" : "CALIBRATION FAILED", json != null, now());
        CalibrationListener l = listener;
        if (l != null) l.done(json);
    }
}
