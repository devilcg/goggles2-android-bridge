// SPDX-License-Identifier: GPL-3.0-or-later
// Copies camera frames into the encoder's surface at the encoder's size, keeping the picture's shape (black bars):
// an analog receiver gives 720x480 / 640x480, the goggles get 1280x720. OpenGL ES 2 on its own thread; the
// camera writes into a SurfaceTexture, each new frame is drawn once and handed to the encoder with its timestamp.
// With MR gates on, an MrRenderer draws the gates and the heads-up display over each frame before it is sent.
package com.devilcg.goggles2bridge;

import com.devilcg.goggles2bridge.mr.MrRenderer;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class GlScaler {
    /** How the picture fills the goggles: 0 its own shape with black bars (4:3 analog), 1 stretched to 16:9,
     *  2 filled (cropped top and bottom). */
    static volatile int aspect;
    /** Picture clean-up on the GPU, changeable while sending: 0 original, 1 clean (less analog noise, edges kept),
     *  2 clean + sharp, 3 clean + sharp + vivid (a little more contrast and colour, for washed-out analog). */
    static volatile int enhance;
    /** No picture: the stream stopped, or the receiver shows a flat screen (lost video). Read by the app. */
    static volatile boolean signalLost;
    /** Draw "NO SIGNAL" snow when frames stop (true for a live source). Off for screen mirror: a still screen
     *  simply sends no frames, and that is not a lost signal. */
    volatile boolean idleSnow = true;

    private static final String NOISE_FS =
            "precision mediump float; uniform float uT;\n"
            + "float h(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }\n"
            + "void main() { vec2 c = floor(gl_FragCoord.xy / 2.0); float n = h(c + vec2(uT * 61.0, uT * 17.0));\n"
            + "  float line = 0.85 + 0.15 * sin(gl_FragCoord.y * 0.9 + uT * 40.0);\n"
            + "  gl_FragColor = vec4(vec3(0.12 + 0.55 * n) * line, 1.0); }\n";
    private static final String PLAIN_VS =
            "attribute vec4 aPos; attribute vec2 aTex; varying vec2 vTex; void main() { gl_Position = aPos; vTex = aTex; }\n";
    private static final String LABEL_FS =
            "precision mediump float; varying vec2 vTex; uniform sampler2D sTex; void main() { gl_FragColor = texture2D(sTex, vTex); }\n";
    private int noiseProg, nPos, nT, labelProg, lPos, lTex, lSampler, labelTexId;
    private FloatBuffer labelQuad;                       // texture rows run top-down: t flipped
    private long lastFrameNs = System.nanoTime(), flatSinceNs = -1;
    private int frameCount;
    /** Pictures that came in from the source (not the snow drawn without one). */
    private volatile long framesIn;
    private boolean flat;
    /** Analog receiver: its flat no-video screen counts as lost signal (not for phone cameras: a blank wall is fine). */
    volatile boolean watchFlat;
    private final java.nio.ByteBuffer px = java.nio.ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (texture == null) return;
            if (idleSnow && System.nanoTime() - lastFrameNs > 500_000_000L) {   // the stream stopped: keep the goggles fed with snow
                signalLost = true;
                drawNoSignal();
            }
            handler.postDelayed(this, 66);
        }
    };
    private static final String VS =
            "attribute vec4 aPos; attribute vec4 aTex; uniform mat4 uTex; varying vec2 vTex;\n"
            + "void main() { gl_Position = aPos; vTex = (uTex * aTex).xy; }\n";
    // One pass, five samples, no frames kept: no delay added. Clean averages each pixel with its four neighbours,
    // weighting a neighbour less the more it differs (noise is small differences, edges are big ones), so snow and
    // the comb of interlaced lines go and edges stay (about half the noise on a test frame). Sharp adds back the
    // difference to the plain neighbour average, only where it is bigger than noise, so the snow doesn't come back.
    private static final String FS =
            "#extension GL_OES_EGL_image_external : require\n"
            + "precision mediump float; varying vec2 vTex; uniform samplerExternalOES sTex;\n"
            + "uniform float uMode; uniform vec2 uStep;\n"
            + "vec3 near(vec3 c, vec3 n, inout float w) { float k = clamp(1.0 - 3.0 * distance(c, n), 0.0, 1.0); w += k; return n * k; }\n"
            + "void main() {\n"
            + "  vec3 c = texture2D(sTex, vTex).rgb;\n"
            + "  if (uMode < 0.5) { gl_FragColor = vec4(c, 1.0); return; }\n"
            + "  vec3 l = texture2D(sTex, vTex - vec2(uStep.x, 0.0)).rgb, r = texture2D(sTex, vTex + vec2(uStep.x, 0.0)).rgb;\n"
            + "  vec3 u = texture2D(sTex, vTex - vec2(0.0, uStep.y)).rgb, d = texture2D(sTex, vTex + vec2(0.0, uStep.y)).rgb;\n"
            + "  float w = 1.0; vec3 sum = c + near(c, l, w) + near(c, r, w) + near(c, u, w) + near(c, d, w);\n"
            + "  vec3 o = sum / w;\n"
            + "  if (uMode > 1.5) { vec3 e = o - 0.25 * (l + r + u + d); o += 0.8 * e * smoothstep(0.06, 0.2, length(e)); }\n"
            + "  if (uMode > 2.5) { float y = dot(o, vec3(0.299, 0.587, 0.114)); o = mix(vec3(y), o, 1.18); o = (o - 0.5) * 1.08 + 0.5; }\n"
            + "  gl_FragColor = vec4(clamp(o, 0.0, 1.0), 1.0);\n"
            + "}\n";

    private final int outW, outH, inW, inH;
    private final HandlerThread thread = new HandlerThread("gl-scaler");
    private Handler handler;
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private EGLConfig eglConfig;
    // Phone preview: the same frames drawn to an on-screen surface too (null = off). Set from the UI thread,
    // the EGL surface is made/destroyed and drawn only on the GL thread.
    private volatile Surface previewWant;
    private volatile int pvW, pvH;
    private Surface previewHave;
    private EGLSurface previewEgl = EGL14.EGL_NO_SURFACE;
    private SurfaceTexture texture;
    private Surface input;
    private int program, texId, aPos, aTex, uTex, uMode, uStep;
    private final float[] matrix = new float[16];
    private FloatBuffer quad;
    private volatile Exception setupError;
    private MrRenderer mr;

    /** Draws into {@code output} ({@code outW}x{@code outH}); {@link #input()} takes {@code inW}x{@code inH} frames. */
    GlScaler(Surface output, int outW, int outH, int inW, int inH) throws Exception {
        this(output, outW, outH, inW, inH, null);
    }

    /** {@code mr}: MR gates drawn over every frame, or null. */
    GlScaler(Surface output, int outW, int outH, int inW, int inH, MrRenderer mr) throws Exception {
        this.outW = outW; this.outH = outH; this.inW = inW; this.inH = inH;
        this.mr = mr;
        thread.start();
        handler = new Handler(thread.getLooper());
        CountDownLatch ready = new CountDownLatch(1);
        handler.post(() -> {
            try { setup(output); } catch (Exception e) { setupError = e; }
            ready.countDown();
        });
        if (!ready.await(3, TimeUnit.SECONDS)) throw new IllegalStateException("OpenGL setup timed out.");
        if (setupError != null) { release(); throw setupError; }
    }

    /** The surface the camera writes into. */
    Surface input() { return input; }

    /** Show the same picture on an on-screen surface too (the phone preview). Pass null to stop. */
    void setPreview(Surface s, int w, int h) {
        previewWant = s; pvW = w; pvH = h;
        if (handler != null) handler.post(this::managePreview);
    }

    void clearPreview() {
        previewWant = null;
        if (handler != null) handler.post(this::managePreview);
    }

    /** GL thread: make or drop the preview's EGL surface to match what the UI asked for. */
    private void managePreview() {
        Surface want = previewWant;
        if (want == previewHave) return;
        if (previewEgl != EGL14.EGL_NO_SURFACE) {
            if (EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW) == previewEgl)
                EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context);
            EGL14.eglDestroySurface(display, previewEgl);
            previewEgl = EGL14.EGL_NO_SURFACE;
        }
        previewHave = want;
        if (want != null && want.isValid()) {
            try {
                previewEgl = EGL14.eglCreateWindowSurface(display, eglConfig, want, new int[]{EGL14.EGL_NONE}, 0);
            } catch (RuntimeException e) {
                android.util.Log.w("GlScaler", "preview surface failed: " + e);
                previewEgl = EGL14.EGL_NO_SURFACE; previewHave = null;
            }
        }
    }

    /** GL thread: draw the frame already in the texture onto the preview surface, fitting the preview's size. */
    private void drawPreview() {
        if (previewHave != previewWant) managePreview();
        if (previewEgl == EGL14.EGL_NO_SURFACE) return;
        int pw = pvW, ph = pvH;
        if (pw <= 0 || ph <= 0) return;
        if (!EGL14.eglMakeCurrent(display, previewEgl, previewEgl, context)) return;
        GLES20.glViewport(0, 0, pw, ph);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        int w, h, x, y;
        if (aspect == 1) { x = 0; y = 0; w = pw; h = ph; }
        else {
            float s = aspect == 2 ? Math.max(pw / (float) inW, ph / (float) inH) : Math.min(pw / (float) inW, ph / (float) inH);
            w = Math.round(inW * s); h = Math.round(inH * s); x = (pw - w) / 2; y = (ph - h) / 2;
        }
        GLES20.glViewport(x, y, w, h);
        drawPicture();
        EGL14.eglSwapBuffers(display, previewEgl);
        EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context);   // back to the encoder surface
    }

    private void setup(Surface output) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        if (!EGL14.eglInitialize(display, v, 0, v, 1)) throw new IllegalStateException("eglInitialize failed");
        int[] attrs = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE};
        EGLConfig[] configs = new EGLConfig[1];
        int[] n = new int[1];
        if (!EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) || n[0] == 0)
            throw new IllegalStateException("No recordable EGL config");
        eglConfig = configs[0];
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], output, new int[]{EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) throw new IllegalStateException("eglMakeCurrent failed");

        program = link(compile(GLES20.GL_VERTEX_SHADER, VS), compile(GLES20.GL_FRAGMENT_SHADER, FS));
        aPos = GLES20.glGetAttribLocation(program, "aPos");
        aTex = GLES20.glGetAttribLocation(program, "aTex");
        uTex = GLES20.glGetUniformLocation(program, "uTex");
        uMode = GLES20.glGetUniformLocation(program, "uMode");
        uStep = GLES20.glGetUniformLocation(program, "uStep");
        float[] q = {-1, -1, 0, 0, 1, -1, 1, 0, -1, 1, 0, 1, 1, 1, 1, 1};   // x, y, s, t
        quad = ByteBuffer.allocateDirect(q.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(q).position(0);

        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        texId = t[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        texture = new SurfaceTexture(texId);
        texture.setDefaultBufferSize(inW, inH);
        texture.setOnFrameAvailableListener(st -> draw(), handler);
        input = new Surface(texture);
        noiseProg = link(compile(GLES20.GL_VERTEX_SHADER, PLAIN_VS), compile(GLES20.GL_FRAGMENT_SHADER, NOISE_FS));
        nPos = GLES20.glGetAttribLocation(noiseProg, "aPos");
        nT = GLES20.glGetUniformLocation(noiseProg, "uT");
        labelProg = link(compile(GLES20.GL_VERTEX_SHADER, PLAIN_VS), compile(GLES20.GL_FRAGMENT_SHADER, LABEL_FS));
        lPos = GLES20.glGetAttribLocation(labelProg, "aPos");
        lTex = GLES20.glGetAttribLocation(labelProg, "aTex");
        lSampler = GLES20.glGetUniformLocation(labelProg, "sTex");
        labelTexId = labelTexture();
        float[] lq = {-1, -1, 0, 1, 1, -1, 1, 1, -1, 1, 0, 0, 1, 1, 1, 0};
        labelQuad = ByteBuffer.allocateDirect(lq.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        labelQuad.put(lq).position(0);
        signalLost = false;
        handler.postDelayed(watchdog, 500);
        if (mr != null) {
            try {
                mr.setup(outW, outH, inW, inH);
            } catch (RuntimeException | LinkageError e) {    // the picture goes on without the gates
                android.util.Log.w("GlScaler", "MR overlay could not start: " + e);
                mr.release();
                mr = null;
            }
        }
    }

    private void draw() {
        if (texture == null) return;
        texture.updateTexImage();
        framesIn++;
        texture.getTransformMatrix(matrix);
        GLES20.glViewport(0, 0, outW, outH);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        lastFrameNs = System.nanoTime();
        int x, y, w, h;
        if (aspect == 1) { x = 0; y = 0; w = outW; h = outH; }                 // stretched to the goggles' 16:9
        else {
            // 0: keep the picture's shape, black bars on the sides (4:3) or top and bottom; 2: fill, crop the rest
            float s = aspect == 2 ? Math.max(outW / (float) inW, outH / (float) inH) : Math.min(outW / (float) inW, outH / (float) inH);
            w = Math.round(inW * s); h = Math.round(inH * s); x = (outW - w) / 2; y = (outH - h) / 2;
        }
        GLES20.glViewport(x, y, w, h);
        drawPicture();
        if (watchFlat && ++frameCount % 5 == 0) flat = isFlat(x, y, w, h);
        if (flat) {                                     // the receiver lost the drone: its blue / black screen becomes snow
            if (flatSinceNs < 0) flatSinceNs = lastFrameNs;
            if (lastFrameNs - flatSinceNs > 400_000_000L) {
                signalLost = true;
                noise(x, y, w, h);
                label();
                present(lastFrameNs);
                return;
            }
        } else {
            flatSinceNs = -1;
            signalLost = false;
        }
        if (mr != null) {
            try {
                mr.frame(this::drawPicture, x, y, w, h);
            } catch (RuntimeException e) {       // never lose the picture to the overlay
                android.util.Log.w("GlScaler", "MR overlay off: " + e);
                mr.release();
                mr = null;
            }
        }
        long ts = texture.getTimestamp(), now = System.nanoTime();   // 0 from some producers (the UVC driver), or another
        if (ts == 0 || Math.abs(ts - now) > 1_000_000_000L) ts = now;  // clock: the drawing time (the latency meter uses it)
        present(ts);
        drawPreview();   // the same frame onto the phone preview, if one is attached
    }

    /** How many pictures came in from the source so far. */
    long framesIn() { return framesIn; }

    private void present(long ts) {
        EGLExt.eglPresentationTimeANDROID(display, eglSurface, ts);
        EGL14.eglSwapBuffers(display, eglSurface);
    }

    /** Nine spots of the picture all one colour (within a few levels): a receiver's no-video screen. */
    private boolean isFlat(int x, int y, int w, int h) {
        int lo0 = 255, hi0 = 0, lo1 = 255, hi1 = 0, lo2 = 255, hi2 = 0;
        for (int i = 1; i <= 3; i++)
            for (int j = 1; j <= 3; j++) {
                int sx = Math.max(0, Math.min(outW - 1, x + w * i / 4)), sy = Math.max(0, Math.min(outH - 1, y + h * j / 4));
                px.position(0);
                GLES20.glReadPixels(sx, sy, 1, 1, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px);
                int r = px.get(0) & 0xFF, g = px.get(1) & 0xFF, b = px.get(2) & 0xFF;
                lo0 = Math.min(lo0, r); hi0 = Math.max(hi0, r);
                lo1 = Math.min(lo1, g); hi1 = Math.max(hi1, g);
                lo2 = Math.min(lo2, b); hi2 = Math.max(hi2, b);
            }
        return hi0 - lo0 <= 6 && hi1 - lo1 <= 6 && hi2 - lo2 <= 6;
    }

    /** Snow and NO SIGNAL when the stream itself stopped (watchdog). */
    private void drawNoSignal() {
        GLES20.glViewport(0, 0, outW, outH);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        float s = Math.min(outW / (float) inW, outH / (float) inH);
        int w = aspect == 1 ? outW : Math.round(inW * s), h = aspect == 1 ? outH : Math.round(inH * s);
        noise((outW - w) / 2, (outH - h) / 2, w, h);
        label();
        present(System.nanoTime());
    }

    private void noise(int x, int y, int w, int h) {
        GLES20.glViewport(x, y, w, h);
        GLES20.glUseProgram(noiseProg);
        GLES20.glUniform1f(nT, (System.nanoTime() % 10_000_000_000L) / 1e9f);
        quad.position(0);
        GLES20.glVertexAttribPointer(nPos, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(nPos);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    /** The NO SIGNAL plate in the middle (512 x 128 texture, drawn 40% of the width). */
    private void label() {
        int lw = Math.round(outW * 0.4f), lh = lw / 4;
        GLES20.glViewport((outW - lw) / 2, (outH - lh) / 2, lw, lh);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glUseProgram(labelProg);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, labelTexId);
        GLES20.glUniform1i(lSampler, 0);
        labelQuad.position(0);
        GLES20.glVertexAttribPointer(lPos, 2, GLES20.GL_FLOAT, false, 16, labelQuad);
        GLES20.glEnableVertexAttribArray(lPos);
        labelQuad.position(2);
        GLES20.glVertexAttribPointer(lTex, 2, GLES20.GL_FLOAT, false, 16, labelQuad);
        GLES20.glEnableVertexAttribArray(lTex);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glViewport(0, 0, outW, outH);
    }

    private static int labelTexture() {
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(512, 128, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xD20C0E14);
        c.drawRoundRect(new android.graphics.RectF(4, 4, 508, 124), 40, 40, p);
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setTypeface(android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.ITALIC));
        p.setTextSize(58);
        p.setColor(0xFFFF5C6C);
        c.drawText("NO SIGNAL", 256, 74, p);
        p.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        p.setTextSize(20);
        p.setColor(0xCCFFFFFF);
        c.drawText("CHECK VTX POWER · CHANNEL · RANGE", 256, 106, p);
        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        android.opengl.GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
        b.recycle();
        return t[0];
    }

    /** The camera picture into the current framebuffer and viewport. */
    private void drawPicture() {
        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId);
        GLES20.glUniformMatrix4fv(uTex, 1, false, matrix, 0);
        GLES20.glUniform1f(uMode, enhance);
        GLES20.glUniform2f(uStep, 1f / Math.max(1, inW), 1f / Math.max(1, inH));
        quad.position(0);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(aPos);
        quad.position(2);
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(aTex);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    private static int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("Shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private static int link(int vs, int fs) {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, vs);
        GLES20.glAttachShader(p, fs);
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("Program: " + GLES20.glGetProgramInfoLog(p));
        return p;
    }

    void release() {
        CountDownLatch done = new CountDownLatch(1);
        handler.post(() -> {
            handler.removeCallbacks(watchdog);
            signalLost = false;
            if (mr != null) { mr.release(); mr = null; }
            if (input != null) input.release();
            if (texture != null) { texture.release(); texture = null; }
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (previewEgl != EGL14.EGL_NO_SURFACE) { EGL14.eglDestroySurface(display, previewEgl); previewEgl = EGL14.EGL_NO_SURFACE; }
                previewHave = null;
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface);
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
                // no eglTerminate: the default display is shared with the app's own UI drawing
            }
            done.countDown();
        });
        try { done.await(1, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        thread.quitSafely();
    }
}
