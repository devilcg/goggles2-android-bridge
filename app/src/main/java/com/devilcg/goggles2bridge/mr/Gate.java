// SPDX-License-Identifier: GPL-3.0-or-later
// One virtual gate of a course. Types (the AERORUSH gate kit): ring (pole ring), small (checker ring), cube,
// double (hexagon with a square on top: take the top), flag (fly around it), hex / square (LED gates), and frame
// (mr_gates.py's square frame). Each type has an opening; a pass is the camera crossing the gate plane inside it.
package com.devilcg.goggles2bridge.mr;

public final class Gate {
    public final String type;
    final double[] base, u, n;     // base: on the floor under the gate centre
    final double zc, size, w, h;   // centre height, main size (m); w, h for frame / square
    final double hexR, zcTop;      // double: hexagon radius, centre height of the top square
    final double k;                // size against the kit's default (bands, poles, stands and tubes scale with it)
    final boolean anyFrame;        // double: the hexagon counts too
    boolean passed;
    private Double lastSide;

    Gate(Course.GateSpec s, double scale) {
        type = s.type;
        base = new double[]{s.x * scale, s.y * scale, 0};
        u = V.rotZ(s.yaw, new double[]{1, 0, 0});
        n = V.rotZ(s.yaw, new double[]{0, 1, 0});
        double defSize, defZc;
        switch (type) {
            case "ring": defSize = 0.54; defZc = 0.62; break;
            case "small": defSize = 0.38; defZc = 0.23; break;
            case "cube": defSize = 0.52; defZc = 0.42; break;
            case "double": defSize = 0.46; defZc = 0.27; break;
            case "flag": defSize = 1.0; defZc = 0.95; break;
            case "hex": defSize = 0.60; defZc = 0.33; break;
            case "square": defSize = 0.50; defZc = 0.36; break;
            default: defSize = s.w; defZc = s.z0 + s.h / 2; break;       // frame
        }
        size = (Double.isNaN(s.size) ? defSize : s.size) * scale;
        zc = (Double.isNaN(s.zc) ? defZc : s.zc) * scale;
        if ("frame".equals(type)) { w = s.w * scale; h = s.h * scale; }
        else { w = size; h = size; }
        k = "flag".equals(type) ? zc / 0.95 : "frame".equals(type) ? Math.max(w, h) / 0.5 : size / defSize;
        hexR = 0.26 * size / 0.46;
        zcTop = zc + hexR * 0.87 + size / 2 + 0.03 * k;
        anyFrame = "any".equals(s.take);
    }

    public boolean passed() { return passed; }

    /** The middle of the opening (the top square for a double, the pole top for a flag). */
    public double[] centre() {
        if ("double".equals(type)) return new double[]{base[0], base[1], zcTop};
        if ("flag".equals(type)) return V.add(base, V.add(V.mul(u, size / 2), new double[]{0, 0, 0.5}));
        return new double[]{base[0], base[1], zc};
    }

    /** Highest point, for labels above the gate. */
    public double top() {
        switch (type) {
            case "ring": return zc + size / 2 + 0.12 * k;
            case "double": return zcTop + size / 2 + 0.05 * k;
            case "flag": return zc + 0.08 * k;
            case "hex": return zc + size / 2 * 0.87 + 0.05 * k;
            case "cube": return zc + size / 2 + 0.2 * k;
            default: return zc + h / 2 + 0.05 * k;
        }
    }

    /** Is (s across, z height) inside the opening? s from the gate centre line, z from the floor. */
    boolean inOpening(double s, double z) {
        switch (type) {
            case "ring": return circle(s, z - zc, size / 2 - 0.06 * k);
            case "small": return circle(s, z - zc, size / 2 - 0.03 * k);
            case "hex": return circle(s, z - zc, size / 2 * 0.86);
            case "cube": return Math.abs(s) < size / 2 - 0.055 * k && Math.abs(z - zc) < size / 2 - 0.055 * k;
            case "double":
                if (Math.abs(s) < size / 2 - 0.03 * k && Math.abs(z - zcTop) < size / 2 - 0.03 * k) return true;
                return anyFrame && circle(s, z - zc, hexR * 0.86);
            case "flag": return s > 0.05 * k && s < size && z > 0 && z < 1.7 * zc;
            default: return Math.abs(s) < w / 2 && Math.abs(z - zc) < h / 2;
        }
    }

    private static boolean circle(double s, double dz, double r) { return s * s + dz * dz < r * r; }

    /** Did the camera cross the gate plane inside the opening since the last call (either direction)? Updates the
     *  side every call, so gates close together still see their crossing. */
    boolean crossed(double[] cam) {
        double[] d = V.sub(cam, base);
        double side = V.dot(d, n);
        boolean crossed = lastSide != null && (lastSide < 0) != (side < 0);
        lastSide = side;
        return crossed && inOpening(V.dot(d, u), cam[2]);
    }

    /** True once, when the camera crosses the gate plane inside the opening (either direction). */
    boolean checkPass(double[] cam) {
        if (!crossed(cam)) return false;
        passed = true;
        return true;
    }

    void resetCrossing() { lastSide = null; }

    /** How far from the middle of the opening the camera is: 0 dead centre, 1 at the edge (NaN for a flag). */
    double offCentre(double[] cam) {
        double[] d = V.sub(cam, base);
        double s = V.dot(d, u);
        switch (type) {
            case "flag": return Double.NaN;
            case "double": return Math.max(Math.abs(s), Math.abs(cam[2] - zcTop)) / (size / 2);
            case "cube": case "square": return Math.max(Math.abs(s), Math.abs(cam[2] - zc)) / (size / 2);
            case "frame": return Math.max(Math.abs(s) / (w / 2), Math.abs(cam[2] - zc) / (h / 2));
            default: return Math.hypot(s, cam[2] - zc) / (size / 2);
        }
    }

    /** The gate's main size (m) and its facing, for effects. */
    public double size() { return "frame".equals(type) ? Math.max(w, h) : size; }
    public double[] normal() { return n.clone(); }
    public double[] across() { return u.clone(); }
}
