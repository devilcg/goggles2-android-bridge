// SPDX-License-Identifier: GPL-3.0-or-later
// Measures where the printed markers really are. Walk the room with the camera: every picture with two or more
// markers gives their relative placement; these are averaged per pair (outliers dropped), joined into one map from a
// well-seen marker, relaxed around loops, then fitted onto the course plan (Horn's method on all corners) so the
// gates land where the markers roughly are. Markers that are not in the course file (any other id of the same
// dictionary) join the map too and help tracking. Pure Java: unit-tested.
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

public final class MarkerMap {
    static final int MIN_SAMPLES = 5;           // per pair before it joins the map
    static final double MAX_ROT_DEG = 8, MAX_MOVE = 0.06;   // an observation this far off the pair's mean is dropped

    /** A pair's relative placement: marker b in marker a's frame, averaged. */
    static final class Edge {
        final int a, b;
        final double[] q = new double[4], t = new double[3];
        int n;
        Edge(int a, int b) { this.a = a; this.b = b; }

        double[] R() { return V.rotm(V.normalize4(q)); }
        double[] tm() { return V.mul(t, 1.0 / n); }

        boolean add(double[] R, double[] tv) {
            double[] qq = V.quat(R);
            if (n >= 3) {                          // outlier check against the mean so far
                double[] Rm = R();
                double ang = Math.toDegrees(V.norm(V.rotvec(V.mm(V.tr(Rm), R))));
                double d = V.norm(V.sub(tv, tm()));
                if (ang > MAX_ROT_DEG || d > MAX_MOVE + 0.05 * V.norm(tm())) return false;
            }
            double s = q[0] * qq[0] + q[1] * qq[1] + q[2] * qq[2] + q[3] * qq[3] < 0 ? -1 : 1;
            for (int k = 0; k < 4; k++) q[k] += s * qq[k];
            for (int k = 0; k < 3; k++) t[k] += tv[k];
            n++;
            return true;
        }
    }

    /** The result: every mapped marker's world corners (ArUco order), and how far each moved from the plan. */
    public static final class Result {
        public final Map<Integer, double[][]> corners;
        public final Map<Integer, Double> offPlan;    // course markers: metres between plan and measurement
        public final double fitError;                  // rms over the course markers' corners, metres
        Result(Map<Integer, double[][]> c, Map<Integer, Double> o, double e) { corners = c; offPlan = o; fitError = e; }
    }

    private final Map<Integer, double[][]> plan = new TreeMap<>();   // course markers: id -> planned world corners
    private final Map<Integer, Double> sizes = new HashMap<>();
    private final double defaultSize;
    private final Map<Long, Edge> edges = new HashMap<>();
    private final TreeSet<Integer> seenIds = new TreeSet<>();
    public int frames, used;

    public MarkerMap(Course course) {
        double d = 0.2;
        for (Course.Marker m : course.markerList()) {
            plan.put(m.id, Course.corners(m, course.scale));
            sizes.put(m.id, m.size);
            d = m.size;
        }
        defaultSize = course.markerList().isEmpty() ? d : course.markerList().get(0).size;
    }

    /** Printed size of marker {@code id}: the course's, or the first marker's for extra markers. */
    public double size(int id) { Double s = sizes.get(id); return s != null ? s : defaultSize; }

    public boolean inCourse(int id) { return plan.containsKey(id); }

    /** One picture: the markers seen, each as its pose in the camera (x_cam = R x_marker + t, marker frame: x right,
     *  y up the printed square, z out of the paper). */
    public synchronized void add(int[] ids, double[][] R, double[][] t) {
        frames++;
        for (int id : ids) seenIds.add(id);
        if (ids.length < 2) return;
        boolean any = false;
        for (int i = 0; i < ids.length; i++)
            for (int j = 0; j < ids.length; j++) {
                if (ids[i] >= ids[j]) continue;
                double[] Rij = V.mm(V.tr(R[i]), R[j]);
                double[] tij = V.mtv(R[i], V.sub(t[j], t[i]));
                long k = key(ids[i], ids[j]);
                final int a = ids[i], b = ids[j];
                Edge e = edges.computeIfAbsent(k, x -> new Edge(a, b));
                any |= e.add(Rij, tij);
            }
        if (any) used++;
    }

