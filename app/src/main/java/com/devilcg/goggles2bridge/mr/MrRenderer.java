// SPDX-License-Identifier: GPL-3.0-or-later
// Draws the MR gates over the camera picture, on GlScaler's OpenGL thread, just before the frame goes to the encoder.
// Each frame: when the tracker thread is free, the camera picture is drawn once more into a small offscreen buffer
// (long side <= 960 px), read back and handed to MarkerTracker (OpenCV) on its own thread; the gates are drawn with the
// latest pose (one detection behind at most). A heads-up display (marker status, gate, lap time) sits top left.
package com.devilcg.goggles2bridge.mr;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Typeface;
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
import org.opencv.imgproc.Imgproc;

public final class MrRenderer {
    static final int DETECT_MAX = 960;
    private static final float GATE_ALPHA = 0.85f;
    private static final float[] GATE = {230 / 255f, 40 / 255f, 180 / 255f}, PASSED = {60 / 255f, 200 / 255f, 60 / 255f},
            NEXT = {1f, 215 / 255f, 0f}, MARKER = {80 / 255f, 220 / 255f, 80 / 255f};

    private static final String VS_C = "attribute vec2 aPos; void main() { gl_Position = vec4(aPos, 0.0, 1.0); }\n";
    private static final String FS_C = "precision mediump float; uniform vec4 uColor; void main() { gl_FragColor = uColor; }\n";
    private static final String VS_T = "attribute vec2 aPos; attribute vec2 aTex; varying vec2 vTex;\n"
            + "void main() { gl_Position = vec4(aPos, 0.0, 1.0); vTex = aTex; }\n";
    private static final String FS_T = "precision mediump float; varying vec2 vTex; uniform sampler2D sTex;\n"
            + "void main() { gl_FragColor = texture2D(sTex, vTex); }\n";

    private final Game game;
    private final double hfov;
    private int outW, outH, detW, detH;
    private CameraModel cam;
    private MarkerTracker tracker;

    // offscreen copy for the tracker
    private int fbo, fboTex;
    private ByteBuffer pixels;
    private byte[] bytes;
    private volatile boolean busy;
    private HandlerThread worker;
    private Handler workerHandler;
    private Mat rgba, gray, flipped;

