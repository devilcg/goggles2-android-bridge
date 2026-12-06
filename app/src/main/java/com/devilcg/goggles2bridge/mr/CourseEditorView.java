// SPDX-License-Identifier: GPL-3.0-or-later
// The course editor's top view: a metre grid, the floor markers, the gates in order with the racing line through
// them. Tap to select, drag to move (5 cm steps), tap an empty spot in "add" mode to place a gate there; pinch to
// zoom, drag the empty floor to pan.
package com.devilcg.goggles2bridge.mr;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

public final class CourseEditorView extends View {
    public interface Listener { void changed(); }

    public final CourseDraft draft;
    public int selGate = -1, selMarker = -1, selObstacle = -1;
    public boolean adding;
    public String addType = "ring";
    private Listener listener;

    private double scale = 120, ox, oy;            // pixels per metre; screen position of world (0, 0)
    private boolean fitted;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ScaleGestureDetector pinch;
    private float downX, downY, lastX, lastY;
    private boolean moved, dragItem, multi;
    private final float density;

    public CourseEditorView(Context c, CourseDraft draft) {
        super(c);
        this.draft = draft;
        density = c.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        text.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                double f = d.getScaleFactor(), ns = Math.max(25, Math.min(600, scale * f));
                f = ns / scale;
                ox = d.getFocusX() - (d.getFocusX() - ox) * f;
                oy = d.getFocusY() - (d.getFocusY() - oy) * f;
                scale = ns;
                invalidate();
                return true;
            }
        });
    }

    public void setListener(Listener l) { listener = l; }

    private void changed() {
        invalidate();
        if (listener != null) listener.changed();
    }

    /** Fits everything in view. */
    public void fit() {
        if (getWidth() == 0) { fitted = false; return; }
        double x0 = -0.5, y0 = -0.5, x1 = 0.5, y1 = 0.5;
        for (CourseDraft.M m : draft.markers) { x0 = Math.min(x0, m.x); x1 = Math.max(x1, m.x); y0 = Math.min(y0, m.y); y1 = Math.max(y1, m.y); }
        for (CourseDraft.G g : draft.gates) { x0 = Math.min(x0, g.x); x1 = Math.max(x1, g.x); y0 = Math.min(y0, g.y); y1 = Math.max(y1, g.y); }
        double pad = 0.8;
        x0 -= pad; y0 -= pad; x1 += pad; y1 += pad;
        scale = Math.min(getWidth() / (x1 - x0), getHeight() / (y1 - y0));
        ox = getWidth() / 2.0 - (x0 + x1) / 2 * scale;
        oy = getHeight() / 2.0 + (y0 + y1) / 2 * scale;
        fitted = true;
        invalidate();
    }

    private float sx(double x) { return (float) (ox + x * scale); }
    private float sy(double y) { return (float) (oy - y * scale); }
    private double wx(float px) { return (px - ox) / scale; }
    private double wy(float py) { return (oy - py) / scale; }

    static final int CYAN = 0xFF00E5FF, GOLD = 0xFFFFD166, SEL = 0xFFFF7A00;

    public static int colourOf(String type) { return colour(type); }

    static int colour(String type) {
        switch (type) {
            case "bar": case "laser": return 0xFFFF3A4C;
            case "wall": return 0xFFFF9A1F;
            case "ring": return 0xFFFF3DA8;
            case "small": return 0xFFFFFFFF;
            case "cube": return 0xFF00E5FF;
            case "double": return 0xFF8CFF3C;
            case "flag": return GOLD;
            case "hex": return 0xFFB06CFF;
            default: return 0xFF3CC8FF;
        }
    }

    @Override protected void onDraw(Canvas c) {
        if (!fitted) fit();
        c.drawColor(0xFF0C0E14);
        // grid: 0.5 m, every metre brighter, labels on the left and bottom
        double gx0 = Math.floor(wx(0) * 2) / 2, gx1 = wx(getWidth()), gy0 = Math.floor(wy(getHeight()) * 2) / 2, gy1 = wy(0);
        line.setStrokeWidth(1);
        text.setTextSize(10 * density);
        text.setColor(0x80FFFFFF);
        text.setTextAlign(Paint.Align.LEFT);
        for (double x = gx0; x <= gx1; x += 0.5) {
            boolean m = Math.abs(x - Math.rint(x)) < 1e-6;
            line.setColor(Math.abs(x) < 1e-6 ? 0x70FFFFFF : m ? 0x38FFFFFF : 0x18FFFFFF);
            c.drawLine(sx(x), 0, sx(x), getHeight(), line);
            if (m) c.drawText((int) Math.rint(x) + " m", sx(x) + 3, getHeight() - 6, text);
        }
        for (double y = gy0; y <= gy1; y += 0.5) {
            boolean m = Math.abs(y - Math.rint(y)) < 1e-6;
            line.setColor(Math.abs(y) < 1e-6 ? 0x70FFFFFF : m ? 0x38FFFFFF : 0x18FFFFFF);
            c.drawLine(0, sy(y), getWidth(), sy(y), line);
            if (m && Math.abs(y) > 1e-6) c.drawText((int) Math.rint(y) + " m", 4, sy(y) - 3, text);
        }
        // racing line
        Course course;
        try { course = draft.toCourse(); } catch (RuntimeException e) { course = null; }
        if (course != null && draft.gates.size() >= 2) {
            Track t = new Track(course);
            fill.setColor(0x99FFFFFF);
            for (double[] p : t.pts) c.drawCircle(sx(p[0]), sy(p[1]), 1.6f * density, fill);
        }
        // markers
        for (int i = 0; i < draft.markers.size(); i++) {
            CourseDraft.M m = draft.markers.get(i);
            float x = sx(m.x), y = sy(m.y), h = (float) Math.max(9 * density, m.size * scale / 2);
            c.save();
            c.rotate((float) -m.yaw, x, y);
            fill.setColor(i == selMarker ? SEL : Color.WHITE);
            if (m.wall) c.drawRect(x - h, y - 3 * density, x + h, y + 3 * density, fill);
            else {
                c.drawRect(x - h, y - h, x + h, y + h, fill);
                fill.setColor(0xFF111111);
                c.drawRect(x - h * 0.7f, y - h * 0.7f, x + h * 0.7f, y + h * 0.7f, fill);
            }
            c.restore();
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(11 * density);
            text.setColor(m.wall ? 0xFF111111 : Color.WHITE);
            c.drawText(String.valueOf(m.id), x, y + 4 * density, text);
            if (m.wall) {
                text.setColor(0xCCFFFFFF);
                c.drawText("wall " + m.id, x, y - 8 * density, text);
            }
        }
        // obstacles: red, at rest (the bar shows its sweep)
        for (int i = 0; i < draft.obstacles.size(); i++) {
            CourseDraft.O o = draft.obstacles.get(i);
            Obstacle ob = new Obstacle(o.spec());
            float x = sx(o.x), y = sy(o.y);
            boolean sel = i == selObstacle;
            if (sel) {
                fill.setColor(0x40FF7A00);
                c.drawCircle(x, y, (float) Math.max(24 * density, ob.size * scale * 0.7), fill);
            }
            double ux = ob.u[0], uy = ob.u[1], half = ob.size / 2;
            line.setColor(0xFFFF3A4C);
            if ("bar".equals(o.type)) {
                line.setStrokeWidth(1.5f * density);
                line.setPathEffect(new android.graphics.DashPathEffect(new float[]{6 * density, 5 * density}, 0));
                c.drawCircle(x, y, (float) (half * scale), line);
                line.setPathEffect(null);
                line.setStrokeWidth(6 * density);
                c.drawLine(sx(o.x - ux * half), sy(o.y - uy * half), sx(o.x + ux * half), sy(o.y + uy * half), line);
                fill.setColor(0xFFFF3A4C);
                c.drawCircle(x, y, 5 * density, fill);
            } else if ("wall".equals(o.type)) {
                line.setColor(0xFFFF9A1F);
                line.setStrokeWidth(9 * density);
                c.drawLine(sx(o.x - ux * half), sy(o.y - uy * half), sx(o.x + ux * half), sy(o.y + uy * half), line);
                line.setColor(0xFF1A1A1A);
                line.setStrokeWidth(3 * density);
                line.setPathEffect(new android.graphics.DashPathEffect(new float[]{5 * density, 5 * density}, 0));
                c.drawLine(sx(o.x - ux * half), sy(o.y - uy * half), sx(o.x + ux * half), sy(o.y + uy * half), line);
                line.setPathEffect(null);
            } else {
                line.setStrokeWidth(2.5f * density);
                line.setPathEffect(new android.graphics.DashPathEffect(new float[]{4 * density, 3 * density}, 0));
                c.drawLine(sx(o.x - ux * half), sy(o.y - uy * half), sx(o.x + ux * half), sy(o.y + uy * half), line);
                line.setPathEffect(null);
                fill.setColor(0xFF555560);
                c.drawCircle(sx(o.x - ux * half), sy(o.y - uy * half), 4.5f * density, fill);
                c.drawCircle(sx(o.x + ux * half), sy(o.y + uy * half), 4.5f * density, fill);
            }
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(10 * density);
            text.setColor(0xFFFF8090);
            c.drawText("⚠", x, y - 10 * density, text);
        }
        // gates in order
        for (int i = 0; i < draft.gates.size(); i++) {
            CourseDraft.G g = draft.gates.get(i);
            double yaw = Math.toRadians(g.yaw);
            double ux = Math.cos(yaw), uy = Math.sin(yaw), nx = -Math.sin(yaw), ny = Math.cos(yaw);
            double half = gateHalfWidth(g.type);
            int col = colour(g.type);
            boolean sel = i == selGate;
            float x = sx(g.x), y = sy(g.y);
            if (sel) {
                fill.setColor(0x40FF7A00);
                c.drawCircle(x, y, (float) Math.max(24 * density, half * scale * 1.4), fill);
            }
            line.setStrokeWidth(5 * density);
            line.setColor(col);
            if ("flag".equals(g.type)) {
                fill.setColor(col);
                c.drawCircle(x, y, 6 * density, fill);
                // round it: an arc on the flag side
                float r = (float) (0.5 * scale);
                RectF o = new RectF(x - r, y - r, x + r, y + r);
                line.setStrokeWidth(2 * density);
                float start = (float) Math.toDegrees(Math.atan2(-uy, ux));
                c.drawArc(o, start - 90, 180, false, line);
            } else {
                c.drawLine(sx(g.x - ux * half), sy(g.y - uy * half), sx(g.x + ux * half), sy(g.y + uy * half), line);
            }
            // direction of flight
            line.setStrokeWidth(2.5f * density);
            line.setColor(i == 0 ? GOLD : CYAN);
            float ax = sx(g.x + nx * 0.28), ay = sy(g.y + ny * 0.28);
            c.drawLine(x, y, ax, ay, line);
            Path head = new Path();
            float hx = (float) (nx), hy = (float) (-ny), s = 7 * density;
            head.moveTo(ax + hx * s, ay + hy * s);
            head.lineTo(ax - hy * s * 0.7f, ay + hx * s * 0.7f);
            head.lineTo(ax + hy * s * 0.7f, ay - hx * s * 0.7f);
            head.close();
            fill.setColor(i == 0 ? GOLD : CYAN);
            c.drawPath(head, fill);
            // number badge
            float bx = sx(g.x - nx * 0.22), by = sy(g.y - ny * 0.22);
            fill.setColor(sel ? SEL : i == 0 ? GOLD : 0xFF2A2E3A);
            c.drawCircle(bx, by, 10 * density, fill);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(11 * density);
            text.setColor(i == 0 || sel ? 0xFF111111 : Color.WHITE);
            c.drawText(i == 0 ? "S" : String.valueOf(i), bx, by + 4 * density, text);
        }
        if (adding) {
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(14 * density);
            text.setColor(SEL);
            boolean ko = "ko".equals(java.util.Locale.getDefault().getLanguage());
            c.drawText((ko ? "바닥을 탭해서 놓기: " : "Tap the floor to place: ") + label(addType), getWidth() / 2f, 22 * density, text);
        }
    }

    static String label(String type) {
        boolean ko = "ko".equals(java.util.Locale.getDefault().getLanguage());
        for (int i = 0; i < Obstacle.TYPES.length; i++)
            if (Obstacle.TYPES[i].equals(type)) return ko ? Obstacle.LABELS_KO[i] : Obstacle.LABELS[i];
        for (int i = 0; i < CourseDraft.TYPES.length; i++)
            if (CourseDraft.TYPES[i].equals(type)) return ko ? CourseDraft.TYPE_LABELS_KO[i] : CourseDraft.TYPE_LABELS[i];
        return type;
    }

    static double gateHalfWidth(String type) {
        switch (type) {
            case "ring": return 0.27 + 0.05;
            case "small": return 0.19;
            case "cube": return 0.26;
            case "double": return 0.26;
            case "hex": return 0.3;
            case "square": return 0.25;
            default: return 0.25;
        }
    }

    private int hitGate(float px, float py) {
        int best = -1;
        double bd = 28 * density;
        for (int i = 0; i < draft.gates.size(); i++) {
            CourseDraft.G g = draft.gates.get(i);
            double d = Math.hypot(sx(g.x) - px, sy(g.y) - py);
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    private int hitMarker(float px, float py) {
        int best = -1;
        double bd = 22 * density;
        for (int i = 0; i < draft.markers.size(); i++) {
            CourseDraft.M m = draft.markers.get(i);
            double d = Math.hypot(sx(m.x) - px, sy(m.y) - py);
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    private int hitObstacle(float px, float py) {
        int best = -1;
        double bd = 26 * density;
        for (int i = 0; i < draft.obstacles.size(); i++) {
            CourseDraft.O o = draft.obstacles.get(i);
            double d = Math.hypot(sx(o.x) - px, sy(o.y) - py);
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    private static double snap(double v) { return Math.round(v * 20) / 20.0; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        pinch.onTouchEvent(e);
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = x; downY = lastY = y;
                moved = false;
                multi = false;
                int g = hitGate(x, y), m = g < 0 ? hitMarker(x, y) : -1, ob = g < 0 && m < 0 ? hitObstacle(x, y) : -1;
                dragItem = (g >= 0 && g == selGate) || (m >= 0 && m == selMarker) || (ob >= 0 && ob == selObstacle);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                multi = true;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (multi || e.getPointerCount() > 1) { lastX = x; lastY = y; return true; }
                if (Math.hypot(x - downX, y - downY) > 8 * density) moved = true;
                if (!moved) return true;
                if (dragItem && selGate >= 0) {
                    CourseDraft.G gg = draft.gates.get(selGate);
                    gg.x = snap(wx(x)); gg.y = snap(wy(y));
                    changed();
                } else if (dragItem && selObstacle >= 0) {
                    CourseDraft.O oo = draft.obstacles.get(selObstacle);
                    oo.x = snap(wx(x)); oo.y = snap(wy(y));
                    changed();
                } else if (dragItem && selMarker >= 0) {
                    CourseDraft.M mm = draft.markers.get(selMarker);
                    mm.x = snap(wx(x)); mm.y = snap(wy(y));
                    changed();
                } else {
                    ox += x - lastX;
                    oy += y - lastY;
                    invalidate();
                }
                lastX = x; lastY = y;
                return true;
            case MotionEvent.ACTION_UP:
                if (!moved && !multi) tap(x, y);
                return true;
            default:
                return true;
        }
    }

    private void tap(float x, float y) {
        int g = hitGate(x, y);
        int m = g < 0 ? hitMarker(x, y) : -1;
        int ob = g < 0 && m < 0 ? hitObstacle(x, y) : -1;
        if (g >= 0) { selGate = g; selMarker = -1; selObstacle = -1; adding = false; }
        else if (m >= 0) { selMarker = m; selGate = -1; selObstacle = -1; adding = false; }
        else if (ob >= 0) { selObstacle = ob; selGate = -1; selMarker = -1; adding = false; }
        else if (adding && CourseDraft.isObstacle(addType)) {
            draft.addObstacle(addType, snap(wx(x)), snap(wy(y)));
            selObstacle = draft.obstacles.size() - 1;
            selGate = -1;
            selMarker = -1;
        } else if (adding) {
            selObstacle = -1;
            int after = selGate >= 0 ? selGate : draft.gates.size() - 1;
            draft.addGate(addType, snap(wx(x)), snap(wy(y)), after);
            selGate = Math.min(after + 1, draft.gates.size() - 1);
            selMarker = -1;
        } else { selGate = -1; selMarker = -1; selObstacle = -1; }
        changed();
    }
}