    private static long key(int a, int b) { return ((long) a << 32) | (b & 0xffffffffL); }

    // ---------------------------------------------------------------- progress

    /** Markers joined to the map so far (through pairs seen often enough), from the best start marker. */
    public synchronized TreeSet<Integer> connected() {
        Map<Integer, double[][]> poses = tree();
        return poses == null ? new TreeSet<>() : new TreeSet<>(poses.keySet());
    }

    public synchronized TreeSet<Integer> seen() { return new TreeSet<>(seenIds); }

    /** Course markers not joined yet. */
    public synchronized List<Integer> missing() {
        TreeSet<Integer> c = connected();
        List<Integer> m = new ArrayList<>();
        for (int id : plan.keySet()) if (!c.contains(id)) m.add(id);
        return m;
    }

    public synchronized int pairs() {
        int n = 0;
        for (Edge e : edges.values()) if (e.n >= MIN_SAMPLES) n++;
        return n;
    }

    /** True when every course marker is joined (a course of one marker needs nothing measured). */
    public synchronized boolean complete() { return plan.size() > 0 && missing().isEmpty() && (plan.size() > 1 || pairs() > 0); }

    // ---------------------------------------------------------------- solve

    /** Poses (R, t packed as 12 numbers) of the markers joined to the root, in the root's frame. */
    private Map<Integer, double[][]> tree() {
        Map<Integer, List<Edge>> adj = new HashMap<>();
        Map<Integer, Integer> weight = new HashMap<>();
        for (Edge e : edges.values()) {
            if (e.n < MIN_SAMPLES) continue;
            adj.computeIfAbsent(e.a, x -> new ArrayList<>()).add(e);
            adj.computeIfAbsent(e.b, x -> new ArrayList<>()).add(e);
            weight.merge(e.a, e.n, Integer::sum);
            weight.merge(e.b, e.n, Integer::sum);
        }
        if (adj.isEmpty()) return null;
        int root = -1, best = -1;
        for (Map.Entry<Integer, Integer> w : weight.entrySet()) {      // a course marker with the most views
            int score = w.getValue() + (plan.containsKey(w.getKey()) ? 1_000_000 : 0);
            if (score > best) { best = score; root = w.getKey(); }
        }
        // Prim: grow along the pairs seen most
        Map<Integer, double[][]> pose = new TreeMap<>();
        pose.put(root, new double[][]{{1, 0, 0, 0, 1, 0, 0, 0, 1}, {0, 0, 0}});
        while (true) {
            Edge pick = null;
            int bestN = -1;
            for (int id : pose.keySet())
                for (Edge e : adj.getOrDefault(id, new ArrayList<>())) {
                    int other = e.a == id ? e.b : e.a;
                    if (pose.containsKey(other) || e.n <= bestN) continue;
                    pick = e;
                    bestN = e.n;
                }
            if (pick == null) break;
            boolean fromA = pose.containsKey(pick.a);
            int from = fromA ? pick.a : pick.b, to = fromA ? pick.b : pick.a;
            pose.put(to, compose(pose.get(from), relative(pick, from)));
        }
        return pose;
    }

    /** Pose of the other marker of {@code e} in marker {@code from}'s frame. */
    private static double[][] relative(Edge e, int from) {
        double[] R = e.R(), t = e.tm();
        if (from == e.a) return new double[][]{R, t};
        double[] Rt = V.tr(R);
        return new double[][]{Rt, V.mul(V.mv(Rt, t), -1)};
    }

    /** world <- a <- b */
    private static double[][] compose(double[][] a, double[][] b) {
        return new double[][]{V.mm(a[0], b[0]), V.add(V.mv(a[0], b[1]), a[1])};
    }

