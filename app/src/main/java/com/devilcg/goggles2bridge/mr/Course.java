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

    /** One gate as the course file has it. {@code type}: ring (pole ring), small (checker ring), cube, double
     *  (hexagon with a square on top), flag (fly around it), hex / square (LED gates), frame (the old square frame:
     *  z0, w, h). {@code zc}, {@code size}: NaN = the type's default. */
    public static final class GateSpec {
        public final String type, take;
        public final double x, y, z0, yaw, w, h, t, zc, size;

        public GateSpec(String type, double x, double y, double yaw, double zc, double size, double z0, double w, double h,
                        String take) {
            this.type = type == null ? "frame" : type;
            this.x = x; this.y = y; this.yaw = yaw; this.zc = zc; this.size = size;
            this.z0 = z0; this.w = w; this.h = h; this.t = w * 0.15;
            this.take = take == null ? "top" : take;
        }

        /** A typed gate with its default height and size. */
        public GateSpec(String type, double x, double y, double yaw) {
            this(type, x, y, yaw, Double.NaN, Double.NaN, 0, 0.5, 0.5, null);
        }

        /** The old square frame (mr_gates.py): bottom at z0, w wide, h high. */
        public GateSpec(double x, double y, double z0, double yaw, double w, double h) {
            this("frame", x, y, yaw, Double.NaN, Double.NaN, z0, w, h, null);
        }
    }

    public final String name, title, level, note;
    public final double scale;
    final Map<Integer, double[][]> markers = new java.util.concurrent.ConcurrentHashMap<>();   // id -> world corners TL, TR, BR, BL
    private final Map<Integer, double[][]> planned = new LinkedHashMap<>();
    private volatile int measured;
    final List<Marker> markerList;
    final List<GateSpec> gateSpecs;
    final List<Obstacle.Spec> obstacleSpecs = new ArrayList<>();
    private List<Obstacle> obstacles = new ArrayList<>();
    /** Gold and silver lap times for the stars (s), NaN = from the track length. */
    public double gold = Double.NaN, silver = Double.NaN;
    /** Changes when gates are added while flying (hover-to-place): views rebuild. */
    public volatile int version;
    final List<double[]> line;          // racing line waypoints (x, y, z), may be empty
    List<Gate> gates;

    public Course(String name, String title, String level, String note, List<Marker> markers, List<GateSpec> gates, double scale) {
        this(name, title, level, note, markers, gates, null, scale);
    }

    public Course(String name, String title, String level, String note, List<Marker> markers, List<GateSpec> gates,
                  List<double[]> line, double scale) {
        this.name = name;
        this.title = title == null ? name : title;
        this.level = level == null ? "" : level;
        this.note = note == null ? "" : note;
        this.scale = scale;
        this.markerList = Collections.unmodifiableList(new ArrayList<>(markers));
        this.gateSpecs = java.util.Collections.synchronizedList(new ArrayList<>(gates));
        List<double[]> l = new ArrayList<>();
        if (line != null) for (double[] p : line) l.add(V.mul(p, scale));
        this.line = Collections.unmodifiableList(l);
        for (Marker m : markers) this.planned.put(m.id, corners(m, scale));
        this.markers.putAll(planned);
        restart();
    }

    public List<Marker> markerList() { return markerList; }
    public List<Gate> gates() { return gates; }

    public List<Obstacle> obstacles() { return obstacles; }

    public List<Obstacle.Spec> obstacleSpecs() { return new ArrayList<>(obstacleSpecs); }

    public List<GateSpec> gateSpecs() { synchronized (gateSpecs) { return new ArrayList<>(gateSpecs); } }

    /** The course's obstacles (from the file or the editor). */
    public void setObstacles(List<Obstacle.Spec> specs) {
        obstacleSpecs.clear();
        obstacleSpecs.addAll(specs);
        List<Obstacle> o = new ArrayList<>();
        for (Obstacle.Spec s : specs) o.add(new Obstacle(s));
        obstacles = o;
        version++;
    }

    /** A gate added while flying (it goes last, before the finish). The lap starts over. */
    public void addGate(GateSpec s) {
        gateSpecs.add(s);
        restart();
        version++;
    }

    /** Every gate gone (a course laid out from scratch by hovering): the next one placed is the start. */
    public void clearGates() {
        gateSpecs.clear();
        restart();
        version++;
    }

    public void addObstacle(Obstacle.Spec s) {
        List<Obstacle.Spec> l = new ArrayList<>(obstacleSpecs);
        l.add(s);
        setObstacles(l);
    }

    public boolean removeLastObstacle() {
        if (obstacleSpecs.isEmpty()) return false;
        List<Obstacle.Spec> l = new ArrayList<>(obstacleSpecs);
        l.remove(l.size() - 1);
        setObstacles(l);
        return true;
    }

    /** Takes back the last gate added (never the start). */
    public boolean removeLastGate() {
        synchronized (gateSpecs) {
            if (gateSpecs.isEmpty()) return false;
            gateSpecs.remove(gateSpecs.size() - 1);
        }
        restart();
        version++;
        return true;
    }
    /** Racing line waypoints from the course file (scaled), or empty. */
    public List<double[]> line() { return line; }
    public double[][] markerCorners(int id) { return markers.get(id); }
    public boolean hasMarker(int id) { return markers.containsKey(id); }

    /** Use measured marker corners (MarkerMap) instead of the plan; extra markers join the course. */
    public void useMeasured(Map<Integer, double[][]> m) {
        markers.clear();
        markers.putAll(planned);
        markers.putAll(m);
        measured = m.size();
    }

    /** Back to the planned marker places. */
    public void usePlan() {
        markers.clear();
        markers.putAll(planned);
        measured = 0;
    }

    /** Markers placed by a measurement (0: the plan). */
    public int measured() { return measured; }

    /** All gates back to not passed. */
    public void restart() {
        List<Gate> g = new ArrayList<>();
        synchronized (gateSpecs) { for (GateSpec s : gateSpecs) g.add(new Gate(s, scale)); }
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
