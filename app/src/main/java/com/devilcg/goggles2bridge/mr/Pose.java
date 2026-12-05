// SPDX-License-Identifier: GPL-3.0-or-later
// Camera pose: world -> camera, X_cam = R X_world + t. R row-major.
package com.devilcg.goggles2bridge.mr;

public final class Pose {
    static final double SMOOTH = 0.45;     // 0 = frozen, 1 = no smoothing (per frame, adaptive below)

    public final double[] R, t;

    public Pose(double[] R, double[] t) { this.R = R; this.t = t; }

    public static Pose fromRvec(double[] rvec, double[] tvec) { return new Pose(V.rodrigues(rvec), tvec.clone()); }

    /** Camera centre in the world. */
    public double[] position() { return V.mul(V.mtv(R, t), -1); }

    /** Distance from the camera to a world point. */
    public double distanceTo(double[] world) { return V.norm(V.add(V.mv(R, world), t)); }

    /** Blends {@code next} into this pose: jitter is damped, fast moves follow at once (mr_gates.py _smooth). */
    public Pose smoothTo(Pose next) {
        double[] camNew = next.position(), camOld = position();
        double jump = V.norm(V.sub(camNew, camOld)) / Math.max(V.norm(camOld), 1e-6);
        double a = Math.min(1.0, SMOOTH + 2.0 * jump);
        double[] q0 = V.quat(R), q1 = V.quat(next.R);
        if (q0[0] * q1[0] + q0[1] * q1[1] + q0[2] * q1[2] + q0[3] * q1[3] < 0)
            q1 = new double[]{-q1[0], -q1[1], -q1[2], -q1[3]};
        double[] q = V.normalize4(new double[]{(1 - a) * q0[0] + a * q1[0], (1 - a) * q0[1] + a * q1[1],
                (1 - a) * q0[2] + a * q1[2], (1 - a) * q0[3] + a * q1[3]});
        double[] Rs = V.rotm(q);
        double[] cam = V.add(V.mul(camOld, 1 - a), V.mul(camNew, a));
        return new Pose(Rs, V.mul(V.mv(Rs, cam), -1));
    }
}