    /** The measured map fitted onto the course plan; null if no course marker is joined yet. */
    public synchronized Result solve() {
        Map<Integer, double[][]> pose = tree();
        if (pose == null) return null;
        relax(pose, 30);
        Map<Integer, double[][]> local = new TreeMap<>();
        for (Map.Entry<Integer, double[][]> e : pose.entrySet()) local.put(e.getKey(), cornersOf(e.getValue(), size(e.getKey())));
        List<double[]> from = new ArrayList<>(), to = new ArrayList<>();
        for (Map.Entry<Integer, double[][]> e : local.entrySet()) {
            double[][] p = plan.get(e.getKey());
            if (p == null) continue;
            for (int k = 0; k < 4; k++) { from.add(e.getValue()[k]); to.add(p[k]); }
        }
        if (from.isEmpty()) return null;
        double[][] fit = horn(from, to);
        Map<Integer, double[][]> world = new TreeMap<>();
        for (Map.Entry<Integer, double[][]> e : local.entrySet()) {
            double[][] w = new double[4][];
            for (int k = 0; k < 4; k++) w[k] = V.add(V.mv(fit[0], e.getValue()[k]), fit[1]);
            world.put(e.getKey(), w);
        }
        Map<Integer, Double> off = new TreeMap<>();
        double se = 0;
        int n = 0;
        for (Map.Entry<Integer, double[][]> e : world.entrySet()) {
            double[][] p = plan.get(e.getKey());
            if (p == null) continue;
            double[] a = centre(e.getValue()), b = centre(p);
            off.put(e.getKey(), V.norm(V.sub(a, b)));
            for (int k = 0; k < 4; k++) { double d = V.norm(V.sub(e.getValue()[k], p[k])); se += d * d; n++; }
        }
        return new Result(world, off, Math.sqrt(se / Math.max(n, 1)));
    }

    /** Loops: every marker but the root moves toward the average its pairs predict for it. */
    private void relax(Map<Integer, double[][]> pose, int iters) {
        int root = pose.keySet().iterator().next();
        for (Map.Entry<Integer, double[][]> e : pose.entrySet())
            if (e.getValue()[1][0] == 0 && e.getValue()[1][1] == 0 && e.getValue()[1][2] == 0) { root = e.getKey(); break; }
        for (int it = 0; it < iters; it++) {
            for (int id : pose.keySet()) {
                if (id == root) continue;
                double[] q = new double[4], t = new double[3], q0 = V.quat(pose.get(id)[0]);
                double w = 0;
                for (Edge e : edges.values()) {
                    if (e.n < MIN_SAMPLES || (e.a != id && e.b != id)) continue;
                    int other = e.a == id ? e.b : e.a;
                    double[][] po = pose.get(other);
                    if (po == null) continue;
                    double[][] p = compose(po, relative(e, other));
                    double[] qq = V.quat(p[0]);
                    double s = q0[0] * qq[0] + q0[1] * qq[1] + q0[2] * qq[2] + q0[3] * qq[3] < 0 ? -1 : 1;
                    for (int k = 0; k < 4; k++) q[k] += s * e.n * qq[k];
                    for (int k = 0; k < 3; k++) t[k] += e.n * p[1][k];
                    w += e.n;
                }
                if (w > 0) pose.put(id, new double[][]{V.rotm(V.normalize4(q)), V.mul(t, 1 / w)});
            }
        }
    }

    static double[][] cornersOf(double[][] pose, double size) {
        double s = size / 2;
        double[][] loc = {{-s, s, 0}, {s, s, 0}, {s, -s, 0}, {-s, -s, 0}};
        double[][] c = new double[4][];
        for (int k = 0; k < 4; k++) c[k] = V.add(V.mv(pose[0], loc[k]), pose[1]);
        return c;
    }

    static double[] centre(double[][] c) {
        double[] m = new double[3];
        for (double[] p : c) m = V.add(m, p);
        return V.mul(m, 0.25);
    }

