// SPDX-License-Identifier: GPL-3.0-or-later
// The drone's own attitude (flight controller, over the radio's telemetry) turned into the camera's orientation in
// the course, learnt from the markers while they are in view:
//   camera -> course  =  W * F * B(roll, pitch, yaw) * M
// B: the body's attitude (Betaflight: z-y-x Euler, body x forward / y right / z down, world north-east-down);
// F: north-east-down -> course axes (x right, y forward, z up); W: a turn about the vertical (the flight controller's
// yaw has no true north and drifts); M: how the camera sits in the frame (its uptilt). W follows every marker pose;
// M is averaged over them. The signs of roll, pitch and yaw differ between firmwares, so all eight combinations are
// learnt side by side and the one that fits the markers best is used, once it fits within a few degrees.
// With it, the gates turn with the drone even while no marker is in sight. Plain Java, unit-tested.
package com.devilcg.goggles2bridge.mr;

final class AttitudeFusion {
    static final int MIN_SAMPLES = 30;
    static final double MAX_RESIDUAL_DEG = 6;
    static final double DEFAULT_TILT_DEG = 20;
    private static final double[] F = {0, 1, 0, 1, 0, 0, 0, 0, -1};

    private static final class Model {
        final int sr, sp, sy;
        double[] M;
        double psi = Double.NaN, residual = 30;
        int samples;
        double[] mSum = new double[4];

        Model(int sr, int sp, int sy) {
            this.sr = sr; this.sp = sp; this.sy = sy;
            M = mount(DEFAULT_TILT_DEG);
        }

        double[] body(double pitch, double roll, double yaw) {
            return V.mm(rotZ(sy * yaw), V.mm(rotY(sp * pitch), rotX(sr * roll)));
        }

        /** One marker pose (camera -> course C) with the attitude at that moment. */
        void observe(double[] C, double pitch, double roll, double yaw) {
            double[] FB = V.mm(F, body(pitch, roll, yaw));
            double[] A = V.mm(C, V.mm(V.tr(M), V.tr(FB)));            // should be a pure turn about z
            double p = Math.atan2(A[3] - A[1], A[0] + A[4]);
            double[] W = rotZ(p);
            double err = Math.toDegrees(V.norm(V.rotvec(V.mm(V.tr(W), A))));
            residual = samples == 0 ? err : residual * 0.9 + err * 0.1;
            psi = Double.isNaN(psi) ? p : psi + 0.2 * wrap(p - psi);
            // the mount from this sample, averaged as a quaternion
            double[] Mi = V.mm(V.tr(FB), V.mm(V.tr(rotZ(psi)), C));
            double[] q = V.quat(Mi);
            if (mSum[0] * q[0] + mSum[1] * q[1] + mSum[2] * q[2] + mSum[3] * q[3] < 0) q = new double[]{-q[0], -q[1], -q[2], -q[3]};
            for (int i = 0; i < 4; i++) mSum[i] += q[i];
            samples++;
            if (samples >= 5) M = V.rotm(V.normalize4(mSum));
        }

        double[] camera(double pitch, double roll, double yaw) {
            return V.mm(rotZ(psi), V.mm(F, V.mm(body(pitch, roll, yaw), M)));
        }
    }

    private final Model[] models = new Model[8];
    private Model best;

    AttitudeFusion() {
        int k = 0;
        for (int sr = -1; sr <= 1; sr += 2)
            for (int sp = -1; sp <= 1; sp += 2)
                for (int sy = -1; sy <= 1; sy += 2) models[k++] = new Model(sr, sp, sy);
    }

    /** A marker pose (world -> camera R) and the flight controller's attitude at about the same moment. */
    void observe(double[] R, double pitch, double roll, double yaw) {
        double[] C = V.tr(R);
        Model b = null;
        for (Model m : models) {
            m.observe(C, pitch, roll, yaw);
            if (b == null || m.residual < b.residual) b = m;
        }
        best = b != null && b.samples >= MIN_SAMPLES && b.residual < MAX_RESIDUAL_DEG ? b : null;
    }

    boolean ready() { return best != null; }

    /** Residual of the best model in degrees (how well the attitude explains the markers). */
    double residual() {
        double r = Double.MAX_VALUE;
        for (Model m : models) r = Math.min(r, m.residual);
        return r;
    }

    /** World -> camera rotation for this attitude, or null until the fit is good. */
    double[] cameraR(double pitch, double roll, double yaw) {
        Model b = best;
        return b == null ? null : V.tr(b.camera(pitch, roll, yaw));
    }

    /** Camera uptilt learnt (degrees), NaN until ready. */
    double tiltDeg() {
        Model b = best;
        if (b == null) return Double.NaN;
        double[] z = {b.M[2], b.M[5], b.M[8]};                     // camera z (forward) in the body
        return Math.toDegrees(Math.atan2(-z[2], Math.hypot(z[0], z[1])));
    }

    static double[] mount(double tiltDeg) {
        double t = Math.toRadians(tiltDeg), c = Math.cos(t), s = Math.sin(t);
        // columns: camera x (right), y (down), z (forward) in body axes (x forward, y right, z down)
        return new double[]{0, s, c, 1, 0, 0, 0, c, -s};
    }

    static double[] rotX(double a) { double c = Math.cos(a), s = Math.sin(a); return new double[]{1, 0, 0, 0, c, -s, 0, s, c}; }
    static double[] rotY(double a) { double c = Math.cos(a), s = Math.sin(a); return new double[]{c, 0, s, 0, 1, 0, -s, 0, c}; }
    static double[] rotZ(double a) { double c = Math.cos(a), s = Math.sin(a); return new double[]{c, -s, 0, s, c, 0, 0, 0, 1}; }
    static double wrap(double a) { while (a > Math.PI) a -= 2 * Math.PI; while (a < -Math.PI) a += 2 * Math.PI; return a; }
}
