// SPDX-License-Identifier: GPL-3.0-or-later
// A small top view of a course for the phone screens: the racing line and the gates in their kit colours, the start in
// gold, fitted into the view.
package com.devilcg.goggles2bridge.mr;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

public final class CourseThumb extends View {
    private double[][] line = new double[0][];
    private double[][] gates = new double[0][];
    private String[] types = new String[0];
    private double[][] obstacles = new double[0][];
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    public CourseThumb(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
    }

    public void setCourse(Course c) {
        if (c == null) { line = new double[0][]; gates = new double[0][]; types = new String[0]; invalidate(); return; }
        Track t = new Track(c);
        line = t.pts;
        gates = new double[c.gates().size()][];
        types = new String[gates.length];
        for (int i = 0; i < gates.length; i++) { gates[i] = c.gates().get(i).base; types[i] = c.gates().get(i).type; }
        obstacles = new double[c.obstacles().size()][];
        for (int i = 0; i < obstacles.length; i++) obstacles[i] = c.obstacles().get(i).base;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF101014);
        c.drawRoundRect(0, 0, getWidth(), getHeight(), 12 * d, 12 * d, p);
        if (line.length < 2 && gates.length == 0) return;
        double x0 = 1e9, y0 = 1e9, x1 = -1e9, y1 = -1e9;
        for (double[] q : line) { x0 = Math.min(x0, q[0]); x1 = Math.max(x1, q[0]); y0 = Math.min(y0, q[1]); y1 = Math.max(y1, q[1]); }
        for (double[] q : gates) { x0 = Math.min(x0, q[0]); x1 = Math.max(x1, q[0]); y0 = Math.min(y0, q[1]); y1 = Math.max(y1, q[1]); }
        float pad = 10 * d;
        double sc = Math.min((getWidth() - 2 * pad) / Math.max(x1 - x0, 0.2), (getHeight() - 2 * pad) / Math.max(y1 - y0, 0.2));
        double ox = (getWidth() - (x1 - x0) * sc) / 2, oy = (getHeight() + (y1 - y0) * sc) / 2;
        if (line.length > 1) {
            Path path = new Path();
            for (int i = 0; i < line.length; i++) {
                float x = (float) (ox + (line[i][0] - x0) * sc), y = (float) (oy - (line[i][1] - y0) * sc);
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            path.close();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(2.5f * d);
            p.setColor(0xE6E1E4EB);
            c.drawPath(path, p);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * d);
        p.setColor(0xFFFF3A4C);
        for (double[] o : obstacles) {
            float x = (float) (ox + (o[0] - x0) * sc), y = (float) (oy - (o[1] - y0) * sc);
            c.drawLine(x - 3 * d, y - 3 * d, x + 3 * d, y + 3 * d, p);
            c.drawLine(x - 3 * d, y + 3 * d, x + 3 * d, y - 3 * d, p);
        }
        p.setStyle(Paint.Style.FILL);
        for (int i = gates.length - 1; i >= 0; i--) {
            float x = (float) (ox + (gates[i][0] - x0) * sc), y = (float) (oy - (gates[i][1] - y0) * sc);
            p.setColor(0xFF101014);
            c.drawCircle(x, y, 4.6f * d, p);
            p.setColor(i == 0 ? 0xFFFFD166 : CourseEditorView.colour(types[i]));
            c.drawCircle(x, y, 3.4f * d, p);
        }
    }
}
