// SPDX-License-Identifier: GPL-3.0-or-later
// The racing line: a closed Catmull-Rom curve through the course's waypoints (or through the gates when the course
// has none), sampled every few centimetres, and where each gate sits on it.
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.List;

public final class Track {
    static final double STEP = 0.12;          // metres between dots

    public final double[][] pts;              // dots along the line
    public final int[] gateAt;                // index of the dot nearest each gate's opening
    public final double length;

    public Track(Course course) {
        List<double[]> way = new ArrayList<>(course.line());
        if (way.size() < 3) {
            way.clear();
            for (Gate g : course.gates()) way.add(g.centre());
        }
        List<double[]> dense = new ArrayList<>();
        int n = way.size();
        if (n >= 2) {
            for (int i = 0; i < n; i++) {
                double[] p0 = way.get((i + n - 1) % n), p1 = way.get(i), p2 = way.get((i + 1) % n), p3 = way.get((i + 2) % n);
                for (int k = 0; k < 24; k++) dense.add(catmull(p0, p1, p2, p3, k / 24.0));
            }
        }
        // resample evenly
        List<double[]> even = new ArrayList<>();
        double len = 0, carry = 0;
        for (int i = 0; i < dense.size(); i++) {
            double[] a = dense.get(i), b = dense.get((i + 1) % dense.size());
            double d = V.norm(V.sub(b, a));
            double s = carry;
            while (s < d) {
                even.add(V.add(a, V.mul(V.sub(b, a), s / d)));
                s += STEP;
            }
            carry = s - d;
            len += d;
        }
        pts = even.toArray(new double[0][]);
        length = len;
        List<Gate> gates = course.gates();
        gateAt = new int[gates.size()];
        for (int gi = 0; gi < gates.size(); gi++) {
            double[] c = gates.get(gi).centre();
            double best = Double.MAX_VALUE;
            for (int i = 0; i < pts.length; i++) {
                double dx = pts[i][0] - c[0], dy = pts[i][1] - c[1];
                double d = dx * dx + dy * dy;
                if (d < best) { best = d; gateAt[gi] = i; }
            }
        }
    }

    /** Is dot {@code i} on the leg from gate {@code from} to gate {@code to} (going forward, wrapping)? */
    public boolean onLeg(int i, int from, int to) {
        if (pts.length == 0 || from < 0 || to < 0) return false;
        int a = gateAt[from], b = gateAt[to];
        if (a == b) return false;
        return a < b ? i >= a && i <= b : i >= a || i <= b;
    }

    private static double[] catmull(double[] p0, double[] p1, double[] p2, double[] p3, double s) {
        double[] r = new double[3];
        for (int i = 0; i < 3; i++)
            r[i] = 0.5 * ((2 * p1[i]) + (-p0[i] + p2[i]) * s + (2 * p0[i] - 5 * p1[i] + 4 * p2[i] - p3[i]) * s * s
                    + (-p0[i] + 3 * p1[i] - 3 * p2[i] + p3[i]) * s * s * s);
        return r;
    }
}
