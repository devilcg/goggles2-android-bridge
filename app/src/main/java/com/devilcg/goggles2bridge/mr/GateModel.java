// SPDX-License-Identifier: GPL-3.0-or-later
// The 3D look of each gate type as simple pieces in world coordinates, drawn by MrRenderer: flat polygons (fabric
// bands, flags, stands), lines with a width in metres (poles, LED tubes; "glow" ones get a neon halo) and floor
// shadows. State colours: the next gate glows cyan, passed gates turn green and fade.
package com.devilcg.goggles2bridge.mr;

import java.util.List;

public final class GateModel {
    private GateModel() { }

    public static final int UPCOMING = 0, NEXT = 1, PASSED = 2;

    /** One piece. */
    public static final class Prim {
        public static final int POLY = 0, LINE = 1, SHADOW = 2;
        public final int kind;
        public final double[][] pts;
        public final float[] rgba;
        public final double width;      // LINE: metres
        public final float glow;        // LINE: 0 = plain, 1 = neon
        public final boolean closed;

        Prim(int kind, double[][] pts, float[] rgba, double width, float glow, boolean closed) {
            this.kind = kind; this.pts = pts; this.rgba = rgba; this.width = width; this.glow = glow; this.closed = closed;
        }

        /** A neon line (effects). */
        static Prim neon(double[][] pts, float[] rgba, double width) { return new Prim(LINE, pts, rgba, width, 1f, true); }
    }

    // colours (r, g, b)
    static final float[] RED = rgb(0xE53935), WHITE = rgb(0xF4F4F2), DARK = rgb(0x2A2A2E), BLACK = rgb(0x18181B),
            CYAN = rgb(0x00E5FF), GREEN = rgb(0x2EE59D), AMBER = rgb(0xFFB347), ICE = rgb(0xAFC4F0),
            MAGENTA = rgb(0xFF3DA8), VIOLET = rgb(0x8A5CFF), GOLD = rgb(0xFFD166);

    static float[] rgb(int c) { return new float[]{((c >> 16) & 255) / 255f, ((c >> 8) & 255) / 255f, (c & 255) / 255f}; }

    private static float[] c(float[] rgb, float a) { return new float[]{rgb[0], rgb[1], rgb[2], a}; }

    /** Adds the pieces of {@code g} in {@code state} to {@code out}. */
    public static void build(Gate g, int state, List<Prim> out) {
        Builder b = new Builder(g, state, out);
        switch (g.type) {
            case "ring": b.ring(); break;
            case "small": b.small(); break;
            case "cube": b.cube(); break;
            case "double": b.dbl(); break;
            case "flag": b.flag(); break;
            case "hex": b.led(hexagon(g.size / 2), g.zc, AMBER, true); break;
            case "square": b.led(roundRect(g.size, g.size), g.zc, ICE, true); break;
            default: b.led(roundRect(g.w, g.h), g.zc, ICE, true); break;       // frame
        }
    }

    private static final class Builder {
        final Gate g;
        final int state;
        final List<Prim> out;
        final float a;            // passed gates fade
        final double K;           // the gate's size against the kit's default: poles, bands and tubes grow with it

        Builder(Gate g, int state, List<Prim> out) {
            this.g = g; this.state = state; this.out = out;
            this.K = g.k;
            this.a = state == PASSED ? 0.5f : 1f;
        }

        double[] at(double s, double z, double o) {
            return new double[]{g.base[0] + g.u[0] * s + g.n[0] * o, g.base[1] + g.u[1] * s + g.n[1] * o, z};
        }

        void poly(float[] col, double[]... pts) { out.add(new Prim(Prim.POLY, pts, c(col, a), 0, 0, true)); }

        void line(float[] col, double width, double[] p0, double[] p1) {
            out.add(new Prim(Prim.LINE, new double[][]{p0, p1}, c(col, a), width, 0, false));
        }

        void neon(float[] col, double width, double[][] loop, boolean closed) {
            float[] cc = state == NEXT ? CYAN : state == PASSED ? GREEN : col;
            out.add(new Prim(Prim.LINE, loop, c(cc, a), width, state == NEXT ? 1.4f : state == PASSED ? 0.4f : 1f, closed));
        }

        void shadow(double rx, double ry) {
            int k = 28;
            double[][] p = new double[k][];
            for (int i = 0; i < k; i++) {
                double t = 2 * Math.PI * i / k;
                p[i] = at(rx * Math.cos(t), 0.002, ry * Math.sin(t));
            }
            out.add(new Prim(Prim.SHADOW, p, new float[]{0, 0, 0, 0.28f * a}, 0, 0, true));
        }

