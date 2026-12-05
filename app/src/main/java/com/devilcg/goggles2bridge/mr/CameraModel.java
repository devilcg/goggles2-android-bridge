// SPDX-License-Identifier: GPL-3.0-or-later
// Pinhole camera with OpenCV's distortion model (k1, k2, p1, p2, k3). Pixels: x right, y down, origin top-left.
// Without a calibration the focal length comes from a horizontal field of view, like mr_gates.py.
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.List;

public final class CameraModel {
    public final int width, height;
    public final double fx, fy, cx, cy;
    public final double[] dist;          // k1, k2, p1, p2, k3

    public CameraModel(int width, int height, double fx, double fy, double cx, double cy, double[] dist) {
        this.width = width; this.height = height;
        this.fx = fx; this.fy = fy; this.cx = cx; this.cy = cy;
        this.dist = dist == null ? new double[5] : dist;
    }

    public static CameraModel fromHfov(int width, int height, double hfovDeg) {
        double f = (width / 2.0) / Math.tan(Math.toRadians(hfovDeg) / 2);
        return new CameraModel(width, height, f, f, width / 2.0, height / 2.0, null);
    }

    /** Camera-frame point -> pixel (z must be > 0). */
    public double[] toPixel(double[] p) {
        double x = p[0] / p[2], y = p[1] / p[2];
        double k1 = dist[0], k2 = dist[1], p1 = dist[2], p2 = dist[3], k3 = dist.length > 4 ? dist[4] : 0;
        double r2 = x * x + y * y, radial = 1 + k1 * r2 + k2 * r2 * r2 + k3 * r2 * r2 * r2;
        double xd = x * radial + 2 * p1 * x * y + p2 * (r2 + 2 * x * x);
        double yd = y * radial + p1 * (r2 + 2 * y * y) + 2 * p2 * x * y;
        return new double[]{fx * xd + cx, fy * yd + cy};
    }

    /** World point -> pixel for pose (R, t) (world -> camera), or null when behind the camera. */
    public double[] project(Pose pose, double[] world) {
        double[] p = V.add(V.mv(pose.R, world), pose.t);
        return p[2] <= 0.01 ? null : toPixel(p);
    }

    /** Polygon clipped against the near plane, in pixels; null when less than a triangle is in front. */
    public List<double[]> projectPoly(Pose pose, double[][] pts, double near) {
        int n = pts.length;
        double[][] cam = new double[n][];
        for (int i = 0; i < n; i++) cam[i] = V.add(V.mv(pose.R, pts[i]), pose.t);
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double[] a = cam[i], b = cam[(i + 1) % n];
            if (a[2] >= near) out.add(a);
            if ((a[2] >= near) != (b[2] >= near)) {
                double k = (near - a[2]) / (b[2] - a[2]);
                out.add(V.add(a, V.mul(V.sub(b, a), k)));
            }
        }
        if (out.size() < 3) return null;
        List<double[]> px = new ArrayList<>(out.size());
        for (double[] p : out) px.add(toPixel(p));
        return px;
    }

    /** RMS reprojection error (pixels) of world points against detected pixels. */
    public double reprojError(Pose pose, double[][] world, double[][] img) {
        double sum = 0;
        for (int i = 0; i < world.length; i++) {
            double[] p = V.add(V.mv(pose.R, world[i]), pose.t);
            if (p[2] <= 1e-6) return Double.MAX_VALUE;
            double[] q = toPixel(p);
            double dx = q[0] - img[i][0], dy = q[1] - img[i][1];
            sum += dx * dx + dy * dy;
        }
        return Math.sqrt(sum / world.length);
    }
}