    /** Rigid fit (rotation, translation) taking {@code a} onto {@code b}: Horn's quaternion method. */
    static double[][] horn(List<double[]> a, List<double[]> b) {
        int n = a.size();
        double[] ca = new double[3], cb = new double[3];
        for (int i = 0; i < n; i++) { ca = V.add(ca, a.get(i)); cb = V.add(cb, b.get(i)); }
        ca = V.mul(ca, 1.0 / n);
        cb = V.mul(cb, 1.0 / n);
        double[][] S = new double[3][3];
        for (int i = 0; i < n; i++) {
            double[] p = V.sub(a.get(i), ca), q = V.sub(b.get(i), cb);
            for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) S[r][c] += p[r] * q[c];
        }
        double sxx = S[0][0], sxy = S[0][1], sxz = S[0][2], syx = S[1][0], syy = S[1][1], syz = S[1][2],
                szx = S[2][0], szy = S[2][1], szz = S[2][2];
        double[][] N = {
                {sxx + syy + szz, syz - szy, szx - sxz, sxy - syx},
                {syz - szy, sxx - syy - szz, sxy + syx, szx + sxz},
                {szx - sxz, sxy + syx, -sxx + syy - szz, syz + szy},
                {sxy - syx, szx + sxz, syz + szy, -sxx - syy + szz}};
        double[] q = topEigen(N);
        double[] R = V.rotm(q);                         // q = (w, x, y, z)
        return new double[][]{R, V.sub(cb, V.mv(R, ca))};
    }

    /** Eigenvector of the largest eigenvalue of a symmetric 4x4 (Jacobi rotations). */
    static double[] topEigen(double[][] A0) {
        double[][] A = new double[4][4], E = new double[4][4];
        for (int i = 0; i < 4; i++) { A[i] = A0[i].clone(); E[i][i] = 1; }
        for (int sweep = 0; sweep < 60; sweep++) {
            double off = 0;
            for (int p = 0; p < 4; p++) for (int r = p + 1; r < 4; r++) off += A[p][r] * A[p][r];
            if (off < 1e-24) break;
            for (int p = 0; p < 4; p++)
                for (int r = p + 1; r < 4; r++) {
                    if (Math.abs(A[p][r]) < 1e-30) continue;
                    double th = (A[r][r] - A[p][p]) / (2 * A[p][r]);
                    double t = Math.signum(th) / (Math.abs(th) + Math.sqrt(th * th + 1));
                    if (th == 0) t = 1;
                    double c = 1 / Math.sqrt(t * t + 1), s = t * c;
                    for (int k = 0; k < 4; k++) {
                        double akp = A[k][p], akr = A[k][r];
                        A[k][p] = c * akp - s * akr;
                        A[k][r] = s * akp + c * akr;
                    }
                    for (int k = 0; k < 4; k++) {
                        double apk = A[p][k], ark = A[r][k];
                        A[p][k] = c * apk - s * ark;
                        A[r][k] = s * apk + c * ark;
                    }
                    for (int k = 0; k < 4; k++) {
                        double ekp = E[k][p], ekr = E[k][r];
                        E[k][p] = c * ekp - s * ekr;
                        E[k][r] = s * ekp + c * ekr;
                    }
                }
        }
        int best = 0;
        for (int i = 1; i < 4; i++) if (A[i][i] > A[best][best]) best = i;
        return V.normalize4(new double[]{E[0][best], E[1][best], E[2][best], E[3][best]});
    }

    // ---------------------------------------------------------------- saved form: one marker per line, id then 12 numbers

    public static String save(Map<Integer, double[][]> corners) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Integer, double[][]> e : corners.entrySet()) {
            b.append(e.getKey());
            for (double[] p : e.getValue()) for (double v : p) b.append(' ').append(String.format(Locale.US, "%.4f", v));
            b.append('\n');
        }
        return b.toString();
    }

    public static Map<Integer, double[][]> load(String text) {
        Map<Integer, double[][]> m = new TreeMap<>();
        if (text == null) return m;
        for (String line : text.split("\n")) {
            String[] s = line.trim().split("\\s+");
            if (s.length != 13) continue;
            try {
                double[][] c = new double[4][3];
                for (int k = 0; k < 12; k++) c[k / 3][k % 3] = Double.parseDouble(s[k + 1]);
                m.put(Integer.parseInt(s[0]), c);
            } catch (NumberFormatException ignored) {
                // skip the line
            }
        }
        return m;
    }
}
