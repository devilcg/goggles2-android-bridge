// SPDX-License-Identifier: GPL-3.0-or-later
// Draws the MR gates over the camera picture, on GlScaler's OpenGL thread, just before the frame goes to the encoder.
// Each frame: when the tracker thread is free, the camera picture is drawn once more into a small offscreen buffer
// (long side <= 960 px), read back and handed to MarkerTracker (OpenCV) on its own thread; the gates are drawn with the
// latest pose (one detection behind at most): the racing line as dots, then every gate piece (GateModel) sorted far
// to near and drawn as coloured triangles in one batch. The game OSD (Osd, Canvas) goes over it, redrawn ~15x a second.
package com.devilcg.goggles2bridge.mr;

import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.Size;
import org.opencv.imgproc.CLAHE;
import org.opencv.imgproc.Imgproc;

public final class MrRenderer {
    static final int DETECT_MAX = 960;
    static final double OSD_PERIOD_S = 1 / 15.0;

    private static final String VS_C = "attribute vec2 aPos; attribute vec4 aColor; varying vec4 vC;\n"
            + "void main() { gl_Position = vec4(aPos, 0.0, 1.0); vC = aColor; }\n";
    private static final String FS_C = "precision mediump float; varying vec4 vC; void main() { gl_FragColor = vC; }\n";
    private static final String VS_T = "attribute vec2 aPos; attribute vec2 aTex; varying vec2 vTex;\n"
            + "void main() { gl_Position = vec4(aPos, 0.0, 1.0); vTex = aTex; }\n";
    private static final String FS_T = "precision mediump float; varying vec2 vTex; uniform sampler2D sTex;\n"
            + "void main() { gl_FragColor = texture2D(sTex, vTex); }\n";

    private final MrSession session;
    private final Game game;
    private final double hfov;
    private int outW, outH, detW, detH;
    private volatile CameraModel cam;
    private volatile MarkerTracker tracker;
    private volatile LensCalibrator calibrator;     // while a lens calibration runs
    private CLAHE clahe;
    private Track track;

    // offscreen copy for the tracker
    private int fbo, fboTex;
    private ByteBuffer pixels;
    private byte[] bytes;
    private volatile boolean busy;
    private HandlerThread worker;
    private Handler workerHandler;
    private Mat rgba, gray, flipped;

