// SPDX-License-Identifier: GPL-3.0-or-later
// One run with MR gates on: the course and its lap game, kept while the encoder restarts (a new GlScaler and
// MrRenderer each time), so a lap is not lost when the encoder steps down.
package com.devilcg.goggles2bridge.mr;

import android.os.SystemClock;

public final class MrSession {
    /** Field of view used without a calibration: a phone camera, and a wide analog FPV camera. */
    public static final double PHONE_HFOV = 70, FPV_HFOV = 110;

    public final Game game;
    private final double lensDeg;
    private static Boolean openCv;

    /** {@code lensDeg} <= 0: automatic (phone camera 70°, receiver 110°). {@code raceLaps}: 0 practice, else a race. */
    public MrSession(Course course, double lensDeg, int raceLaps) {
        this.game = new Game(course, now(), raceLaps);
        this.lensDeg = lensDeg;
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

    public MrRenderer renderer(boolean fpvCamera) { return new MrRenderer(game, hfov(fpvCamera)); }

    public void restart() { game.restart(now()); }
}
