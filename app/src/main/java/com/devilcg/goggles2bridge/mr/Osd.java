// SPDX-License-Identifier: GPL-3.0-or-later
// The on-screen display in the goggles, game style: chunky italic numbers with a gradient, a dark outline and a
// shadow; lap and gate pills bottom left, the lap time big and gold bottom right, a minimap of the course top right,
// marker tracking top left, a toast top centre (GO!, BEST LAP and the time difference), and labels in the room:
// a lap board hanging over the start gate and NEXT over the gate to fly. Race mode adds the 3-2-1 countdown, laps
// out of N, the race clock and a result card at the finish. Drawn with Android's Canvas into a
// 1280x720 picture that MrRenderer lays over the video (about 15 times a second).
package com.devilcg.goggles2bridge.mr;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import java.util.List;
import java.util.Locale;

public final class Osd {
    public static final int W = 1280, H = 720;
    /** The phone DVR is recording: a small REC in the goggles. */
    public static volatile boolean recording;

    /** Another pilot on the Wi-Fi (or this phone in the standings). */
    public static final class Rival {
        public String name;
        public int colour, lap;
        public boolean finished, me;
        public float total = Float.NaN;
        public double[] map;           // world x, y (null: not tracked lately)
        public float[] label;          // above their drone in view
    }

    /** Where things are this frame, in OSD pixels (null / NaN when not in view). */
    public static final class Scene {
        public float[] board;          // anchor above the start gate (x, y)
        public float[] nextLabel;      // anchor above the next gate
        public double[] drone;         // world x, y
        public double[] ghost;         // the ghost, world x, y
        public float[] ghostLabel;     // above the ghost in view
        public double heading;         // radians, world (0 = +y)
        public int calibViews = -1;    // lens calibration: views kept, -1 when none runs
        public boolean radio;          // radio telemetry heard
        public int linkQuality = -1;
        public double voltage = Double.NaN;
        public float[] calibPoints = new float[0];   // board corners seen (x, y pairs); while mapping: 4 per marker
        public List<Rival> pilots = new java.util.ArrayList<>();      // rivals in this race / practice
        public List<Rival> standings = new java.util.ArrayList<>();   // race order, this phone included (empty: alone)
        public int place, field, ready;
        public boolean mapping;        // marker map measuring
        public int mapJoined, mapTotal, mapExtra;
        public String mapMissing = "";
    }

    static final int VIOLET = 0xFFC785FF;
    static final int CYAN = 0xFF00E5FF, GREEN = 0xFF2EE59D, ORANGE = 0xFFFF7A00, GOLD = 0xFFFFD166, RED = 0xFFFF5C6C,
            INK = 0xFF14101E, PILL = 0xC80C0E14, EDGE = 0x3CFFFFFF;

    public final Bitmap bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    private final Canvas c = new Canvas(bitmap);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface heavy = Typeface.create("sans-serif-black", Typeface.ITALIC),
            bold = Typeface.create("sans-serif", Typeface.BOLD);

    // minimap: course in world x, y fitted into the box
    private final Track track;
    private final double[][] gatePos;
    private final String[] gateType;
    private final float mx0 = W - 250, my0 = 18, mw = 230, mh = 200;
    private double lox, loy, sc, offX, offY;

    private final double[][] obstaclePos;

    public Osd(Track track, List<Gate> gates) { this(track, gates, new java.util.ArrayList<>()); }

    public Osd(Track track, List<Gate> gates, List<Obstacle> obstacles) {
        this.track = track;
        obstaclePos = new double[obstacles.size()][];
        for (int i = 0; i < obstaclePos.length; i++) obstaclePos[i] = obstacles.get(i).base;
        gatePos = new double[gates.size()][];
        gateType = new String[gates.size()];
        double x0 = 1e9, y0 = 1e9, x1 = -1e9, y1 = -1e9;
        for (int i = 0; i < gates.size(); i++) {
            gatePos[i] = gates.get(i).base;
            gateType[i] = gates.get(i).type;
        }
        for (double[] p : track.pts) { x0 = Math.min(x0, p[0]); y0 = Math.min(y0, p[1]); x1 = Math.max(x1, p[0]); y1 = Math.max(y1, p[1]); }
        for (double[] p : gatePos) { x0 = Math.min(x0, p[0]); y0 = Math.min(y0, p[1]); x1 = Math.max(x1, p[0]); y1 = Math.max(y1, p[1]); }
        for (double[] p : obstaclePos) { x0 = Math.min(x0, p[0]); y0 = Math.min(y0, p[1]); x1 = Math.max(x1, p[0]); y1 = Math.max(y1, p[1]); }
        double pad = 26;
        sc = Math.min((mw - 2 * pad) / Math.max(x1 - x0, 0.1), (mh - 2 * pad) / Math.max(y1 - y0, 0.1));
        lox = x0; loy = y0;
        offX = mx0 + pad + ((mw - 2 * pad) - (x1 - x0) * sc) / 2;
        offY = my0 + mh - pad - ((mh - 2 * pad) - (y1 - y0) * sc) / 2;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
    }

    private float mapX(double x) { return (float) (offX + (x - lox) * sc); }
    private float mapY(double y) { return (float) (offY - (y - loy) * sc); }