    // drawing: one batch of coloured triangles (x, y, r, g, b, a per vertex)
    private int colorProg, cPos, cColor, texProg, tPos, tTex, tSampler;
    private float[] verts = new float[6 * 30000];
    private int nv;
    private FloatBuffer vbuf = ByteBuffer.allocateDirect(verts.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final FloatBuffer quad = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    @SuppressWarnings("unchecked")
    private List<GateModel.Prim>[][] prims;      // [gate][state] cached pieces
    private int courseVersion;
    private final List<GateModel.Prim> obstaclePrims = new ArrayList<>();
    private final List<Piece> pieces = new ArrayList<>();

    // OSD
    private Osd osd;
    private int osdTex;
    private double osdT = -1;
    private final Osd.Scene scene = new Osd.Scene();
    private int vx, vy, vw, vh;

    /** {@code hfovDeg}: the camera's horizontal field of view, used without a calibration. */
    public MrRenderer(MrSession session, double hfovDeg) {
        this.session = session;
        this.game = session.game;
        this.hfov = hfovDeg;
    }

    private static double now() { return SystemClock.elapsedRealtimeNanos() / 1e9; }

    /** On the OpenGL thread with the context current: output {@code outW}x{@code outH}, camera {@code inW}x{@code inH}. */
    @SuppressWarnings("unchecked")
    public void setup(int outW, int outH, int inW, int inH) {
        this.outW = outW;
        this.outH = outH;
        double s = Math.min(1.0, DETECT_MAX / (double) Math.max(inW, inH));
        detW = Math.max(2, (int) Math.round(inW * s) & ~1);
        detH = Math.max(2, (int) Math.round(inH * s) & ~1);
        CameraModel calibrated = CameraModel.fromCalib(session.calib(), detW, detH);
        cam = calibrated != null ? calibrated : CameraModel.fromHfov(detW, detH, hfov);
        tracker = new MarkerTracker(game.course(), cam);
        track = new Track(game.course());
        int ng = game.course().gates().size();
        prims = new List[ng][3];

        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        fboTex = id[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, detW, detH, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glGenFramebuffers(1, id, 0);
        fbo = id[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex, 0);
        int status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("MR framebuffer incomplete: " + status);
        pixels = ByteBuffer.allocateDirect(detW * detH * 4).order(ByteOrder.nativeOrder());
        bytes = new byte[detW * detH * 4];

        colorProg = link(compile(GLES20.GL_VERTEX_SHADER, VS_C), compile(GLES20.GL_FRAGMENT_SHADER, FS_C));
        cPos = GLES20.glGetAttribLocation(colorProg, "aPos");
        cColor = GLES20.glGetAttribLocation(colorProg, "aColor");
        texProg = link(compile(GLES20.GL_VERTEX_SHADER, VS_T), compile(GLES20.GL_FRAGMENT_SHADER, FS_T));
        tPos = GLES20.glGetAttribLocation(texProg, "aPos");
        tTex = GLES20.glGetAttribLocation(texProg, "aTex");
        tSampler = GLES20.glGetUniformLocation(texProg, "sTex");

        osd = new Osd(track, game.course().gates(), game.course().obstacles());
        courseVersion = game.course().version;
        GLES20.glGenTextures(1, id, 0);
        osdTex = id[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, osdTex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, osd.bitmap, 0);

        worker = new HandlerThread("mr-tracker");
        worker.start();
        workerHandler = new Handler(worker.getLooper());
    }

    /** On the OpenGL thread, after the camera picture was drawn into the output at viewport (vx, vy, vw, vh).
     *  {@code drawCamera} draws the camera picture into the current framebuffer and viewport. */
    public void frame(Runnable drawCamera, int vx, int vy, int vw, int vh) {
        this.vx = vx; this.vy = vy; this.vw = vw; this.vh = vh;
        if (!busy && workerHandler != null) {
            busy = true;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo);
            GLES20.glViewport(0, 0, detW, detH);
            drawCamera.run();
            pixels.position(0);
            GLES20.glReadPixels(0, 0, detW, detH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            pixels.position(0);
            pixels.get(bytes);
            final double t = now();
            if (!workerHandler.post(() -> track(t))) busy = false;
        }
        double t = now();
        if (game.course().version != courseVersion) courseChanged();
        Game.Snapshot s = game.snapshot(t);
        session.sfx.update(game.sounds(), s.music);
        Lobby lobby = session.lobby();
        java.util.List<Lobby.Pilot> pilots = lobby == null ? java.util.Collections.emptyList() : lobby.rivals(t);
        if (lobby != null) game.holdStart(lobby.holdStart(t));
        this.pilots = pilots;
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glViewport(vx, vy, vw, vh);
        nv = 0;
        if (s.pose != null) buildScene(s);
        drawBatch();
        GLES20.glViewport(0, 0, outW, outH);
        if (t - osdT >= OSD_PERIOD_S) {
            osdT = t;
            fillScene(s);
            osd.draw(s, scene);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, osdTex);
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, osd.bitmap);
        }
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);   // the bitmap is premultiplied
        drawOsd();
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    // ---------------------------------------------------------------- tracker thread

