// SPDX-License-Identifier: GPL-3.0-or-later
// Things to fly around, not through: a spinning bar, a wall sliding up and down, a laser curtain that switches on and
// off. Each moves on the game clock; touching one costs 2 s (and the combo). World frame as the gates: metres, z up.
// Pure Java (unit-tested); ObstacleModel draws them.
package com.devilcg.goggles2bridge.mr;

public final class Obstacle {
    public static final String[] TYPES = {"bar", "wall", "laser"};
    public static final String[] LABELS = {"Spinning bar", "Moving wall", "Laser curtain"};
    public static final String[] LABELS_KO = {"회전 바", "움직이는 벽", "레이저 커튼"};

    /** As the course file has it; NaN = the type's default. */
    public static final class Spec {
        public final String type;
        public final double x, y, yaw, zc, size, speed;
        public Spec(String type, double x, double y, double yaw, double zc, double size, double speed) {
            this.type = type; this.x = x; this.y = y; this.yaw = yaw; this.zc = zc; this.size = size; this.speed = speed;
        }
    }

    public final String type;
    public final double[] base, u, n;      // floor point, across, facing (like a gate)
    public final double zc, size, speed;   // bar: height, length, deg/s; wall: mid height, width, period s; laser: -, width, period s
    static final double BAR_R = 0.11, WALL_H = 0.34, WALL_AMP = 0.28, WALL_T = 0.08, LASER_H = 1.1, LASER_ON = 0.6;
    private Double lastSide;
    double lastHit = -1e9;

    public Obstacle(Spec s) {
        type = s.type;
        base = new double[]{s.x, s.y, 0};
        u = V.rotZ(s.yaw, new double[]{1, 0, 0});
        n = V.rotZ(s.yaw, new double[]{0, 1, 0});
        switch (type) {
            case "bar": zc = d(s.zc, 0.45); size = d(s.size, 0.9); speed = d(s.speed, 70); break;
            case "wall": zc = d(s.zc, 0.45); size = d(s.size, 0.7); speed = d(s.speed, 3.0); break;
            default: zc = d(s.zc, LASER_H / 2); size = d(s.size, 0.8); speed = d(s.speed, 2.5); break;
        }
    }

    private static double d(double v, double def) { return Double.isNaN(v) ? def : v; }

    // ---------------------------------------------------------------- motion

    /** Bar: its two ends at time t. */
    public double[][] bar(double t) {
        double a = Math.toRadians(speed * t);
        double[] dir = V.add(V.mul(u, Math.cos(a)), V.mul(n, Math.sin(a)));
        double[] c = {base[0], base[1], zc};
        return new double[][]{V.add(c, V.mul(dir, -size / 2)), V.add(c, V.mul(dir, size / 2))};
    }

    /** Wall: the bottom of the panel at time t (it slides between zc - amp and zc + amp, centred). */
    public double wallBottom(double t) {
        return Math.max(0, zc - WALL_H / 2 + WALL_AMP * Math.sin(2 * Math.PI * t / speed));
    }

    /** Laser: 0 off, 1 warning (blinks just before), 2 on. */
    public int laser(double t) {
        double ph = (t % speed + speed) % speed / speed;
        if (ph < LASER_ON) return 2;
        if (ph > 0.88) return 1;
        return 0;
    }

    // ---------------------------------------------------------------- touching

    /** Is the camera touching it at time t? Updates the laser's crossing side every call. */
    boolean touches(double[] cam, double t) {
        double[] d = V.sub(cam, base);
        double across = V.dot(d, u), along = V.dot(d, n);
        switch (type) {
            case "bar": {
                double[][] e = bar(t);
                return segDist(cam, e[0], e[1]) < BAR_R;
            }
            case "wall": {
                double zb = wallBottom(t);
                return Math.abs(along) < WALL_T && Math.abs(across) < size / 2 && cam[2] > zb && cam[2] < zb + WALL_H;
            }
            default: {
                boolean crossed = lastSide != null && (lastSide < 0) != (along < 0);
                lastSide = along;
                return crossed && laser(t) == 2 && Math.abs(across) < size / 2 && cam[2] > 0 && cam[2] < LASER_H;
            }
        }
    }

    static double segDist(double[] p, double[] a, double[] b) {
        double[] ab = V.sub(b, a);
        double l2 = V.dot(ab, ab);
        double k = l2 < 1e-12 ? 0 : Math.max(0, Math.min(1, V.dot(V.sub(p, a), ab) / l2));
        return V.norm(V.sub(p, V.add(a, V.mul(ab, k))));
    }
}
