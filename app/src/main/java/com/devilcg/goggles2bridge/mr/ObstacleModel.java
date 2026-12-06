// SPDX-License-Identifier: GPL-3.0-or-later
// What an obstacle looks like at a moment, as the gates' primitives (lines with a width, polygons): drawn every frame
// because they move. Red and white for danger, a soft glow, a floor shadow.
package com.devilcg.goggles2bridge.mr;

import java.util.List;

public final class ObstacleModel {
    private ObstacleModel() {}

    static final float[] RED = {1f, 0.22f, 0.3f, 1f}, WHITE = {0.96f, 0.96f, 0.95f, 1f}, POST = {0.24f, 0.24f, 0.27f, 1f},
            SHADOW = {0f, 0f, 0f, 0.28f}, AMBER = {1f, 0.6f, 0.1f, 0.42f};

    public static void build(Obstacle o, double t, List<GateModel.Prim> out) {
        switch (o.type) {
            case "bar": bar(o, t, out); break;
            case "wall": wall(o, t, out); break;
            default: laser(o, t, out); break;
        }
    }

    private static void line(List<GateModel.Prim> out, double[] a, double[] b, double w, float[] c, float glow) {
        out.add(new GateModel.Prim(GateModel.Prim.LINE, new double[][]{a, b}, c, w, glow, false));
    }

    private static void bar(Obstacle o, double t, List<GateModel.Prim> out) {
        double[][] e = o.bar(t);
        double[] hub = {o.base[0], o.base[1], o.zc};
        out.add(new GateModel.Prim(GateModel.Prim.SHADOW, disc(o.base, 0.12), SHADOW, 0, 0, true));
        line(out, o.base, hub, 0.035, POST, 0);                      // the post
        // striped arm: 6 pieces red / white, glowing red
        for (int k = 0; k < 6; k++) {
            double[] a = lerp(e[0], e[1], k / 6.0), b = lerp(e[0], e[1], (k + 1) / 6.0);
            line(out, a, b, 0.055, k % 2 == 0 ? RED : WHITE, k % 2 == 0 ? 0.6f : 0);
        }
        line(out, V.add(hub, new double[]{0, 0, -0.04}), V.add(hub, new double[]{0, 0, 0.04}), 0.09, POST, 0);
    }

    private static void wall(Obstacle o, double t, List<GateModel.Prim> out) {
        double zb = o.wallBottom(t), h = Obstacle.WALL_H, w = o.size / 2;
        double[] c = o.base;
        double[] l0 = V.add(c, V.mul(o.u, -w)), r0 = V.add(c, V.mul(o.u, w));
        out.add(new GateModel.Prim(GateModel.Prim.SHADOW, new double[][]{
                V.add(l0, V.mul(o.n, -0.06)), V.add(r0, V.mul(o.n, -0.06)), V.add(r0, V.mul(o.n, 0.06)), V.add(l0, V.mul(o.n, 0.06))},
                SHADOW, 0, 0, true));
        // rails on both sides, floor to the top of the travel
        double top = o.zc + Obstacle.WALL_AMP + h / 2 + 0.05;
        line(out, l0, V.add(l0, new double[]{0, 0, top}), 0.03, POST, 0);
        line(out, r0, V.add(r0, new double[]{0, 0, top}), 0.03, POST, 0);
        double[] bl = V.add(l0, new double[]{0, 0, zb}), br = V.add(r0, new double[]{0, 0, zb}),
                tr = V.add(r0, new double[]{0, 0, zb + h}), tl = V.add(l0, new double[]{0, 0, zb + h});
        out.add(new GateModel.Prim(GateModel.Prim.POLY, new double[][]{bl, br, tr, tl}, AMBER, 0, 0, true));
        // hazard stripes and a glowing edge
        for (int k = 0; k < 5; k++) {
            double f = (k + 0.5) / 5;
            double[] a = lerp(bl, br, f - 0.08), b = lerp(tl, tr, f + 0.08);
            line(out, a, b, 0.03, k % 2 == 0 ? new float[]{0.1f, 0.1f, 0.1f, 0.8f} : new float[]{1f, 0.85f, 0.2f, 0.9f}, 0);
        }
        double[][] edge = {bl, br, tr, tl};
        for (int k = 0; k < 4; k++) line(out, edge[k], edge[(k + 1) % 4], 0.025, RED, 0.8f);
    }

    private static void laser(Obstacle o, double t, List<GateModel.Prim> out) {
        int st = o.laser(t);
        double w = o.size / 2, h = Obstacle.LASER_H;
        double[] l0 = V.add(o.base, V.mul(o.u, -w)), r0 = V.add(o.base, V.mul(o.u, w));
        line(out, l0, V.add(l0, new double[]{0, 0, h + 0.05}), 0.04, POST, 0);
        line(out, r0, V.add(r0, new double[]{0, 0, h + 0.05}), 0.04, POST, 0);
        for (double[] p : new double[][]{l0, r0}) {                    // emitter lights on the posts
            float on = st == 2 ? 1f : st == 1 && ((long) (t * 8)) % 2 == 0 ? 0.8f : 0.15f;
            line(out, V.add(p, new double[]{0, 0, h - 0.02}), V.add(p, new double[]{0, 0, h + 0.04}), 0.06,
                    new float[]{1f, 0.2f, 0.25f, on}, on);
        }
        if (st == 0) return;
        boolean blink = st == 1;
        if (blink && ((long) (t * 8)) % 2 == 1) return;
        int beams = 7;
        float a = blink ? 0.45f : 1f;
        for (int k = 0; k < beams; k++) {
            double f = (k + 0.5) / beams;
            double[] b0 = lerp(l0, r0, f), b1 = V.add(b0, new double[]{0, 0, h});
            line(out, b0, b1, 0.012, new float[]{1f, 0.15f, 0.2f, a}, 1f);
        }
        for (double z : new double[]{0.25, 0.6, 0.95})                // a few cross beams
            line(out, V.add(l0, new double[]{0, 0, z}), V.add(r0, new double[]{0, 0, z}), 0.01, new float[]{1f, 0.15f, 0.2f, a * 0.8f}, 1f);
    }

    private static double[] lerp(double[] a, double[] b, double k) { return V.add(a, V.mul(V.sub(b, a), k)); }

    private static double[][] disc(double[] c, double r) {
        double[][] p = new double[12][];
        for (int i = 0; i < 12; i++) {
            double a = 2 * Math.PI * i / 12;
            p[i] = new double[]{c[0] + Math.cos(a) * r, c[1] + Math.sin(a) * r, 0.002};
        }
        return p;
    }
}