    private void track(double t) {
        try {
            if (rgba == null) {
                rgba = new Mat(detH, detW, CvType.CV_8UC4);
                gray = new Mat();
                flipped = new Mat();
            }
            rgba.put(0, 0, bytes);
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY);
            Core.flip(gray, flipped, 0);                  // OpenGL rows run bottom-up
            if (clahe == null) clahe = Imgproc.createCLAHE(2.0, new Size(8, 8));
            clahe.apply(flipped, gray);                   // local contrast: dim rooms, analog haze
            if (session.calibrating()) {
                calibrate(gray, t);
                game.update(null, null, t);
                return;
            }
            if (calibrator != null) { calibrator.release(); calibrator = null; }   // cancelled
            if (session.mapping()) {
                measure(gray, t);
                game.update(null, null, t);
                return;
            }
            mapper = null;
            MarkerTracker.Result r = tracker.update(gray);
            game.update(r.pose, r.seen, t);
        } catch (RuntimeException e) {
            game.update(null, null, t);
        } finally {
            busy = false;
        }
    }

    // marker map measuring (tracker thread writes, OSD reads)
    private MarkerMap mapper;
    private double completeSince = -1;
    private volatile float[] mapCorners = new float[0];
    private volatile int mapJoined, mapTotal, mapExtra;
    private volatile String mapMissing = "";

    /** One picture of a marker map measurement; done once every course marker has been joined for 3 s (or asked). */
    private void measure(Mat g, double t) {
        if (mapper == null) { mapper = new MarkerMap(game.course()); completeSince = -1; }
        MarkerTracker.Seen s = tracker.observe(g, mapper::size);
        mapper.add(s.ids, s.R, s.t);
        mapCorners = s.corners;
        java.util.TreeSet<Integer> joined = mapper.connected();
        int inCourse = 0;
        for (int id : joined) if (mapper.inCourse(id)) inCourse++;
        mapJoined = inCourse;
        mapExtra = joined.size() - inCourse;
        mapTotal = game.course().markerList().size();
        StringBuilder m = new StringBuilder();
        for (int id : mapper.missing()) m.append(m.length() == 0 ? "" : ", ").append(id);
        mapMissing = m.toString();
        boolean done = mapper.complete();
        if (done && completeSince < 0) completeSince = t;
        if (!done) completeSince = -1;
        if ((done && t - completeSince >= 3) || session.finishRequested()) {
            MarkerMap.Result r = mapper.solve();
            mapper = null;
            if (r != null) game.course().useMeasured(r.corners);
            session.mappingDone(r);
        }
    }

    /** One picture of a lens calibration; with enough views, solve and switch to the new lens. */
    private void calibrate(Mat g, double t) {
        if (calibrator == null) calibrator = new LensCalibrator(detW, detH);
        if (calibrator.add(g, t) < LensCalibrator.VIEWS) return;
        String json = calibrator.solve();
        calibrator.release();
        calibrator = null;
        CameraModel c = CameraModel.fromCalib(json, detW, detH);
        if (c != null) {
            MarkerTracker old = tracker;
            cam = c;
            tracker = new MarkerTracker(game.course(), c);
            old.release();
        }
        session.calibrationDone(c != null ? json : null);
    }

    // ---------------------------------------------------------------- scene

    /** A run of triangles drawn together, sorted by distance. */
    private static final class Piece {
        final double depth;
        final float[] v;
        final int n;
        Piece(double depth, float[] v, int n) { this.depth = depth; this.v = v; this.n = n; }
    }

    private float ndcX(double u) { return (float) (u / detW * 2 - 1); }
    private float ndcY(double v) { return (float) (1 - v / detH * 2); }

    private List<GateModel.Prim> primsOf(int i, int state) {
        List<GateModel.Prim> p = prims[i][state];
        if (p == null) {
            p = new ArrayList<>();
            GateModel.build(game.course().gates().get(i), state, p);
            prims[i][state] = p;
        }
        return p;
    }

    private void buildScene(Game.Snapshot s) {
        Pose pose = s.pose;
        int ng = Math.min(prims.length, s.passed.length);
        Tri under = new Tri();
        pieces.clear();
        // floor shadows first
        for (int i = 0; i < ng; i++)
            for (GateModel.Prim p : primsOf(i, state(s, i)))
                if (p.kind == GateModel.Prim.SHADOW) poly(under, pose, p.pts, p.rgba);
        // racing line dots: the leg to the next gate in cyan
        int from = (s.next - 1 + ng) % Math.max(ng, 1);
        for (int i = 0; i < track.pts.length; i++) {
            double[] c = V.add(V.mv(pose.R, track.pts[i]), pose.t);
            if (c[2] < 0.25) continue;
            boolean leg = ng > 1 && track.onLeg(i, from, s.next);
            double[] px = cam.toPixel(c);
            float r = (float) Math.max(1.5, Math.min(8, cam.fx * (leg ? 0.011 : 0.007) / c[2]));
            float[] col = leg ? new float[]{0f, 0.9f, 1f, 0.95f} : new float[]{1f, 1f, 1f, 0.6f};
            under.quad(px[0] - r, px[1] - r, px[0] + r, px[1] - r, px[0] + r, px[1] + r, px[0] - r, px[1] + r, col);
        }
        append(under.v, under.n);
        // gate pieces, far to near
        for (int i = 0; i < ng; i++) {
            for (GateModel.Prim p : primsOf(i, state(s, i))) {
                if (p.kind == GateModel.Prim.POLY) {
                    Tri t = new Tri();
                    double d = poly(t, pose, p.pts, p.rgba);
                    if (t.n > 0) pieces.add(new Piece(d, t.v, t.n));
                } else if (p.kind == GateModel.Prim.LINE) {
                    int segs = p.closed ? p.pts.length : p.pts.length - 1;
                    for (int k = 0; k < segs; k++) segment(pose, p, p.pts[k], p.pts[(k + 1) % p.pts.length]);
                }
            }
        }
        for (Obstacle o : game.course().obstacles()) {
            obstaclePrims.clear();
            ObstacleModel.build(o, s.obstacleT, obstaclePrims);
            for (GateModel.Prim p : obstaclePrims) {
                if (p.kind == GateModel.Prim.LINE) segment(pose, p, p.pts[0], p.pts[1]);
                else {
                    Tri tri = new Tri();
                    double d = poly(tri, pose, p.pts, p.rgba);
                    if (tri.n > 0) pieces.add(new Piece(p.kind == GateModel.Prim.SHADOW ? d + 50 : d, tri.v, tri.n));
                }
            }
        }
        if (s.ghost != null) ghost(pose, s.ghost, GHOST, 1f);
        double[][] coins = game.coins();
        double spin = now() * 5;
        for (int i = 0; i < coins.length && i < s.coinTaken.length; i++) if (!s.coinTaken[i]) coin(pose, coins[i], spin + i * 0.7);
        for (Game.Burst b : s.bursts) burst(pose, b, now() - b.t);
        double tn = now();
        for (Lobby.Pilot p : pilots) {
            if (tn - p.posT > 1.0) continue;                 // not tracked lately: not drawn
            int c = Lobby.COLOURS[p.colour];
            ghost(pose, new double[]{p.pos[0], p.pos[1], p.pos[2]},
                    new float[]{((c >> 16) & 255) / 255f, ((c >> 8) & 255) / 255f, (c & 255) / 255f}, 1.6f);
        }
        pieces.sort((a, b) -> Double.compare(b.depth, a.depth));
        for (Piece p : pieces) append(p.v, p.n);
    }

    /** Gates added while flying (or obstacles changed): the line, the cached pieces, the OSD map and the coins. */
    private void courseChanged() {
        courseVersion = game.course().version;
        track = new Track(game.course());
        prims = new List[game.course().gates().size()][3];
        osd = new Osd(track, game.course().gates(), game.course().obstacles());
        game.courseChanged();
    }

    static final float[] GHOST = {0.78f, 0.52f, 1f};

    /** The best lap's ghost: a translucent violet drone (body, four rotors) with a soft glow, facing the camera. */
    private java.util.List<Lobby.Pilot> pilots = java.util.Collections.emptyList();

    private void ghost(Pose pose, double[] w, float[] GHOST, float solid) {
        double[] c = V.add(V.mv(pose.R, w), pose.t);
        if (c[2] < 0.15) return;
        double[] px = cam.toPixel(c);
        double r = cam.fx * 0.075 / c[2];                  // ~15 cm drone
        if (r < 2) return;
        Tri t = new Tri();
        disc(t, px[0], px[1], r * 2.4, new float[]{GHOST[0], GHOST[1], GHOST[2], 0.10f * solid});
        disc(t, px[0], px[1], r * 1.5, new float[]{GHOST[0], GHOST[1], GHOST[2], 0.16f * solid});
        float[] arm = {GHOST[0], GHOST[1], GHOST[2], Math.min(1f, 0.55f * solid)},
                rotor = {mix(GHOST[0], 1, 0.5f), mix(GHOST[1], 1, 0.5f), mix(GHOST[2], 1, 0.5f), Math.min(1f, 0.42f * solid)};
        for (int k = 0; k < 4; k++) {
            double a = Math.PI / 4 + k * Math.PI / 2, ex = px[0] + Math.cos(a) * r, ey = px[1] + Math.sin(a) * r * 0.55;
            t.thick(new double[]{px[0], px[1]}, new double[]{ex, ey}, Math.max(1.5, r * 0.14), arm);
            disc(t, ex, ey, r * 0.42, rotor);
        }
        disc(t, px[0], px[1], r * 0.32, new float[]{1f, 0.94f, 1f, 0.75f});
        pieces.add(new Piece(c[2], t.v, t.n));
    }

    static final float[] GOLD_RIM = {0.78f, 0.45f, 0.02f, 1f}, GOLD_FACE = {1f, 0.80f, 0.15f, 1f}, GOLD_HI = {1f, 0.97f, 0.7f, 1f};

    /** A gold coin turning about the vertical. */
    private void coin(Pose pose, double[] w, double phase) {
        double[] c = V.add(V.mv(pose.R, w), pose.t);
        if (c[2] < 0.12) return;
        double[] px = cam.toPixel(c);
        double r = cam.fx * 0.055 / c[2];
        if (r < 1.5 || px[0] < -r || px[1] < -r || px[0] > detW + r || px[1] > detH + r) return;
        double sx = Math.max(0.12, Math.abs(Math.cos(phase)));
        Tri t = new Tri();
        oval(t, px[0], px[1], r * 1.6, r * 1.6, new float[]{1f, 0.85f, 0.2f, 0.13f});      // glow
        oval(t, px[0], px[1], r * sx, r, GOLD_RIM);
        oval(t, px[0], px[1], r * sx * 0.78, r * 0.78, GOLD_FACE);
        oval(t, px[0] - r * sx * 0.2, px[1] - r * 0.25, r * sx * 0.22, r * 0.3, GOLD_HI);
        pieces.add(new Piece(c[2], t.v, t.n));
    }

    private static void oval(Tri t, double x, double y, double rx, double ry, float[] col) {
        int n = 12;
        for (int k = 0; k < n; k++) {
            double a0 = 2 * Math.PI * k / n, a1 = 2 * Math.PI * (k + 1) / n;
            t.tri(new double[]{x, y}, new double[]{x + Math.cos(a0) * rx, y + Math.sin(a0) * ry},
                    new double[]{x + Math.cos(a1) * rx, y + Math.sin(a1) * ry}, col);
        }
    }

    /** A passed gate: a ring growing out of its opening, and sparks flying off it, fading in 0.7 s. */
    private void burst(Pose pose, Game.Burst b, double age) {
        if (age < 0 || age > 0.7) return;
        double k = age / 0.7, rad = b.size * (0.45 + 0.9 * k);
        float alpha = (float) (1 - k);
        float[] col = b.perfect ? new float[]{1f, 0.85f, 0.25f, alpha} : new float[]{0.2f, 0.95f, 1f, alpha};
        double[] up = {0, 0, 1};
        int n = 24;
        double[][] ring = new double[n][];
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            ring[i] = V.add(b.centre, V.add(V.mul(b.across, Math.cos(a) * rad), V.mul(up, Math.sin(a) * rad)));
        }
        GateModel.Prim p = GateModel.Prim.neon(ring, col, 0.02 * (1 - k * 0.5));
        for (int i = 0; i < n; i++) segment(pose, p, ring[i], ring[(i + 1) % n]);
        if (b.perfect) {                                 // sparks
            GateModel.Prim sp = GateModel.Prim.neon(null, new float[]{1f, 1f, 0.8f, alpha}, 0.012);
            for (int i = 0; i < 12; i++) {
                double a = 2 * Math.PI * i / 12 + 0.3;
                double[] dir = V.add(V.mul(b.across, Math.cos(a)), V.mul(up, Math.sin(a)));
                double r0 = b.size * (0.5 + 1.4 * k), r1 = r0 + b.size * 0.25;
                segment(pose, sp, V.add(b.centre, V.mul(dir, r0)), V.add(b.centre, V.mul(dir, r1)));
            }
        }
    }

    private static void disc(Tri t, double x, double y, double r, float[] col) {
        int n = 14;
        for (int k = 0; k < n; k++) {
            double a0 = 2 * Math.PI * k / n, a1 = 2 * Math.PI * (k + 1) / n;
            t.tri(new double[]{x, y}, new double[]{x + Math.cos(a0) * r, y + Math.sin(a0) * r},
                    new double[]{x + Math.cos(a1) * r, y + Math.sin(a1) * r}, col);
        }
    }

    private static int state(Game.Snapshot s, int i) {
        return s.passed[i] && !(i == 0 && s.next == 0) ? GateModel.PASSED : i == s.next ? GateModel.NEXT : GateModel.UPCOMING;
    }

    /** Polygon clipped at the near plane into triangles (pixels -> NDC); returns its mean depth. */
    private double poly(Tri t, Pose pose, double[][] pts, float[] rgba) {
        List<double[]> px = cam.projectPoly(pose, pts, 0.03);
        if (px == null) return 0;
        double d = 0;
        for (double[] w : pts) d += V.add(V.mv(pose.R, w), pose.t)[2];
        for (int k = 1; k + 1 < px.size(); k++) t.tri(px.get(0), px.get(k), px.get(k + 1), rgba);
        return d / pts.length;
    }

    /** One line segment with a width in metres; neon ones get two halos and a bright core. */
    private void segment(Pose pose, GateModel.Prim p, double[] w0, double[] w1) {
        double[] a = V.add(V.mv(pose.R, w0), pose.t), b = V.add(V.mv(pose.R, w1), pose.t);
        double near = 0.03;
        if (a[2] < near && b[2] < near) return;
        if (a[2] < near) a = V.add(a, V.mul(V.sub(b, a), (near - a[2]) / (b[2] - a[2])));
        if (b[2] < near) b = V.add(b, V.mul(V.sub(a, b), (near - b[2]) / (a[2] - b[2])));
        double z = (a[2] + b[2]) / 2;
        double[] pa = cam.toPixel(a), pb = cam.toPixel(b);
        double wpx = Math.max(1.2, cam.fx * p.width / z);
        Tri t = new Tri();
        float[] c = p.rgba;
        if (p.glow > 0) {
            t.thick(pa, pb, wpx * 4.2, new float[]{c[0], c[1], c[2], 0.10f * p.glow * c[3]});
            t.thick(pa, pb, wpx * 2.2, new float[]{c[0], c[1], c[2], 0.22f * p.glow * c[3]});
            t.thick(pa, pb, wpx, new float[]{mix(c[0], 1, 0.25f), mix(c[1], 1, 0.25f), mix(c[2], 1, 0.25f), c[3]});
            t.thick(pa, pb, wpx * 0.38, new float[]{mix(c[0], 1, 0.8f), mix(c[1], 1, 0.8f), mix(c[2], 1, 0.8f), c[3]});
        } else {
            t.thick(pa, pb, wpx, c);
        }
        pieces.add(new Piece(z, t.v, t.n));
    }

    private static float mix(float a, float b, float k) { return a + (b - a) * k; }

    /** Triangles in NDC with a colour per vertex. */
    private final class Tri {
        float[] v = new float[6 * 24];
        int n;

        void vert(double u, double vv, float[] c) {
            if ((n + 1) * 6 > v.length) v = java.util.Arrays.copyOf(v, v.length * 2);
            int o = n * 6;
            v[o] = ndcX(u); v[o + 1] = ndcY(vv); v[o + 2] = c[0]; v[o + 3] = c[1]; v[o + 4] = c[2]; v[o + 5] = c[3];
            n++;
        }

        void tri(double[] a, double[] b, double[] c, float[] col) { vert(a[0], a[1], col); vert(b[0], b[1], col); vert(c[0], c[1], col); }

        void quad(double x0, double y0, double x1, double y1, double x2, double y2, double x3, double y3, float[] col) {
            vert(x0, y0, col); vert(x1, y1, col); vert(x2, y2, col);
            vert(x0, y0, col); vert(x2, y2, col); vert(x3, y3, col);
        }

        /** Segment a-b as a quad {@code width} pixels wide, a little longer at both ends to close the joints. */
        void thick(double[] a, double[] b, double width, float[] col) {
            double dx = b[0] - a[0], dy = b[1] - a[1], len = Math.hypot(dx, dy);
            if (len < 1e-6) return;
            dx /= len; dy /= len;
            double h = width / 2, ex = dx * h * 0.6, ey = dy * h * 0.6, nx = -dy * h, ny = dx * h;
            quad(a[0] - ex + nx, a[1] - ey + ny, b[0] + ex + nx, b[1] + ey + ny, b[0] + ex - nx, b[1] + ey - ny,
                    a[0] - ex - nx, a[1] - ey - ny, col);
        }
    }

    private void append(float[] v, int n) {
        int need = (nv + n) * 6;
        if (need > verts.length) {
            verts = java.util.Arrays.copyOf(verts, Math.max(need, verts.length * 2));
            vbuf = ByteBuffer.allocateDirect(verts.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        }
        System.arraycopy(v, 0, verts, nv * 6, n * 6);
        nv += n;
    }

    private void drawBatch() {
        if (nv == 0) return;
        vbuf.clear();
        vbuf.put(verts, 0, nv * 6);
        GLES20.glUseProgram(colorProg);
        vbuf.position(0);
        GLES20.glVertexAttribPointer(cPos, 2, GLES20.GL_FLOAT, false, 24, vbuf);
        GLES20.glEnableVertexAttribArray(cPos);
        vbuf.position(2);
        GLES20.glVertexAttribPointer(cColor, 4, GLES20.GL_FLOAT, false, 24, vbuf);
        GLES20.glEnableVertexAttribArray(cColor);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, nv);
        GLES20.glDisableVertexAttribArray(cPos);
        GLES20.glDisableVertexAttribArray(cColor);
    }

    // ---------------------------------------------------------------- OSD

    /** Detection pixel -> OSD pixel (1280x720 over the whole output). */
    private float[] toOsd(double[] px) {
        double x = vx + px[0] / detW * vw, yTop = (outH - vy - vh) + px[1] / detH * vh;
        return new float[]{(float) (x * Osd.W / outW), (float) (yTop * Osd.H / outH)};
    }

    private void fillScene(Game.Snapshot s) {
        scene.board = null;
        scene.nextLabel = null;
        scene.drone = null;
        scene.ghost = null;
        scene.ghostLabel = null;
        Lobby lobby = session.lobby();
        double tn = now();
        java.util.List<Lobby.Pilot> pl = pilots;
        scene.pilots = new java.util.ArrayList<>();
        for (Lobby.Pilot p : pl) {
            Osd.Rival r = new Osd.Rival();
            r.name = p.name;
            r.colour = Lobby.COLOURS[p.colour];
            r.lap = p.lap;
            r.finished = p.finished();
            r.total = p.total;
            if (tn - p.posT < 1.0) {
                r.map = new double[]{p.pos[0], p.pos[1]};
                if (s.pose != null) {
                    double[] q = cam.project(s.pose, new double[]{p.pos[0], p.pos[1], p.pos[2] + 0.14});
                    if (q != null) r.label = toOsd(q);
                }
            }
            scene.pilots.add(r);
        }
        scene.place = lobby == null ? 0 : lobby.place(tn);
        scene.field = pl.size() + 1;
        int[] rc = lobby == null ? new int[]{0, 0} : lobby.readyCount(tn);
        scene.ready = rc[0];
        scene.standings = new java.util.ArrayList<>();
        if (lobby != null && !pl.isEmpty())
            for (Lobby.Pilot p : lobby.standings(tn)) {
                Osd.Rival r = new Osd.Rival();
                r.name = p == lobby.me ? "YOU" : p.name;
                r.colour = Lobby.COLOURS[p.colour];
                r.lap = p.lap;
                r.finished = p.finished();
                r.total = p.total;
                r.me = p == lobby.me;
                scene.standings.add(r);
            }
        LensCalibrator lc = calibrator;
        scene.calibViews = session.calibrating() ? (lc != null ? lc.views() : 0) : -1;
        scene.mapping = session.mapping();
        scene.mapJoined = mapJoined;
        scene.mapTotal = mapTotal;
        scene.mapExtra = mapExtra;
        scene.mapMissing = mapMissing;
        float[] pts = scene.mapping ? mapCorners : lc != null ? lc.seen : new float[0];
        float[] o = new float[pts.length];
        for (int i = 0; i + 1 < pts.length; i += 2) {
            float[] q = toOsd(new double[]{pts[i], pts[i + 1]});
            o[i] = q[0]; o[i + 1] = q[1];
        }
        scene.calibPoints = o;
        scene.radio = session.telemetryLive();
        scene.linkQuality = session.crsf.state.linkQuality;
        scene.voltage = session.crsf.state.voltage;
        if (s.pose == null) return;
        List<Gate> gates = game.course().gates();
        if (!gates.isEmpty()) {
            Gate g0 = gates.get(0);
            double[] p = cam.project(s.pose, new double[]{g0.base[0], g0.base[1], g0.top() + 0.1});
            if (p != null) scene.board = toOsd(p);
            if (s.next >= 0 && s.next < gates.size()) {
                Gate g = gates.get(s.next);
                double[] c = g.centre();
                double[] q = cam.project(s.pose, new double[]{c[0], c[1], g.top() + (s.next == 0 ? 0.32 : 0.04)});
                if (q != null) scene.nextLabel = toOsd(q);
            }
        }
        if (s.ghost != null) {
            scene.ghost = new double[]{s.ghost[0], s.ghost[1]};
            double[] q = cam.project(s.pose, new double[]{s.ghost[0], s.ghost[1], s.ghost[2] + 0.12});
            if (q != null) scene.ghostLabel = toOsd(q);
        }
        double[] pos = s.pose.position();
        double[] fwd = V.mtv(s.pose.R, new double[]{0, 0, 1});
        scene.drone = new double[]{pos[0], pos[1]};
        scene.heading = Math.atan2(fwd[0], fwd[1]);
    }

    private void drawOsd() {
        quad.clear();
        quad.put(new float[]{-1, -1, 0, 1, 1, -1, 1, 1, -1, 1, 0, 0, 1, 1, 1, 0});
        GLES20.glUseProgram(texProg);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, osdTex);
        GLES20.glUniform1i(tSampler, 0);
        quad.position(0);
        GLES20.glVertexAttribPointer(tPos, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(tPos);
        quad.position(2);
        GLES20.glVertexAttribPointer(tTex, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(tTex);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(tPos);
        GLES20.glDisableVertexAttribArray(tTex);
    }

    // ---------------------------------------------------------------- setup helpers

    private static int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("MR shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private static int link(int vs, int fs) {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, vs);
        GLES20.glAttachShader(p, fs);
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("MR program: " + GLES20.glGetProgramInfoLog(p));
        return p;
    }

    /** On the OpenGL thread, before the context goes. */
    public void release() {
        HandlerThread w = worker;
        worker = null;
        workerHandler = null;
        if (w != null) {
            Handler h = new Handler(w.getLooper());
            h.post(() -> {
                if (tracker != null) tracker.release();
                if (calibrator != null) calibrator.release();
                if (rgba != null) { rgba.release(); gray.release(); flipped.release(); }
            });
            w.quitSafely();
        }
        if (fbo != 0) GLES20.glDeleteFramebuffers(1, new int[]{fbo}, 0);
        if (fboTex != 0) GLES20.glDeleteTextures(1, new int[]{fboTex}, 0);
        if (osdTex != 0) GLES20.glDeleteTextures(1, new int[]{osdTex}, 0);
        if (colorProg != 0) GLES20.glDeleteProgram(colorProg);
        if (texProg != 0) GLES20.glDeleteProgram(texProg);
        if (osd != null) osd.bitmap.recycle();
    }
}