    public void draw(Game.Snapshot s, Scene sc0) {
        c.drawColor(0, PorterDuff.Mode.CLEAR);
        if (s.hitAge < 0.45) {                          // touched an obstacle: red edges
            int a = (int) (170 * (1 - s.hitAge / 0.45));
            fill.setShader(new android.graphics.RadialGradient(W / 2f, H / 2f, W * 0.62f, new int[]{0, 0, (a << 24) | 0xFF2030},
                    new float[]{0f, 0.62f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            fill.setStyle(Paint.Style.FILL);
            c.drawRect(0, 0, W, H, fill);
            fill.setShader(null);
        }
        if (sc0 != null && sc0.calibViews >= 0) { calibration(sc0); return; }
        if (sc0 != null && sc0.mapping) { mapping(sc0); return; }
        tracking(s);
        if (sc0 != null && sc0.radio) radio(s, sc0);
        minimap(s, sc0);
        inWorld(s, sc0);
        pills(s);
        score(s);
        clock(s);
        if (recording) {
            fill.setShader(null);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor((System.currentTimeMillis() / 600) % 2 == 0 ? RED : 0x66FF5C6C);
            c.drawCircle(W / 2f - 30, 30, 8, fill);
            plain("REC", W / 2f - 16, 36, 17, Color.WHITE, Paint.Align.LEFT);
        }
        if (sc0 != null && !sc0.standings.isEmpty() && s.phase != Game.Phase.FINISHED) standings(s, sc0);
        if (s.placing != null) { placing(s); return; }
        if (s.phase == Game.Phase.FINISHED) result(s, sc0);
        else toast(s, sc0);
    }

    // ---------------------------------------------------------------- pieces

    private void pill(float x0, float y0, float x1, float y1, float r, int col) {
        fill.setShader(null);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(col);
        c.drawRoundRect(new RectF(x0, y0, x1, y1), r, r, fill);
        line.setShader(null);
        line.setColor(EDGE);
        line.setStrokeWidth(2);
        c.drawRoundRect(new RectF(x0, y0, x1, y1), r, r, line);
    }

    /** Chunky italic text: drop shadow, dark outline, vertical gradient. (x, baseline y). */
    private float fancy(String s, float x, float y, float size, int top, int bottom, float outline, boolean shadow, Paint.Align align) {
        text.setTypeface(heavy);
        text.setTextSize(size);
        text.setTextAlign(align);
        text.setStyle(Paint.Style.STROKE);
        text.setStrokeJoin(Paint.Join.ROUND);
        text.setStrokeWidth(outline * 2);
        text.setShader(null);
        text.setColor(INK);
        if (shadow) text.setShadowLayer(size * 0.06f, size * 0.03f, size * 0.05f, 0x99000000);
        c.drawText(s, x, y, text);
        text.clearShadowLayer();
        text.setStyle(Paint.Style.FILL);
        text.setShader(new LinearGradient(0, y - size * 0.78f, 0, y, top, bottom, Shader.TileMode.CLAMP));
        c.drawText(s, x, y, text);
        text.setShader(null);
        return text.measureText(s);
    }

    private void plain(String s, float x, float y, float size, int col, Paint.Align align) {
        text.setTypeface(bold);
        text.setTextSize(size);
        text.setTextAlign(align);
        text.setStyle(Paint.Style.FILL);
        text.setShader(null);
        text.setColor(col);
        c.drawText(s, x, y, text);
    }

    private void checker(float x, float y, float cell) {
        fill.setShader(null);
        fill.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 4; i++)
            for (int j = 0; j < 3; j++) {
                fill.setColor((i + j) % 2 == 0 ? Color.WHITE : 0xFF141414);
                c.drawRect(x + i * cell, y + j * cell, x + (i + 1) * cell, y + (j + 1) * cell, fill);
            }
        line.setColor(Color.WHITE);
        line.setStrokeWidth(2.5f);
        c.drawLine(x, y, x, y + cell * 4.5f, line);
    }

    private void tracking(Game.Snapshot s) {
        pill(20, 18, 248, 58, 20, PILL);
        int col = s.status == Game.Status.TRACKING ? GREEN : s.status == Game.Status.HOLDING ? GOLD : RED;
        fill.setColor(col);
        c.drawCircle(42, 38, 7, fill);
        String t = s.status == Game.Status.TRACKING ? "TRACKING" : s.status == Game.Status.HOLDING ? "HOLD" : "NO MARKERS";
        plain(t, 58, 44, 16, Color.WHITE, Paint.Align.LEFT);
        if (s.status == Game.Status.TRACKING)
            plain(s.seen.length + (s.seen.length == 1 ? " marker" : " markers"), 156, 44, 15, 0x99FFFFFF, Paint.Align.LEFT);
    }

    /** Radio telemetry under the tracking pill: link quality, battery, and GYRO when the attitude steers the gates. */
    private void radio(Game.Snapshot s, Scene sc0) {
        pill(20, 66, 248, 102, 18, PILL);
        int lq = sc0.linkQuality;
        int bars = lq < 0 ? 0 : lq >= 90 ? 4 : lq >= 70 ? 3 : lq >= 50 ? 2 : 1;
        fill.setShader(null);
        fill.setStyle(Paint.Style.FILL);
        for (int k = 0; k < 4; k++) {
            fill.setColor(k < bars ? (bars >= 3 ? GREEN : bars == 2 ? GOLD : RED) : 0x46FFFFFF);
            c.drawRect(34 + k * 7, 92 - (5 + k * 4), 39 + k * 7, 92, fill);
        }
        plain(lq >= 0 ? "LQ " + lq : "LQ –", 66, 90, 14, Color.WHITE, Paint.Align.LEFT);
        if (!Double.isNaN(sc0.voltage)) plain(String.format(Locale.US, "%.1fV", sc0.voltage), 118, 90, 14, Color.WHITE, Paint.Align.LEFT);
        if (s.gyro) {
            fill.setColor(GREEN);
            c.drawRoundRect(new RectF(176, 74, 238, 94), 10, 10, fill);
            plain("GYRO", 207, 89, 12, 0xFF0A1A12, Paint.Align.CENTER);
        }
    }

    private void minimap(Game.Snapshot s, Scene sc0) {
        pill(mx0, my0, mx0 + mw, my0 + mh, 22, 0x780C0E14);
        double[][] p = track.pts;
        if (p.length > 1 && gatePos.length > 0) {
            Path path = new Path();
            path.moveTo(mapX(p[0][0]), mapY(p[0][1]));
            for (int i = 1; i < p.length; i++) path.lineTo(mapX(p[i][0]), mapY(p[i][1]));
            path.close();
            line.setColor(0xE6141620);
            line.setStrokeWidth(17);
            c.drawPath(path, line);
            line.setColor(0xFFE1E4EB);
            line.setStrokeWidth(11);
            c.drawPath(path, line);
            int n = gatePos.length, next = s.next, from = (next - 1 + n) % n;
            Path leg = new Path();
            boolean any = false;
            for (int i = 0; i < p.length; i++) {
                if (!track.onLeg(i, from, next)) { if (any) break; continue; }
                if (!any) leg.moveTo(mapX(p[i][0]), mapY(p[i][1])); else leg.lineTo(mapX(p[i][0]), mapY(p[i][1]));
                any = true;
            }
            if (track.gateAt.length > 0 && track.gateAt[from] > track.gateAt[next]) {   // the leg wraps past the end
                leg = new Path();
                any = false;
                for (int k = track.gateAt[from]; k < p.length + track.gateAt[next]; k++) {
                    double[] q = p[k % p.length];
                    if (!any) leg.moveTo(mapX(q[0]), mapY(q[1])); else leg.lineTo(mapX(q[0]), mapY(q[1]));
                    any = true;
                }
            }
            if (any) {
                line.setColor(CYAN);
                line.setStrokeWidth(6);
                c.drawPath(leg, line);
            }
        }
        line.setColor(RED);
        line.setStrokeWidth(4);
        for (double[] o : obstaclePos) {                 // obstacles: red crosses
            float x = mapX(o[0]), y = mapY(o[1]);
            c.drawLine(x - 7, y - 7, x + 7, y + 7, line);
            c.drawLine(x - 7, y + 7, x + 7, y - 7, line);
        }
        for (int i = 0; i < gatePos.length; i++) {
            float x = mapX(gatePos[i][0]), y = mapY(gatePos[i][1]);
            if (i == 0) {
                fill.setColor(0xFF141414);
                c.drawCircle(x, y, 12, fill);
                checker(x - 7, y - 7, 3.5f);
                continue;
            }
            int col = "flag".equals(gateType[i]) ? GOLD : s.passed.length > i && s.passed[i] ? GREEN : i == s.next ? CYAN : Color.WHITE;
            float r = i == s.next ? 11 : 9;
            fill.setColor(col);
            c.drawCircle(x, y, r, fill);
            line.setColor(0xFF141620);
            line.setStrokeWidth(3);
            c.drawCircle(x, y, r, line);
            plain(String.valueOf(i), x, y + 4, 11, 0xFF0A0C12, Paint.Align.CENTER);
        }
        if (sc0 != null && sc0.ghost != null) {
            float x = clamp(mapX(sc0.ghost[0]), mx0 + 14, mx0 + mw - 14), y = clamp(mapY(sc0.ghost[1]), my0 + 14, my0 + mh - 14);
            fill.setColor(0x66C785FF);
            c.drawCircle(x, y, 13, fill);
            fill.setColor(VIOLET);
            c.drawCircle(x, y, 7, fill);
        }
        if (sc0 != null)
            for (Rival r : sc0.pilots) {
                if (r.map == null) continue;
                float x = clamp(mapX(r.map[0]), mx0 + 14, mx0 + mw - 14), y = clamp(mapY(r.map[1]), my0 + 14, my0 + mh - 14);
                fill.setColor(r.colour);
                c.drawCircle(x, y, 8, fill);
                line.setColor(INK);
                line.setStrokeWidth(2.5f);
                c.drawCircle(x, y, 8, line);
            }
        if (sc0 != null && sc0.drone != null) {
            float x = clamp(mapX(sc0.drone[0]), mx0 + 14, mx0 + mw - 14), y = clamp(mapY(sc0.drone[1]), my0 + 14, my0 + mh - 14);
            float fx = (float) Math.sin(sc0.heading), fy = (float) -Math.cos(sc0.heading);   // screen: up = +y world
            Path tri = new Path();
            tri.moveTo(x + fx * 14, y + fy * 14);
            tri.lineTo(x - fx * 8 - fy * 9, y - fy * 8 + fx * 9);
            tri.lineTo(x - fx * 8 + fy * 9, y - fy * 8 - fx * 9);
            tri.close();
            fill.setColor(ORANGE);
            c.drawPath(tri, fill);
            line.setColor(INK);
            line.setStrokeWidth(3);
            c.drawPath(tri, line);
        }
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    private void inWorld(Game.Snapshot s, Scene sc0) {
        if (sc0 == null || s.pose == null) return;
        if (sc0.board != null) {                       // lap board hanging over the start gate
            float x = sc0.board[0], y = sc0.board[1];
            line.setColor(0xFF28282C);
            line.setStrokeWidth(3);
            c.drawLine(x - 40, y - 34, x - 22, y - 2, line);
            c.drawLine(x + 40, y - 34, x + 22, y - 2, line);
            pill(x - 60, y - 4, x + 60, y + 58, 10, 0xF518181C);
            line.setColor(0xC8FFFFFF);
            line.setStrokeWidth(3);
            c.drawRoundRect(new RectF(x - 60, y - 4, x + 60, y + 58), 10, 10, line);
            String b = !s.started ? "START" : s.raceLaps > 0 ? (s.lap >= s.raceLaps ? "FINAL" : s.lap + "/" + s.raceLaps) : "LAP " + s.lap;
            fancy(b, x, y + 41, 30, s.raceLaps > 0 && s.lap >= s.raceLaps && s.started ? 0xFFFFEC78 : Color.WHITE,
                    s.raceLaps > 0 && s.lap >= s.raceLaps && s.started ? 0xFFFF9600 : 0xFFD2DCEB, 2, false, Paint.Align.CENTER);
        }
        for (Rival r : sc0.pilots)
            if (r.label != null) {
                float w = Math.max(60, r.name.length() * 11 + 24);
                pill(r.label[0] - w / 2, r.label[1] - 26, r.label[0] + w / 2, r.label[1], 13, 0xD20C0E14);
                plain(r.name, r.label[0], r.label[1] - 8, 15, r.colour, Paint.Align.CENTER);
            }
        if (sc0.ghostLabel != null)
            plain("GHOST", sc0.ghostLabel[0], sc0.ghostLabel[1], 15, 0xEEE6C8FF, Paint.Align.CENTER);
        if (sc0.nextLabel != null && (s.started || s.next != 0)) {
            fancy("NEXT", sc0.nextLabel[0], sc0.nextLabel[1] - 6, 28, 0xFFA0FAFF, 0xFF00D2F0, 3, false, Paint.Align.CENTER);
        }
    }

    private void pills(Game.Snapshot s) {
        pill(20, H - 72, 186, H - 22, 25, PILL);
        checker(38, H - 61, 6);
        if (s.raceLaps > 0) {
            int shown = s.phase == Game.Phase.FINISHED ? s.raceLaps : s.started ? s.lap : 0;
            fancy(shown + "/" + s.raceLaps, 78, H - 33, 34, Color.WHITE, 0xFFDCE4F0, 2.5f, false, Paint.Align.LEFT);
        } else {
            fancy(s.started ? String.valueOf(s.lap) : "–", 78, H - 33, 34, Color.WHITE, 0xFFDCE4F0, 2.5f, false, Paint.Align.LEFT);
            plain("LAP", 122, H - 40, 14, 0x99FFFFFF, Paint.Align.LEFT);
        }
        pill(196, H - 72, 372, H - 22, 25, PILL);
        line.setColor(CYAN);
        line.setStrokeWidth(4);
        c.drawCircle(222, H - 47, 11, line);
        int n = s.passed.length;
        fancy(s.gatesDone + "/" + n, 246, H - 33, 34, 0xFF78F5FF, 0xFF00C8EB, 2.5f, false, Paint.Align.LEFT);
    }

    /** Score, coins and the combo under the minimap; the last gate's points in the middle. */
    private void score(Game.Snapshot s) {
        float x1 = mx0 + mw, y = my0 + mh + 12;
        pill(mx0, y, x1, y + 46, 23, PILL);
        plain("SCORE", mx0 + 20, y + 30, 14, 0x99FFFFFF, Paint.Align.LEFT);
        fancy(String.format(Locale.US, "%,d", s.score), x1 - 18, y + 35, 30, Color.WHITE, 0xFFDCE4F0, 3, false, Paint.Align.RIGHT);
        y += 54;
        pill(mx0, y, mx0 + 108, y + 40, 20, PILL);
        fill.setShader(null);
        fill.setColor(0xFFC77700);
        c.drawCircle(mx0 + 24, y + 20, 12, fill);
        fill.setColor(0xFFFFD23F);
        c.drawCircle(mx0 + 24, y + 20, 9, fill);
        fill.setColor(0xFFFFF4B0);
        c.drawRect(mx0 + 22, y + 14, mx0 + 26, y + 26, fill);
        fancy("×" + s.coinsLap, mx0 + 44, y + 31, 24, 0xFFFFEC78, 0xFFFF9600, 2.5f, false, Paint.Align.LEFT);
        if (s.combo >= 2)
            fancy("×" + Math.min(s.combo, 5) + " COMBO", x1 - 6, y + 32, 26, 0xFFFFC08A, ORANGE, 3, true, Paint.Align.RIGHT);
        if (s.pop != null) {
            boolean perfect = s.pop.startsWith("PERFECT"), hit = s.pop.startsWith("HIT");
            fancy(s.pop, W / 2f, H / 2f + 120, perfect || hit ? 40 : 30, hit ? 0xFFFFC8C8 : perfect ? 0xFFFFEC78 : Color.WHITE,
                    hit ? RED : perfect ? 0xFFFF9600 : 0xFFA0FAFF, 4, true, Paint.Align.CENTER);
        }
        if (s.arcade && s.phase != Game.Phase.FINISHED) {
            pill(W / 2f - 120, H - 70, W / 2f + 120, H - 26, 22, PILL);
            plain("TIME ATTACK" + (s.arcadeBest > 0 ? String.format(Locale.US, " · HI %,d", s.arcadeBest) : ""), W / 2f, H - 41, 16,
                    0xFFE6C8FF, Paint.Align.CENTER);
        }
    }

    private void clock(Game.Snapshot s) {
        if (s.arcade) {                                   // time left, red in the last seconds
            double left = Double.isNaN(s.timeLeft) ? Game.ARCADE_START_S : s.timeLeft;
            boolean low = left < 5 && !Double.isNaN(s.timeLeft);
            fancy(String.format(Locale.US, "%.1f", left), W - 30, H - 26, 104, low ? 0xFFFFC8C8 : 0xFFFFEC78, low ? RED : 0xFFFF9600, 7,
                    true, Paint.Align.RIGHT);
            plain("TIME LEFT", W - 36, H - 128, 18, 0xCCFFFFFF, Paint.Align.RIGHT);
            return;
        }
        boolean race = s.raceLaps > 0;
        boolean running = race ? s.phase == Game.Phase.RACING || s.phase == Game.Phase.FINISHED : s.started;
        String t = running ? time(race ? s.raceTime : s.lapTime) : "0.00";
        int top = running ? 0xFFFFEC78 : 0xFFE6E8EE, bottom = running ? 0xFFFF9600 : 0xFFA0A6B4;
        fancy(t, W - 30, H - 26, 104, top, bottom, 7, true, Paint.Align.RIGHT);
        float y = H - 128;
        if (race && s.started) {
            fancy("LAP " + time(s.lapTime), W - 36, y, 26, Color.WHITE, 0xFFDCE4F0, 3.5f, false, Paint.Align.RIGHT);
            y -= 34;
        }
        if (!Double.isNaN(s.best)) {
            fancy("BEST " + time(s.best), W - 36, y, 26, 0xFFBEFFDC, GREEN, 3.5f, false, Paint.Align.RIGHT);
            y -= 34;
        }
        if (!Double.isNaN(s.courseRecord) && !(s.courseRecord == s.best)) {
            fancy("REC " + time(s.courseRecord), W - 36, y, 22, 0xFFEBD7FF, VIOLET, 3f, false, Paint.Align.RIGHT);
            y -= 30;
        }
        if (s.raceLaps == 0 && !s.arcade && s.stars < 3) {   // the next star to fly for
            double target = s.stars >= 2 ? s.gold : s.silver;
            String st = s.stars >= 2 ? "★★★" : "★★";
            fancy(st + " " + time(target), W - 36, y, 20, 0xFFFFEC78, 0xFFFF9600, 3f, false, Paint.Align.RIGHT);
        }
    }

    /** Race finished: total, every lap (best in green), and when the next countdown comes. */
    /** Placement mode: what drops, how long to hold still (a ring filling round the centre), how many so far. */
    private void placing(Game.Snapshot s) {
        boolean obs = CourseDraft.isObstacle(s.placing);
        String name = CourseEditorView.label(s.placing).toUpperCase(Locale.ROOT);
        pill(W / 2f - 300, 22, W / 2f + 300, 104, 26, 0xE00C0E14);
        fancy("PLACE MODE", W / 2f, 62, 30, Color.WHITE, obs ? RED : 0xFF78F5FF, 3.5f, true, Paint.Align.CENTER);
        plain("HOVER STILL 2 s TO DROP: " + (obs ? "⚠ " : "") + name + "   ·   PLACED " + s.placed, W / 2f, 92, 17,
                0xCCFFFFFF, Paint.Align.CENTER);
        float cx = W / 2f, cy = H / 2f, r = 54;
        line.setShader(null);
        line.setColor(0x55FFFFFF);
        line.setStrokeWidth(8);
        c.drawCircle(cx, cy, r, line);
        if (s.placeHold > 0) {
            line.setColor(obs ? RED : GREEN);
            c.drawArc(new RectF(cx - r, cy - r, cx + r, cy + r), -90, (float) (360 * s.placeHold), false, line);
        }
        line.setStrokeWidth(3);
        line.setColor(0xCCFFFFFF);
        c.drawLine(cx - 14, cy, cx + 14, cy, line);
        c.drawLine(cx, cy - 14, cx, cy + 14, line);
        if (s.pop != null)
            fancy(s.pop, W / 2f, cy + r + 56, 34, 0xFFBEFFDC, GREEN, 4, true, Paint.Align.CENTER);
    }

    /** Racing others: the place badge and the order, left of the view. */
    private void standings(Game.Snapshot s, Scene sc0) {
        if (s.phase == Game.Phase.RACING && sc0.place > 0) {
            String suf = sc0.place == 1 ? "ST" : sc0.place == 2 ? "ND" : sc0.place == 3 ? "RD" : "TH";
            fancy(sc0.place + suf, 30, 200, 76, sc0.place == 1 ? 0xFFFFEC78 : Color.WHITE, sc0.place == 1 ? 0xFFFF9600 : 0xFFDCE4F0,
                    6, true, Paint.Align.LEFT);
            plain("/ " + sc0.field, 30 + (sc0.place >= 10 ? 160 : 128), 200, 24, 0xCCFFFFFF, Paint.Align.LEFT);
        }
        float y = 236;
        for (int i = 0; i < sc0.standings.size() && i < 6; i++, y += 34) {
            Rival r = sc0.standings.get(i);
            pill(20, y, 236, y + 28, 14, r.me ? 0xE0FF7A00 : PILL);
            plain(String.valueOf(i + 1), 36, y + 20, 15, r.me ? INK : 0xCCFFFFFF, Paint.Align.CENTER);
            fill.setColor(r.colour);
            c.drawCircle(58, y + 14, 6, fill);
            plain(r.name, 72, y + 20, 15, r.me ? INK : Color.WHITE, Paint.Align.LEFT);
            String tail = r.finished ? time(r.total) : s.raceLaps > 0 ? "L" + Math.max(1, r.lap) : "";
            plain(tail, 226, y + 20, 14, r.me ? INK : 0xCCFFFFFF, Paint.Align.RIGHT);
        }
    }

    /** Arcade run over: score, coins, the high score. */
    private void arcadeResult(Game.Snapshot s) {
        float w = 460, h = 300, x0 = W / 2f - w / 2, y0 = 110;
        pill(x0, y0, x0 + w, y0 + h, 26, 0xE00C0E14);
        fancy("TIME UP", W / 2f, y0 + 62, 50, 0xFFFFC8C8, RED, 5, true, Paint.Align.CENTER);
        fancy(String.format(Locale.US, "%,d", s.score), W / 2f, y0 + 146, 72, 0xFFFFEC78, 0xFFFF9600, 6, true, Paint.Align.CENTER);
        plain("POINTS", W / 2f, y0 + 176, 16, 0x99FFFFFF, Paint.Align.CENTER);
        plain(String.format(Locale.US, "COINS %d   ·   HIGH SCORE %,d", s.coins, Math.max(s.arcadeBest, s.score)), W / 2f, y0 + 214, 20,
                Color.WHITE, Paint.Align.CENTER);
        if (s.arcadeRank == 1)
            fancy("NEW HIGH SCORE!", W / 2f, y0 + 266, 32, 0xFFEBD7FF, VIOLET, 3.5f, true, Paint.Align.CENTER);
        else if (s.arcadeRank > 0)
            plain("#" + s.arcadeRank + " ON THIS COURSE", W / 2f, y0 + 262, 20, 0xFFE6C8FF, Paint.Align.CENTER);
        plain(String.format(Locale.US, "AGAIN IN %d · FLY THROUGH START", (int) Math.ceil(s.resultLeft)), W / 2f, y0 + h + 34, 17,
                0xCCFFFFFF, Paint.Align.CENTER);
    }

    private void result(Game.Snapshot s, Scene sc0) {
        if (s.arcade) { arcadeResult(s); return; }
        if (sc0 != null && sc0.standings.size() > 1) { raceOrder(s, sc0); return; }
        int n = s.lapTimes.length;
        int nb = Math.min(5, s.raceBoard.length);
        float w = 420, h = 236 + n * 40, x0 = W / 2f - 210 - (nb > 0 ? 160 : 0), y0 = 110;
        pill(x0, y0, x0 + w, y0 + h, 26, 0xE00C0E14);
        float cx = x0 + w / 2;
        fancy("FINISH", cx, y0 + 62, 50, Color.WHITE, 0xFFFFC83C, 5, true, Paint.Align.CENTER);
        fancy(time(s.raceTime), cx, y0 + 136, 66, 0xFFFFEC78, 0xFFFF9600, 6, true, Paint.Align.CENTER);
        if (s.raceRank == 1 && s.raceBoard.length > 1)
            fancy("NEW RECORD!", cx, y0 + h - 18, 26, 0xFFEBD7FF, VIOLET, 3, true, Paint.Align.CENTER);
        else if (s.raceRank > 0)
            plain("#" + s.raceRank + " ON THIS COURSE", cx, y0 + h - 22, 18, 0xFFE6C8FF, Paint.Align.CENTER);
        if (nb > 0) {                                  // the board: best races of this many laps
            float bx = x0 + w + 20, bw = 300, bh = 86 + nb * 42;
            pill(bx, y0, bx + bw, y0 + bh, 26, 0xE00C0E14);
            plain("TOP " + s.raceLaps + "-LAP RACES", bx + bw / 2, y0 + 46, 18, 0xCCFFFFFF, Paint.Align.CENTER);
            for (int i = 0; i < nb; i++) {
                float y = y0 + 94 + i * 42;
                boolean me = i + 1 == s.raceRank;
                if (me) pill(bx + 14, y - 30, bx + bw - 14, y + 10, 14, 0x55C785FF);
                fancy(String.valueOf(i + 1), bx + 44, y, 26, i == 0 ? 0xFFFFEC78 : Color.WHITE, i == 0 ? 0xFFFF9600 : 0xFFDCE4F0,
                        3, false, Paint.Align.CENTER);
                fancy(time(s.raceBoard[i]), bx + bw - 34, y, 26, me ? 0xFFEBD7FF : Color.WHITE, me ? VIOLET : 0xFFDCE4F0, 3,
                        false, Paint.Align.RIGHT);
            }
        }
        double best = Double.MAX_VALUE;
        for (double v : s.lapTimes) best = Math.min(best, v);
        for (int i = 0; i < n; i++) {
            float y = y0 + 186 + i * 40;
            boolean b = s.lapTimes[i] == best;
            plain("LAP " + (i + 1), x0 + 70, y, 20, 0x99FFFFFF, Paint.Align.LEFT);
            fancy(time(s.lapTimes[i]), x0 + w - 70, y + 2, 28, b ? 0xFFBEFFDC : Color.WHITE, b ? GREEN : 0xFFDCE4F0, 3, false,
                    Paint.Align.RIGHT);
        }
        plain(String.format(Locale.US, "NEXT RACE IN %d", (int) Math.ceil(s.resultLeft)), cx, y0 + h + 34, 17, 0xCCFFFFFF,
                Paint.Align.CENTER);
    }

    /** The race against others: everyone's place and time (still flying: their lap). */
    private void raceOrder(Game.Snapshot s, Scene sc0) {
        int n = Math.min(8, sc0.standings.size());
        float w = 520, h = 150 + n * 46, x0 = W / 2f - w / 2, y0 = 100;
        pill(x0, y0, x0 + w, y0 + h, 26, 0xE00C0E14);
        String suf = sc0.place == 1 ? "ST" : sc0.place == 2 ? "ND" : sc0.place == 3 ? "RD" : "TH";
        fancy(sc0.place > 0 ? sc0.place + suf + " PLACE" : "FINISH", W / 2f, y0 + 64, 50, sc0.place == 1 ? 0xFFFFEC78 : Color.WHITE,
                sc0.place == 1 ? 0xFFFF9600 : 0xFFFFC83C, 5, true, Paint.Align.CENTER);
        for (int i = 0; i < n; i++) {
            Rival r = sc0.standings.get(i);
            float y = y0 + 128 + i * 46;
            if (r.me) pill(x0 + 18, y - 32, x0 + w - 18, y + 10, 16, 0x55FF7A00);
            fancy(String.valueOf(i + 1), x0 + 56, y, 28, i == 0 ? 0xFFFFEC78 : Color.WHITE, i == 0 ? 0xFFFF9600 : 0xFFDCE4F0, 3,
                    false, Paint.Align.CENTER);
            fill.setColor(r.colour);
            c.drawCircle(x0 + 96, y - 10, 9, fill);
            plain(r.name, x0 + 116, y, 22, Color.WHITE, Paint.Align.LEFT);
            fancy(r.finished ? time(r.total) : "LAP " + Math.max(1, r.lap), x0 + w - 44, y, 26, Color.WHITE, 0xFFDCE4F0, 3, false,
                    Paint.Align.RIGHT);
        }
        plain(String.format(Locale.US, "NEXT RACE IN %d", (int) Math.ceil(s.resultLeft)), W / 2f, y0 + h + 34, 17, 0xCCFFFFFF,
                Paint.Align.CENTER);
    }

    private void toast(Game.Snapshot s, Scene sc0) {
        if (s.phase == Game.Phase.COUNTDOWN) {
            if ("FALSE START".equals(s.toast))
                fancy("FALSE START", W / 2f, 70, 40, 0xFFFFC8C8, RED, 4, true, Paint.Align.CENTER);
            fancy(String.valueOf(Math.max(1, s.countdown)), W / 2f, 250, 150, Color.WHITE, 0xFFFFC83C, 9, true, Paint.Align.CENTER);
            fancy("GET READY", W / 2f, 300, 34, Color.WHITE, 0xFFDCE4F0, 4, true, Paint.Align.CENTER);
            return;
        }
        if (s.phase == Game.Phase.WAITING && s.toast == null) {
            boolean ok = s.pose != null;
            boolean multi = sc0 != null && sc0.field > 1;
            String msg = !ok ? "RACE · SHOW THE COURSE MARKERS" : multi ? "HOLD AT THE START · " + sc0.ready + "/" + sc0.field + " PILOTS READY"
                    : "RACE · " + s.raceLaps + " LAPS · HOLD AT THE START";
            pill(W / 2f - 220, 24, W / 2f + 220, 68, 22, ok ? 0xE600E5FF : PILL);
            plain(msg, W / 2f, 54, 18, ok ? 0xFF00141A : Color.WHITE, Paint.Align.CENTER);
            return;
        }
        if (s.toast != null) {
            if ("FINAL LAP".equals(s.toast)) {
                fancy("FINAL LAP", W / 2f, 80, 48, 0xFFFFEC78, 0xFFFF9600, 5, true, Paint.Align.CENTER);
                if (!Double.isNaN(s.delta) && s.lap > 1) {
                    boolean faster = s.delta < 0;
                    fancy(String.format(Locale.US, "%s  %+.2f", time(s.last), s.delta), W / 2f, 130, 30,
                            faster ? 0xFFBEFFDC : 0xFFFFC8C8, faster ? GREEN : RED, 3.5f, true, Paint.Align.CENTER);
                }
            } else if ("LENS CALIBRATED".equals(s.toast) || "CALIBRATION FAILED".equals(s.toast)
                    || "MARKER MAP SAVED".equals(s.toast) || "MARKER MAP FAILED".equals(s.toast)) {
                fancy(s.toast, W / 2f, 90, 44, s.toastGood ? 0xFFBEFFDC : 0xFFFFC8C8, s.toastGood ? GREEN : RED, 4.5f, true,
                        Paint.Align.CENTER);
            } else if ("COURSE RECORD".equals(s.toast)) {
                fancy("COURSE RECORD", W / 2f, 70, 40, 0xFFEBD7FF, VIOLET, 4.5f, true, Paint.Align.CENTER);
                fancy(time(s.last), W / 2f, 140, 64, 0xFFFFEC78, 0xFFFF9600, 6, true, Paint.Align.CENTER);
            } else if ("GO!".equals(s.toast) || "RESTART".equals(s.toast)) {
                fancy(s.toast, W / 2f, 150, 92, Color.WHITE, 0xFFFFC83C, 7, true, Paint.Align.CENTER);
            } else {
                fancy(s.toast, W / 2f, 70, 34, s.toastGood ? 0xFFBEFFDC : Color.WHITE, s.toastGood ? GREEN : 0xFFDCE4F0, 4, true, Paint.Align.CENTER);
                fancy(time(s.last), W / 2f, 140, 64, 0xFFFFEC78, 0xFFFF9600, 6, true, Paint.Align.CENTER);
                if (!Double.isNaN(s.delta)) {
                    boolean faster = s.delta < 0;
                    fancy(String.format(Locale.US, "%+.2f", s.delta), W / 2f, 188, 34, faster ? 0xFFBEFFDC : 0xFFFFC8C8,
                            faster ? GREEN : RED, 4, true, Paint.Align.CENTER);
                }
            }
        } else if (!s.started && s.pose != null) {
            pill(W / 2f - 150, 24, W / 2f + 150, 68, 22, 0xE600E5FF);
            plain("FLY THROUGH START", W / 2f, 54, 20, 0xFF00141A, Paint.Align.CENTER);
        } else if (!s.started) {
            pill(W / 2f - 170, 24, W / 2f + 170, 68, 22, PILL);
            plain("SHOW THE COURSE MARKERS", W / 2f, 54, 19, Color.WHITE, Paint.Align.CENTER);
        }
    }

    /** Lens calibration: the board corners found, how many views are kept, what to do. */
    private void calibration(Scene sc0) {
        fill.setShader(null);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(CYAN);
        for (int i = 0; i + 1 < sc0.calibPoints.length; i += 2) c.drawCircle(sc0.calibPoints[i], sc0.calibPoints[i + 1], 5, fill);
        pill(W / 2f - 300, 24, W / 2f + 300, 128, 26, 0xE00C0E14);
        fancy("LENS CALIBRATION  " + sc0.calibViews + "/" + LensCalibrator.VIEWS, W / 2f, 72, 34, Color.WHITE, 0xFF78F5FF, 3.5f,
                false, Paint.Align.CENTER);
        plain("Show the printed board from many angles, near and far, centre and edges", W / 2f, 108, 17, 0xCCFFFFFF,
                Paint.Align.CENTER);
        float w = 560, x0 = W / 2f - w / 2;
        pill(x0, 140, x0 + w, 152, 6, 0x66FFFFFF);
        fill.setColor(CYAN);
        c.drawRoundRect(new RectF(x0, 140, x0 + w * Math.min(1f, sc0.calibViews / (float) LensCalibrator.VIEWS), 152), 6, 6, fill);
    }

    /** Marker map measuring: the markers in view outlined, how many course markers are joined, which are missing. */
    private void mapping(Scene sc0) {
        float[] p = sc0.calibPoints;
        line.setColor(CYAN);
        line.setStrokeWidth(4);
        for (int i = 0; i + 7 < p.length; i += 8) {
            Path q = new Path();
            q.moveTo(p[i], p[i + 1]);
            for (int k = 1; k < 4; k++) q.lineTo(p[i + k * 2], p[i + k * 2 + 1]);
            q.close();
            c.drawPath(q, line);
        }
        pill(W / 2f - 320, 24, W / 2f + 320, 128, 26, 0xE00C0E14);
        fancy("MARKER MAP  " + sc0.mapJoined + "/" + sc0.mapTotal + (sc0.mapExtra > 0 ? "  +" + sc0.mapExtra : ""), W / 2f, 72, 34,
                Color.WHITE, 0xFF78F5FF, 3.5f, false, Paint.Align.CENTER);
        boolean done = sc0.mapTotal > 0 && sc0.mapJoined >= sc0.mapTotal;
        plain(done ? "All markers joined: hold still…" : "Move slowly with two markers in view"
                + (sc0.mapMissing.isEmpty() ? "" : "  ·  missing " + sc0.mapMissing), W / 2f, 108, 17, done ? 0xFFBEFFDC : 0xCCFFFFFF,
                Paint.Align.CENTER);
        float w = 560, x0 = W / 2f - w / 2;
        pill(x0, 140, x0 + w, 152, 6, 0x66FFFFFF);
        fill.setColor(done ? GREEN : CYAN);
        c.drawRoundRect(new RectF(x0, 140, x0 + w * Math.min(1f, sc0.mapJoined / (float) Math.max(1, sc0.mapTotal)), 152), 6, 6, fill);
    }

    static String time(double sec) {
        if (Double.isNaN(sec)) return "–";
        if (sec < 60) return String.format(Locale.US, "%.2f", sec);
        return String.format(Locale.US, "%d:%05.2f", (int) (sec / 60), sec % 60);
    }
}
