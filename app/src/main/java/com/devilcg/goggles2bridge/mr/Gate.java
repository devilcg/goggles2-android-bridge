// SPDX-License-Identifier: GPL-3.0-or-later
// One virtual gate: a square frame standing on the floor (or raised by z0), facing +y turned by yaw.
package com.devilcg.goggles2bridge.mr;

public final class Gate {
    final double[] c, u, n;
    final double w, h, t;
    boolean passed;
    private Double lastSide;

    Gate(Course.GateSpec s, double scale) {
        c = new double[]{s.x * scale, s.y * scale, s.z0 * scale};
        u = V.rotZ(s.yaw, new double[]{1, 0, 0});
        n = V.rotZ(s.yaw, new double[]{0, 1, 0});
        w = s.w * scale;
        h = s.h * scale;
        t = s.t * scale;
    }

    public boolean passed() { return passed; }
    public double[] centre() { return c; }

    double[] corner(double s, double z) { return V.add(V.add(c, V.mul(u, s)), new double[]{0, 0, z}); }

    /** Four quads making the frame: two posts, top bar, bottom bar (world points). */
    double[][][] bars() {
        double w2 = w / 2;
        return new double[][][]{
                {corner(-w2 - t, 0), corner(-w2, 0), corner(-w2, h + t), corner(-w2 - t, h + t)},
                {corner(w2, 0), corner(w2 + t, 0), corner(w2 + t, h + t), corner(w2, h + t)},
                {corner(-w2, h), corner(w2, h), corner(w2, h + t), corner(-w2, h + t)},
                {corner(-w2, 0), corner(w2, 0), corner(w2, t), corner(-w2, t)}};
    }

    /** True once, when the camera crosses the gate plane inside the opening (either direction). */
    boolean checkPass(double[] cam) {
        double[] d = V.sub(cam, c);
        double side = V.dot(d, n);
        boolean crossed = lastSide != null && (lastSide < 0) != (side < 0);
        lastSide = side;
        if (crossed && Math.abs(V.dot(d, u)) < w / 2 && d[2] > 0 && d[2] < h) {
            passed = true;
            return true;
        }
        return false;
    }
}
