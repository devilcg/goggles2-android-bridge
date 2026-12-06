// SPDX-License-Identifier: GPL-3.0-or-later
// Constant-velocity prediction of the camera between marker detections. From the last two measured poses it keeps a
// (smoothed) linear and angular velocity, and extends the pose forward in time: to the moment a frame is drawn (the
// detection is a frame or two old by then), and through short gaps when the markers are out of sight or blurred.
package com.devilcg.goggles2bridge.mr;

final class Motion {
    static final double MAX_GAP_S = 0.3;          // older than this: start the velocity afresh
    static final double MAX_V = 20, MAX_W = 20;   // m/s, rad/s: anything faster is a bad measurement

    private Pose last;
    private double lastT = -1;
    private double[] v = new double[3], w = new double[3];

    void reset() { last = null; v = new double[3]; w = new double[3]; }

    /** A new measured (smoothed) pose at time {@code t}. */
    void measured(Pose p, double t) {
        double dt = t - lastT;
        if (last != null && dt > 0.005 && dt <= MAX_GAP_S) {
            double[] vn = V.mul(V.sub(p.position(), last.position()), 1 / dt);
            // camera orientation in the world is R^T; its change dC = C_new C_old^T = R_new^T R_old
            double[] wn = V.mul(V.rotvec(V.mm(V.tr(p.R), last.R)), 1 / dt);
            if (V.norm(vn) < MAX_V && V.norm(wn) < MAX_W) {
                v = V.add(V.mul(v, 0.5), V.mul(vn, 0.5));
                w = V.add(V.mul(w, 0.5), V.mul(wn, 0.5));
            }
        } else {
            v = new double[3];
            w = new double[3];
        }
        last = p;
        lastT = t;
    }

    /** The pose at time {@code t}, extended at most {@code maxS} past the last measurement; null before any. */
    Pose predict(double t, double maxS) {
        if (last == null) return null;
        double dt = Math.max(0, Math.min(t - lastT, maxS));
        if (dt == 0) return last;
        double[] pos = V.add(last.position(), V.mul(v, dt));
        double[] C = V.mm(V.rodrigues(V.mul(w, dt)), V.tr(last.R));
        double[] R = V.tr(C);
        return new Pose(R, V.mul(V.mv(R, pos), -1));
    }
}
