// SPDX-License-Identifier: GPL-3.0-or-later
// Course files from the app's assets (assets/courses, copied from bangguseok-drone-ar/courses: same format).
package com.devilcg.goggles2bridge.mr;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class CourseLoader {
    private CourseLoader() { }

    /** The pilot's own courses (made in the editor): files/courses/my_*.json, newest first. Then the built-in ones in
     *  the order of courses/index.json. */
    public static List<String> names(Context c) throws IOException, JSONException {
        List<String> out = new ArrayList<>(mine(c));
        JSONArray a = new JSONArray(read(c, "courses/index.json"));
        for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        return out;
    }

    public static List<String> mine(Context c) {
        List<String> out = new ArrayList<>();
        java.io.File[] f = dir(c).listFiles((d, n) -> n.startsWith("my_") && n.endsWith(".json"));
        if (f == null) return out;
        java.util.Arrays.sort(f, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
        for (java.io.File x : f) out.add(x.getName().substring(0, x.getName().length() - 5));
        return out;
    }

    public static boolean isMine(String name) { return name != null && name.startsWith("my_"); }

    static java.io.File dir(Context c) {
        java.io.File d = new java.io.File(c.getFilesDir(), "courses");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    public static Course load(Context c, String name) throws IOException, JSONException {
        if (isMine(name)) {
            byte[] b = java.nio.file.Files.readAllBytes(new java.io.File(dir(c), name + ".json").toPath());
            return parse(name, new String(b, StandardCharsets.UTF_8));
        }
        return parse(name, read(c, "courses/" + name + ".json"));
    }

    public static void save(Context c, String name, String json) throws IOException {
        java.io.File tmp = new java.io.File(dir(c), name + ".json.tmp"), f = new java.io.File(dir(c), name + ".json");
        java.nio.file.Files.write(tmp.toPath(), json.getBytes(StandardCharsets.UTF_8));
        if (!tmp.renameTo(f)) throw new IOException("could not save " + f);
    }

    public static boolean delete(Context c, String name) {
        return isMine(name) && new java.io.File(dir(c), name + ".json").delete();
    }

    public static Course parse(String name, String json) throws JSONException {
        JSONObject d = new JSONObject(json);
        List<Course.Marker> markers = new ArrayList<>();
        JSONArray ms = d.getJSONArray("markers");
        for (int i = 0; i < ms.length(); i++) {
            JSONObject m = ms.getJSONObject(i);
            markers.add(new Course.Marker(m.getInt("id"), m.getDouble("size"), vec(m.getJSONArray("pos"), 3),
                    "wall".equals(m.optString("plane", "floor")), m.optDouble("yaw", 0)));
        }
        List<Course.GateSpec> gates = new ArrayList<>();
        JSONArray gs = d.getJSONArray("gates");
        for (int i = 0; i < gs.length(); i++) {
            JSONObject g = gs.getJSONObject(i);
            double[] p = vec(g.getJSONArray("pos"), 2);
            gates.add(new Course.GateSpec(g.optString("type", "frame"), p[0], p[1], g.optDouble("yaw", 0),
                    g.optDouble("zc", Double.NaN), g.optDouble("size", Double.NaN), g.optDouble("z0", 0),
                    g.optDouble("w", 0.16), g.optDouble("h", g.optDouble("w", 0.16)), g.optString("take", "top")));
        }
        List<double[]> line = new ArrayList<>();
        JSONArray ln = d.optJSONArray("line");
        if (ln != null) for (int i = 0; i < ln.length(); i++) line.add(vec(ln.getJSONArray(i), 3));
        Course c = new Course(d.optString("name", name), d.optString("title", name), d.optString("level", ""),
                d.optString("note", ""), markers, gates, line, 1.0);
        List<Obstacle.Spec> obs = new ArrayList<>();
        JSONArray os = d.optJSONArray("obstacles");
        if (os != null)
            for (int i = 0; i < os.length(); i++) {
                JSONObject o = os.getJSONObject(i);
                double[] p = vec(o.getJSONArray("pos"), 2);
                obs.add(new Obstacle.Spec(o.optString("type", "bar"), p[0], p[1], o.optDouble("yaw", 0), o.optDouble("zc", Double.NaN),
                        o.optDouble("size", Double.NaN), o.optDouble("speed", Double.NaN)));
            }
        c.setObstacles(obs);
        JSONObject goals = d.optJSONObject("goals");
        if (goals != null) { c.gold = goals.optDouble("gold", Double.NaN); c.silver = goals.optDouble("silver", Double.NaN); }
        return c;
    }

    private static double[] vec(JSONArray a, int n) throws JSONException {
        double[] v = new double[n];
        for (int i = 0; i < n && i < a.length(); i++) v[i] = a.getDouble(i);
        return v;
    }

    private static String read(Context c, String path) throws IOException {
        try (InputStream in = c.getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
