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

    /** Names in the order of courses/index.json (desk, wall, room, big). */
    public static List<String> names(Context c) throws IOException, JSONException {
        JSONArray a = new JSONArray(read(c, "courses/index.json"));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        return out;
    }

    public static Course load(Context c, String name) throws IOException, JSONException {
        return parse(name, read(c, "courses/" + name + ".json"));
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
        return new Course(d.optString("name", name), d.optString("title", name), d.optString("level", ""),
                d.optString("note", ""), markers, gates, line, 1.0);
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
