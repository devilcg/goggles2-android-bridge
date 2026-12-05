// SPDX-License-Identifier: GPL-3.0-or-later
// MR gates (from bangguseok-drone-ar, mr_gates.py): a course is printed ArUco markers at known places plus virtual
// gates. World frame: metres, x right, y forward, z up, floor at z = 0. Plain Java (no Android) so it is unit-tested.
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Course {
    /** One printed marker: ArUco id, black-square size (m), centre, lying on the floor or standing like a wall. */
    public static final class Marker {
        public final int id;
        public final double size, yaw;
        public final double[] pos;
        public final boolean wall;

        public Marker(int id, double size, double[] pos, boolean wall, double yaw) {
            this.id = id; this.size = size; this.pos = pos; this.wall = wall; this.yaw = yaw;
        }
    }

    /** One gate as the course file has it. */
    public static final class GateSpec {
        public final double x, y, z0, yaw, w, h, t;

        public GateSpec(double x, double y, double z0, double yaw, double w, double h, double t) {
            this.x = x; this.y = y; this.z0 = z0; this.yaw = yaw; this.w = w; this.h = h; this.t = t;
        }

        /** {@code t} <= 0: frame thickness 15 % of the width, like mr_gates.py. */
        public GateSpec(double x, double y, double z0, double yaw, double w, double h) {
            this(x, y, z0, yaw, w, h, w * 0.15);
        }
    }

    public final String name, title, level, note;
    public final double scale;
    final Map<Integer, double[][]> markers = new LinkedHashMap<>();   // id -> world corners TL, TR, BR, BL
    final List<Marker> markerList;
    final List<GateSpec> gateSpecs;
    List<Gate> gates;

    public Course(String name, String title, String level, String note, List<Marker> markers, List<GateSpec> gates, double scale) {
        this.name = name;
        this.title = title == null ? name : title;
        this.level = level == null ? "" : level;
        this.note = note == null ? "" : note;
        this.scale = scale;
        this.markerList = Collections.unmodifiableList(new ArrayList<>(markers));
        this.gateSpecs = Collections.unmodifiableList(new ArrayList<>(gates));
        for (Marker m : markers) this.markers.put(m.id, corners(m, scale));
        restart();
    }

    public List<Marker> markerList() { return markerList; }
    public List<Gate> gates() { return gates; }
    public double[][] markerCorners(int id) { return markers.get(id); }
    public boolean hasMarker(int id) { return markers.containsKey(id); }

    /** All gates back to not passed. */
    public void restart() {
        List<Gate> g = new ArrayList<>();
        for (GateSpec s : gateSpecs) g.add(new Gate(s, scale));
        gates = g;
    }

    /** World corners of a marker in ArUco order (TL, TR, BR, BL). Floor: top edge toward +y (turned by yaw).
     *  Wall: upright, facing -y (toward a camera at the start), turned by yaw. The printed size is never scaled. */
    static double[][] corners(Marker m, double scale) {
        double[] c = V.mul(m.pos, scale);
        double s = m.size / 2;
        double[] ux = V.rotZ(m.yaw, new double[]{1, 0, 0});
        double[] uy = m.wall ? new double[]{0, 0, 1} : V.rotZ(m.yaw, new double[]{0, 1, 0});
        return new double[][]{
                V.add(c, V.add(V.mul(ux, -s), V.mul(uy, s))),
                V.add(c, V.add(V.mul(ux, s), V.mul(uy, s))),
                V.add(c, V.add(V.mul(ux, s), V.mul(uy, -s))),
                V.add(c, V.add(V.mul(ux, -s), V.mul(uy, -s)))};
    }
}