    // drawing
    private int colorProg, cPos, cColor, texProg, tPos, tTex, tSampler;
    private final FloatBuffer scratch = ByteBuffer.allocateDirect(64 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();

    // heads-up display
    private int hudTex;
    private Bitmap hud;
    private Canvas hudCanvas;
    private final Paint hudText = new Paint(Paint.ANTI_ALIAS_FLAG), hudBox = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String hudKey = "";
    private float sc;

    /** {@code hfovDeg}: the camera's horizontal field of view, used without a calibration. */
    public MrRenderer(Game game, double hfovDeg) {
        this.game = game;
        this.hfov = hfovDeg;
    }

    private static double now() { return SystemClock.elapsedRealtimeNanos() / 1e9; }

    /** On the OpenGL thread with the context current: output {@code outW}x{@code outH}, camera {@code inW}x{@code inH}. */
    public void setup(int outW, int outH, int inW, int inH) {
        this.outW = outW;
        this.outH = outH;
        double s = Math.min(1.0, DETECT_MAX / (double) Math.max(inW, inH));
        detW = Math.max(2, (int) Math.round(inW * s) & ~1);
        detH = Math.max(2, (int) Math.round(inH * s) & ~1);
        cam = CameraModel.fromHfov(detW, detH, hfov);
        tracker = new MarkerTracker(game.course(), cam);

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
        cColor = GLES20.glGetUniformLocation(colorProg, "uColor");
        texProg = link(compile(GLES20.GL_VERTEX_SHADER, VS_T), compile(GLES20.GL_FRAGMENT_SHADER, FS_T));
        tPos = GLES20.glGetAttribLocation(texProg, "aPos");
        tTex = GLES20.glGetAttribLocation(texProg, "aTex");
        tSampler = GLES20.glGetUniformLocation(texProg, "sTex");

        sc = outH / 720f;
        hud = Bitmap.createBitmap(Math.round(680 * sc), Math.round(200 * sc), Bitmap.Config.ARGB_8888);
        hudCanvas = new Canvas(hud);
        hudText.setTextSize(26 * sc);
        hudText.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        hudBox.setColor(Color.argb(170, 0, 0, 0));
        GLES20.glGenTextures(1, id, 0);
        hudTex = id[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, hudTex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, hud, 0);

        worker = new HandlerThread("mr-tracker");
        worker.start();
        workerHandler = new Handler(worker.getLooper());
    }

    /** On the OpenGL thread, after the camera picture was drawn into the output at viewport (vx, vy, vw, vh).
     *  {@code drawCamera} draws the camera picture into the current framebuffer and viewport. */
    public void frame(Runnable drawCamera, int vx, int vy, int vw, int vh) {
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
        Game.Snapshot s = game.snapshot(now());
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glViewport(vx, vy, vw, vh);
        if (s.pose != null) {
            drawMarkers(s);
            drawGates(s);
        }
        GLES20.glViewport(0, 0, outW, outH);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);   // the bitmap is premultiplied
        drawHud(s);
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
            MarkerTracker.Result r = tracker.update(flipped);
            game.update(r.pose, r.seen, t);
        } catch (RuntimeException e) {
            game.update(null, null, t);
        } finally {
            busy = false;
        }
    }

    // ---------------------------------------------------------------- drawing

    private float ndcX(double u) { return (float) (u / detW * 2 - 1); }
    private float ndcY(double v) { return (float) (1 - v / detH * 2); }

    private void polygon(List<double[]> px, float[] rgb, float alpha, int mode) {
        scratch.clear();
        for (double[] p : px) scratch.put(ndcX(p[0])).put(ndcY(p[1]));
        scratch.position(0);
        GLES20.glUseProgram(colorProg);
        GLES20.glUniform4f(cColor, rgb[0], rgb[1], rgb[2], alpha);
        GLES20.glVertexAttribPointer(cPos, 2, GLES20.GL_FLOAT, false, 8, scratch);
        GLES20.glEnableVertexAttribArray(cPos);
        GLES20.glDrawArrays(mode, 0, px.size());
        GLES20.glDisableVertexAttribArray(cPos);
    }

    private void drawMarkers(Game.Snapshot s) {
        GLES20.glLineWidth(3 * sc);
        for (int id : s.seen) {
            double[][] corners = game.course().markerCorners(id);
            if (corners == null) continue;
            List<double[]> px = new ArrayList<>(4);
            for (double[] c : corners) {
                double[] p = cam.project(s.pose, c);
                if (p == null) { px = null; break; }
                px.add(p);
            }
            if (px != null) polygon(px, MARKER, 1f, GLES20.GL_LINE_LOOP);
        }
    }

    private void drawGates(Game.Snapshot s) {
        List<Gate> gates = game.course().gates();
        int n = Math.min(gates.size(), s.passed.length);
        Integer[] order = new Integer[n];
        double[] dist = new double[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
            dist[i] = s.pose.distanceTo(gates.get(i).centre());
        }
        java.util.Arrays.sort(order, (a, b) -> Double.compare(dist[b], dist[a]));   // far to near
        for (int i : order) {
            float[] color = s.passed[i] ? PASSED : i == s.next ? NEXT : GATE;
            for (double[][] quad : gates.get(i).bars()) {
                List<double[]> px = cam.projectPoly(s.pose, quad, 0.02);
                if (px != null) polygon(px, color, GATE_ALPHA, GLES20.GL_TRIANGLE_FAN);
            }
        }
    }

    private void drawHud(Game.Snapshot s) {
        String key = s.status + "\n" + String.join("\n", s.hud);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, hudTex);
        if (!key.equals(hudKey)) {
            hudKey = key;
            renderHud(s);
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, hud);
        }
        float ox = 20 * sc, oy = 20 * sc;
        float x0 = -1 + 2 * ox / outW, x1 = -1 + 2 * (ox + hud.getWidth()) / outW;
        float yt = 1 - 2 * oy / outH, yb = 1 - 2 * (oy + hud.getHeight()) / outH;
        scratch.clear();
        scratch.put(new float[]{x0, yb, 0, 1, x1, yb, 1, 1, x0, yt, 0, 0, x1, yt, 1, 0});
        GLES20.glUseProgram(texProg);
        GLES20.glUniform1i(tSampler, 0);
        scratch.position(0);
        GLES20.glVertexAttribPointer(tPos, 2, GLES20.GL_FLOAT, false, 16, scratch);
        GLES20.glEnableVertexAttribArray(tPos);
        scratch.position(2);
        GLES20.glVertexAttribPointer(tTex, 2, GLES20.GL_FLOAT, false, 16, scratch);
        GLES20.glEnableVertexAttribArray(tTex);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(tPos);
        GLES20.glDisableVertexAttribArray(tTex);
    }

    private void renderHud(Game.Snapshot s) {
        hudCanvas.drawColor(0, PorterDuff.Mode.CLEAR);
        float line = 34 * sc, pad = 14 * sc, width = 0;
        List<String> lines = s.hud;
        for (String l : lines) width = Math.max(width, hudText.measureText(l));
        float h = pad * 2 + line * lines.size() - 8 * sc;
        hudCanvas.drawRoundRect(new RectF(0, 0, Math.min(hud.getWidth(), width + pad * 2), Math.min(hud.getHeight(), h)),
                10 * sc, 10 * sc, hudBox);
        int first = s.status == Game.Status.TRACKING ? Color.rgb(80, 220, 80)
                : s.status == Game.Status.HOLDING ? Color.rgb(255, 200, 0) : Color.rgb(255, 70, 70);
        for (int i = 0; i < lines.size(); i++) {
            hudText.setColor(i == 0 ? first : Color.WHITE);
            hudCanvas.drawText(lines.get(i), pad, pad + 24 * sc + line * i, hudText);
        }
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
                if (rgba != null) { rgba.release(); gray.release(); flipped.release(); }
            });
            w.quitSafely();
        }
        if (fbo != 0) GLES20.glDeleteFramebuffers(1, new int[]{fbo}, 0);
        if (fboTex != 0) GLES20.glDeleteTextures(1, new int[]{fboTex}, 0);
        if (hudTex != 0) GLES20.glDeleteTextures(1, new int[]{hudTex}, 0);
        if (colorProg != 0) GLES20.glDeleteProgram(colorProg);
        if (texProg != 0) GLES20.glDeleteProgram(texProg);
        if (hud != null) hud.recycle();
    }
}