        /** A flat band between two outlines (superellipse exponent p: 2 circle, 4 rounded square), coloured per segment. */
        void band(double zc, double outer, double inner, double p, double offset, int segs, java.util.function.IntFunction<float[]> colour,
                  boolean faceAlongU) {
            double[][] o = new double[segs + 1][], i = new double[segs + 1][];
            for (int k = 0; k <= segs; k++) {
                double t = 2 * Math.PI * k / segs;
                double[] so = superellipse(outer, p, t), si = superellipse(inner, p, t);
                o[k] = faceAlongU ? at(so[0], zc + so[1], offset) : at(offset, zc + so[1], so[0]);
                i[k] = faceAlongU ? at(si[0], zc + si[1], offset) : at(offset, zc + si[1], si[0]);
            }
            for (int k = 0; k < segs; k++) poly(colour.apply(k), o[k], o[k + 1], i[k + 1], i[k]);
            for (int k = 0; k < segs; k++) {
                line(BLACK, 0.005 * K, o[k], o[k + 1]);
                line(BLACK, 0.005 * K, i[k], i[k + 1]);
            }
            if (state == NEXT) {
                double[][] glow = new double[segs][];
                for (int k = 0; k < segs; k++) {
                    double t = 2 * Math.PI * k / segs;
                    double[] so = superellipse(outer + 0.012 * K, p, t);
                    glow[k] = faceAlongU ? at(so[0], zc + so[1], offset) : at(offset, zc + so[1], so[0]);
                }
                out.add(new Prim(Prim.LINE, glow, c(CYAN, 1f), 0.012 * K, 1.4f, true));
            }
        }

        float[] racing(int k, int n) {      // red blocks top, bottom and sides, white between
            double d = (k + 0.5) / n * 360;
            for (double c0 : new double[]{0, 90, 180, 270, 360}) if (Math.abs(d - c0) < 18) return RED;
            return WHITE;
        }

        float[] stripes(int k, int n) {
            double d = (k + 0.5) / n * 360;
            for (double c0 : new double[]{45, 135, 225, 315}) if (Math.abs(d - c0) < 20) return RED;
            return WHITE;
        }

        void ring() {
            double R = g.size / 2, zc = g.zc;
            shadow(R + 0.07 * K, 0.06 * K);
            for (int s = -1; s <= 1; s += 2) {
                line(DARK, 0.012 * K, at(s * (R + 0.015 * K), 0, 0), at(s * (R + 0.015 * K), zc + 0.12 * K, 0));
                line(DARK, 0.01 * K, at(s * (R + 0.015 * K), 0.005 * K, -0.08 * K), at(s * (R + 0.015 * K), 0.005 * K, 0.08 * K));
                poly(BLACK, at(s * R, zc - 0.12 * K, 0), at(s * (R + 0.03 * K), zc - 0.12 * K, 0), at(s * (R + 0.03 * K), zc + 0.12 * K, 0),
                        at(s * R, zc + 0.12 * K, 0));
            }
            band(zc, R, R - 0.06 * K, 2, 0, 48, k -> racing(k, 48), true);
        }

        void small() {
            double R = g.size / 2, zc = g.zc;
            shadow(R + 0.03 * K, 0.05 * K);
            poly(BLACK, at(-0.07 * K, 0.003 * K, -0.04 * K), at(0.07 * K, 0.003 * K, -0.04 * K), at(0.07 * K, 0.04 * K, 0.04 * K), at(-0.07 * K, 0.04 * K, 0.04 * K));
            if (zc - R > 0.04 * K) line(DARK, 0.012 * K, at(0, 0, 0), at(0, zc - R, 0));
            band(zc, R, R - 0.03 * K, 2, 0, 36, k -> k % 2 == 0 ? RED : WHITE, true);
        }

        void cube() {
            double hs = g.size / 2, zc = g.zc;
            shadow(hs + 0.1 * K, hs + 0.1 * K);
            for (int sx = -1; sx <= 1; sx += 2)
                for (int sy = -1; sy <= 1; sy += 2) line(DARK, 0.01 * K, at(sx * hs, 0, sy * hs), at(sx * hs, zc + 0.2 * K, sy * hs));
            band(zc, hs, hs - 0.055 * K, 4, -hs, 40, k -> stripes(k, 40), true);      // back, front (along u)
            band(zc, hs, hs - 0.055 * K, 4, hs, 40, k -> stripes(k, 40), true);
            band(zc, hs, hs - 0.055 * K, 4, -hs, 40, k -> stripes(k, 40), false);     // sides (along n)
            band(zc, hs, hs - 0.055 * K, 4, hs, 40, k -> stripes(k, 40), false);
        }

