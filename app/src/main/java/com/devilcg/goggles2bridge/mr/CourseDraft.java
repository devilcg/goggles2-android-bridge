// SPDX-License-Identifier: GPL-3.0-or-later
// A course being edited on the phone: floor markers and gates on a top view, in the course file format (the same JSON
// as bangguseok-drone-ar/courses). Pure Java so it is unit-tested; the editor view draws and changes it.
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class CourseDraft {
    public static final String[] TYPES = {"ring", "small", "cube", "double", "flag", "hex", "square"};
    public static final String[] TYPE_LABELS = {"Pole ring", "Checker ring", "Cube", "Double (top)", "Flag (round it)",
            "LED hexagon", "LED square"};
    public static final String[] TYPE_LABELS_KO = {"폴 링", "체커 링", "큐브", "더블 (위쪽)", "깃발 (돌기)", "LED 육각", "LED 사각"};

    public static final class M {
        public int id;
        public double x, y, yaw, size;
        public boolean wall;
        public double z;
        M(int id, double x, double y, double z, double yaw, double size, boolean wall) {
            this.id = id; this.x = x; this.y = y; this.z = z; this.yaw = yaw; this.size = size; this.wall = wall;
        }
    }

    public static final class G {
        public String type;
        public double x, y, yaw, zc = Double.NaN;      // zc NaN: the type's height
        G(String type, double x, double y, double yaw) { this.type = type; this.x = x; this.y = y; this.yaw = yaw; }

        /** Centre height in metres (the type's default unless changed). */
        public double height() {
            if (!Double.isNaN(zc)) return zc;
            Course.GateSpec s = new Course.GateSpec(type, x, y, yaw);
            return new Gate(s, 1).zc;
        }
    }

    /** An obstacle being edited. */
    public static final class O {
        public String type;
        public double x, y, yaw, zc = Double.NaN, size = Double.NaN, speed = Double.NaN;
        O(String type, double x, double y, double yaw) { this.type = type; this.x = x; this.y = y; this.yaw = yaw; }

        public Obstacle.Spec spec() { return new Obstacle.Spec(type, x, y, yaw, zc, size, speed); }

        /** Height of its middle (m): the type's default unless changed. */
        public double height() { return new Obstacle(spec()).zc; }
    }

    public static boolean isObstacle(String type) { return java.util.Arrays.asList(Obstacle.TYPES).contains(type); }

    public String name, title, level = "Custom", note = "";
    public final List<O> obstacles = new ArrayList<>();
    public final List<M> markers = new ArrayList<>();
    public final List<G> gates = new ArrayList<>();

    /** A new course: one 20 cm marker at the origin and a start ring in front of it. */
    public static CourseDraft blank(String name, String title) {
        CourseDraft d = new CourseDraft();
        d.name = name;
        d.title = title;
        d.markers.add(new M(0, 0, 0, 0, 0, 0.2, false));
        d.gates.add(new G("ring", 0, 0.8, 0));
        return d;
    }

    /** A copy of a course to edit; with {@code measured} corners (MarkerMap) the markers sit where they were measured
     *  (and measured extra markers are added), so gates can be placed around the room as it really is. */
    public static CourseDraft of(Course c, Map<Integer, double[][]> measured) {
        CourseDraft d = new CourseDraft();
        d.name = c.name;
        d.title = c.title;
        d.level = c.level.isEmpty() ? "Custom" : c.level;
        d.note = c.note;
        for (Course.Marker m : c.markerList())
            d.markers.add(new M(m.id, m.pos[0] * c.scale, m.pos[1] * c.scale, m.pos[2] * c.scale, m.yaw, m.size, m.wall));
        if (measured != null)
            for (Map.Entry<Integer, double[][]> e : measured.entrySet()) {
                double[][] k = e.getValue();
                double[] ctr = MarkerMap.centre(k);
                double[] ux = V.sub(k[1], k[0]);
                double size = V.norm(ux);
                double[] uy = V.sub(k[0], k[3]);
                boolean wall = Math.abs(uy[2]) > 0.7 * V.norm(uy);
                double yaw = Math.toDegrees(Math.atan2(ux[1], ux[0]));
                M m = d.marker(e.getKey());
                if (m == null) { m = new M(e.getKey(), 0, 0, 0, 0, size, wall); d.markers.add(m); }
                m.x = ctr[0]; m.y = ctr[1]; m.z = wall ? ctr[2] : 0; m.yaw = round(yaw, 1); m.wall = wall;
            }
        for (Obstacle.Spec s : c.obstacleSpecs()) {
            O o = new O(s.type, s.x * c.scale, s.y * c.scale, s.yaw);
            o.zc = s.zc; o.size = s.size; o.speed = s.speed;
            d.obstacles.add(o);
        }
        for (Course.GateSpec s : c.gateSpecs()) {
            String type = "frame".equals(s.type) ? "square" : s.type;      // the old frames become LED squares
            G g = new G(type, s.x * c.scale, s.y * c.scale, s.yaw);
            if (!Double.isNaN(s.zc)) g.zc = s.zc * c.scale;
            else if ("frame".equals(s.type)) g.zc = (s.z0 + s.h / 2) * c.scale;
            d.gates.add(g);
        }
        return d;
    }

    /** The course as it would load (for the racing line and the gate shapes). */
    public Course toCourse() {
        List<Course.Marker> ms = new ArrayList<>();
        for (M m : markers) ms.add(new Course.Marker(m.id, m.size, new double[]{m.x, m.y, m.wall ? m.z : 0}, m.wall, m.yaw));
        List<Course.GateSpec> gs = new ArrayList<>();
        for (G g : gates) gs.add(new Course.GateSpec(g.type, g.x, g.y, g.yaw, g.zc, Double.NaN, 0, 0.5, 0.5, null));
        Course c = new Course(name, title, level, note, ms, gs, 1.0);
        List<Obstacle.Spec> os = new ArrayList<>();
        for (O o : obstacles) os.add(o.spec());
        c.setObstacles(os);
        return c;
    }

    public M marker(int id) {
        for (M m : markers) if (m.id == id) return m;
        return null;
    }

    /** The lowest marker id not used yet (0 to 49: ArUco 4x4_50). */
    public int freeMarkerId() {
        for (int i = 0; i < 50; i++) if (marker(i) == null) return i;
        return -1;
    }

    public M addMarker(double x, double y) {
        int id = freeMarkerId();
        if (id < 0) return null;
        double size = markers.isEmpty() ? 0.2 : markers.get(0).size;
        M m = new M(id, x, y, 0, 0, size, false);
        markers.add(m);
        return m;
    }

    public O addObstacle(String type, double x, double y) {
        O o = new O(type, x, y, 0);
        obstacles.add(o);
        return o;
    }

    /** A gate after {@code after} (or at the end with -1), facing along the course from the gate before it. */
    public G addGate(String type, double x, double y, int after) {
        int at = after < 0 || after >= gates.size() ? gates.size() : after + 1;
        G prev = at > 0 ? gates.get(at - 1) : null;
        double yaw = prev == null ? 0 : Math.toDegrees(Math.atan2(-(x - prev.x), y - prev.y));
        G g = new G(type, x, y, round(yaw, 15));
        gates.add(at, g);
        return g;
    }

    /** Turns every gate to face along the course (from the gate before toward the gate after). */
    public void faceAlongCourse() {
        int n = gates.size();
        if (n < 2) return;
        for (int i = 0; i < n; i++) {
            G a = gates.get((i + n - 1) % n), g = gates.get(i), b = gates.get((i + 1) % n);
            double dx = b.x - a.x, dy = b.y - a.y;
            g.yaw = round(Math.toDegrees(Math.atan2(-dx, dy)), 15);
        }
    }

    static double round(double v, double step) {
        double r = Math.round(v / step) * step;
        r = ((r % 360) + 540) % 360 - 180;
        return r == -180 ? 180 : r;
    }

    /** Problems that keep it from being flown, or an empty list. */
    public List<String> problems() {
        List<String> p = new ArrayList<>();
        if (markers.isEmpty()) p.add("Add at least one marker.");
        if (gates.size() < 2) p.add("Add at least two gates (the first is the start / finish).");
        for (int i = 0; i < gates.size(); i++)
            for (int j = i + 1; j < gates.size(); j++)
                if (Math.hypot(gates.get(i).x - gates.get(j).x, gates.get(i).y - gates.get(j).y) < 0.3)
                    p.add(String.format(Locale.US, "Gates %d and %d stand closer than 30 cm.", i, j));
        return p;
    }

    public String toJson() {
        StringBuilder b = new StringBuilder();
        b.append("{\n \"name\": ").append(q(name)).append(",\n \"title\": ").append(q(title))
                .append(",\n \"level\": ").append(q(level)).append(",\n \"note\": ").append(q(note))
                .append(",\n \"markers\": [");
        for (int i = 0; i < markers.size(); i++) {
            M m = markers.get(i);
            b.append(i == 0 ? "\n" : ",\n").append(String.format(Locale.US,
                    "  {\"id\": %d, \"size\": %.3f, \"pos\": [%.3f, %.3f, %.3f], \"plane\": \"%s\", \"yaw\": %.1f}",
                    m.id, m.size, m.x, m.y, m.wall ? m.z : 0, m.wall ? "wall" : "floor", m.yaw));
        }
        b.append("\n ],\n \"gates\": [");
        for (int i = 0; i < gates.size(); i++) {
            G g = gates.get(i);
            b.append(i == 0 ? "\n" : ",\n").append(String.format(Locale.US, "  {\"type\": \"%s\", \"pos\": [%.3f, %.3f], \"yaw\": %.1f",
                    g.type, g.x, g.y, g.yaw));
            if (!Double.isNaN(g.zc)) b.append(String.format(Locale.US, ", \"zc\": %.3f", g.zc));
            b.append('}');
        }
        b.append("\n ]");
        if (!obstacles.isEmpty()) {
            b.append(",\n \"obstacles\": [");
            for (int i = 0; i < obstacles.size(); i++) {
                O o = obstacles.get(i);
                b.append(i == 0 ? "\n" : ",\n").append(String.format(Locale.US, "  {\"type\": \"%s\", \"pos\": [%.3f, %.3f], \"yaw\": %.1f",
                        o.type, o.x, o.y, o.yaw));
                if (!Double.isNaN(o.zc)) b.append(String.format(Locale.US, ", \"zc\": %.3f", o.zc));
                if (!Double.isNaN(o.size)) b.append(String.format(Locale.US, ", \"size\": %.3f", o.size));
                if (!Double.isNaN(o.speed)) b.append(String.format(Locale.US, ", \"speed\": %.2f", o.speed));
                b.append('}');
            }
            b.append("\n ]");
        }
        b.append("\n}\n");
        return b.toString();
    }

    private static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char ch : (s == null ? "" : s).toCharArray()) {
            if (ch == '"' || ch == '\\') b.append('\\').append(ch);
            else if (ch == '\n') b.append("\\n");
            else if (ch < 0x20) b.append(' ');
            else b.append(ch);
        }
        return b.append('"').toString();
    }

    /** A file name for a title: my_ + letters and digits. */
    public static String slug(String title) {
        StringBuilder b = new StringBuilder("my_");
        for (char ch : title.toLowerCase(Locale.ROOT).toCharArray()) {
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')) b.append(ch);
            else if (b.charAt(b.length() - 1) != '_') b.append('_');
        }
        String s = b.toString().replaceAll("_+$", "");
        if (s.equals("my")) s = "my_course";
        return s.length() > 40 ? s.substring(0, 40) : s;
    }
}
