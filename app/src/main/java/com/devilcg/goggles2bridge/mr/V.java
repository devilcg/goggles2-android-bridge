// SPDX-License-Identifier: GPL-3.0-or-later
// Small 3D vector and 3x3 matrix helpers (row-major double[9]).
package com.devilcg.goggles2bridge.mr;

final class V {
    private V() { }

    static double[] add(double[] a, double[] b) { return new double[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]}; }
    static double[] sub(double[] a, double[] b) { return new double[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    static double[] mul(double[] a, double s) { return new double[]{a[0] * s, a[1] * s, a[2] * s}; }
    static double dot(double[] a, double[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    static double norm(double[] a) { return Math.sqrt(dot(a, a)); }

    static double[] rotZ(double deg, double[] v) {
        double a = Math.toRadians(deg), c = Math.cos(a), s = Math.sin(a);
        return new double[]{c * v[0] - s * v[1], s * v[0] + c * v[1], v[2]};
    }

    /** R v */
    static double[] mv(double[] R, double[] v) {
        return new double[]{R[0] * v[0] + R[1] * v[1] + R[2] * v[2],
                R[3] * v[0] + R[4] * v[1] + R[5] * v[2],
                R[6] * v[0] + R[7] * v[1] + R[8] * v[2]};
    }

    /** R^T v */
    static double[] mtv(double[] R, double[] v) {
        return new double[]{R[0] * v[0] + R[3] * v[1] + R[6] * v[2],
                R[1] * v[0] + R[4] * v[1] + R[7] * v[2],
                R[2] * v[0] + R[5] * v[1] + R[8] * v[2]};
    }

    /** A B (3x3, row-major). */
    static double[] mm(double[] A, double[] B) {
        double[] C = new double[9];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++) C[i * 3 + j] = A[i * 3] * B[j] + A[i * 3 + 1] * B[3 + j] + A[i * 3 + 2] * B[6 + j];
        return C;
    }

    static double[] tr(double[] A) { return new double[]{A[0], A[3], A[6], A[1], A[4], A[7], A[2], A[5], A[8]}; }

    /** Matrix -> rotation vector (axis * angle). */
    static double[] rotvec(double[] R) {
        double[] q = quat(R);
        if (q[0] < 0) q = new double[]{-q[0], -q[1], -q[2], -q[3]};
        double s = Math.sqrt(q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
        if (s < 1e-12) return new double[3];
        double angle = 2 * Math.atan2(s, q[0]);
        return new double[]{q[1] / s * angle, q[2] / s * angle, q[3] / s * angle};
    }

    /** Rotation vector (Rodrigues) -> matrix. */
    static double[] rodrigues(double[] r) {
        double th = norm(r);
        if (th < 1e-12) return new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1};
        double x = r[0] / th, y = r[1] / th, z = r[2] / th, c = Math.cos(th), s = Math.sin(th), C = 1 - c;
        return new double[]{c + x * x * C, x * y * C - z * s, x * z * C + y * s,
                y * x * C + z * s, c + y * y * C, y * z * C - x * s,
                z * x * C - y * s, z * y * C + x * s, c + z * z * C};
    }

    static double[] quat(double[] R) {
        double[] q = new double[4];
        double tr = R[0] + R[4] + R[8];
        if (tr > 0) {
            double s = Math.sqrt(tr + 1.0) * 2;
            q[0] = 0.25 * s;
            q[1] = (R[7] - R[5]) / s;
            q[2] = (R[2] - R[6]) / s;
            q[3] = (R[3] - R[1]) / s;
        } else {
            int i = R[0] >= R[4] && R[0] >= R[8] ? 0 : R[4] >= R[8] ? 1 : 2;
            int j = (i + 1) % 3, k = (i + 2) % 3;
            double s = Math.sqrt(1.0 + R[i * 4] - R[j * 4] - R[k * 4]) * 2;
            q[0] = (R[k * 3 + j] - R[j * 3 + k]) / s;
            q[1 + i] = 0.25 * s;
            q[1 + j] = (R[j * 3 + i] + R[i * 3 + j]) / s;
            q[1 + k] = (R[k * 3 + i] + R[i * 3 + k]) / s;
        }
        return normalize4(q);
    }

    static double[] normalize4(double[] q) {
        double n = Math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]);
        return new double[]{q[0] / n, q[1] / n, q[2] / n, q[3] / n};
    }

    static double[] rotm(double[] q) {
        double w = q[0], x = q[1], y = q[2], z = q[3];
        return new double[]{1 - 2 * (y * y + z * z), 2 * (x * y - z * w), 2 * (x * z + y * w),
                2 * (x * y + z * w), 1 - 2 * (x * x + z * z), 2 * (y * z - x * w),
                2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y)};
    }
}