        void led(double[][] outline, double zc, float[] col, boolean stand) {
            double bottom = Double.MAX_VALUE, half = 0;
            double[][] loop = new double[outline.length][];
            for (int i = 0; i < outline.length; i++) {
                loop[i] = at(outline[i][0], zc + outline[i][1], 0);
                bottom = Math.min(bottom, zc + outline[i][1]);
                half = Math.max(half, Math.abs(outline[i][0]));
            }
            if (stand) {
                shadow(half * 1.05, 0.08 * K);
                poly(BLACK, at(-0.08 * K, 0.003 * K, -0.05 * K), at(0.08 * K, 0.003 * K, -0.05 * K), at(0.08 * K, 0.04 * K, 0.05 * K), at(-0.08 * K, 0.04 * K, 0.05 * K));
                if (bottom > 0.05 * K) line(DARK, 0.014 * K, at(0, 0.04 * K, 0), at(0, bottom, 0));
            }
            neon(col, 0.03 * K, loop, true);
        }

        void dbl() {
            led(hexagon(g.hexR), g.zc, MAGENTA, true);
            double top = g.zc + g.hexR * 0.87;
            line(BLACK, 0.012 * K, at(-0.06 * K, top - 0.02 * K, 0), at(-0.06 * K, top + 0.05 * K, 0));
            line(BLACK, 0.012 * K, at(0.06 * K, top - 0.02 * K, 0), at(0.06 * K, top + 0.05 * K, 0));
            led(roundRect(g.size, g.size), g.zcTop, VIOLET, false);
        }

        void flag() {
            double top = g.zc;
            line(DARK, 0.01 * K, at(-0.12 * K, 0.005 * K, 0), at(0.12 * K, 0.005 * K, 0));
            line(DARK, 0.01 * K, at(0, 0.005 * K, -0.12 * K), at(0, 0.005 * K, 0.12 * K));
            line(DARK, 0.011 * K, at(0, 0, 0), at(0, top, 0));
            double[][] f = new double[12][];
            f[0] = at(0, top, 0);
            for (int k = 0; k <= 10; k++)
                f[k + 1] = at(-(0.16 * K * Math.sin(Math.PI * k / 10) + 0.02 * K * k / 10), top - 0.5 * K * k / 10, 0);
            poly(RED, f);
            poly(WHITE, at(0, top - 0.06 * K, 0), at(-0.11 * K, top - 0.16 * K, 0), at(-0.11 * K, top - 0.3 * K, 0), at(0, top - 0.36 * K, 0));
            // the way round: a dashed arc on the floor on the pass side (+u), cyan when it is next
            float[] col = state == NEXT ? CYAN : GOLD;
            double r = Math.min(0.5 * K, g.size * 0.4);
            for (int k = 0; k < 14; k++) {
                double t0 = Math.toRadians(-100 + k * 20), t1 = t0 + Math.toRadians(11);
                out.add(new Prim(Prim.LINE, new double[][]{at(r * Math.cos(t0), 0.004, r * Math.sin(t0)),
                        at(r * Math.cos(t1), 0.004, r * Math.sin(t1))}, c(col, a), 0.012 * K, state == NEXT ? 1.4f : 0.8f, false));
            }
        }
    }

    static double[] superellipse(double r, double p, double t) {
        double co = Math.cos(t), si = Math.sin(t);
        return new double[]{r * Math.signum(co) * Math.pow(Math.abs(co), 2 / p), r * Math.signum(si) * Math.pow(Math.abs(si), 2 / p)};
    }

    /** Hexagon with flat top and bottom (points left and right), rounded corners; (s, z) around the centre. */
    static double[][] hexagon(double r) {
        double[][] v = new double[6][];
        for (int i = 0; i < 6; i++) v[i] = new double[]{r * Math.cos(Math.toRadians(60 * i)), r * Math.sin(Math.toRadians(60 * i))};
        return rounded(v, r * 0.18, 6);
    }

    static double[][] roundRect(double w, double h) {
        double x = w / 2, y = h / 2;
        return rounded(new double[][]{{-x, -y}, {x, -y}, {x, y}, {-x, y}}, Math.min(w, h) * 0.2, 8);
    }

    /** Polygon with each corner replaced by a quadratic curve of {@code n} points. */
    static double[][] rounded(double[][] p, double r, int n) {
        int k = p.length;
        double[][] out = new double[k * n][];
        for (int i = 0; i < k; i++) {
            double[] a = p[(i + k - 1) % k], b = p[i], c = p[(i + 1) % k];
            double la = Math.hypot(a[0] - b[0], a[1] - b[1]), lc = Math.hypot(c[0] - b[0], c[1] - b[1]);
            double[] p1 = {b[0] + (a[0] - b[0]) / la * r, b[1] + (a[1] - b[1]) / la * r};
            double[] p2 = {b[0] + (c[0] - b[0]) / lc * r, b[1] + (c[1] - b[1]) / lc * r};
            for (int j = 0; j < n; j++) {
                double s = j / (double) (n - 1);
                out[i * n + j] = new double[]{(1 - s) * (1 - s) * p1[0] + 2 * (1 - s) * s * b[0] + s * s * p2[0],
                        (1 - s) * (1 - s) * p1[1] + 2 * (1 - s) * s * b[1] + s * s * p2[1]};
            }
        }
        return out;
    }
}
