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
    private static final String VS =
            "attribute vec4 aPos; attribute vec4 aTex; uniform mat4 uTex; varying vec2 vTex;\n"
            + "void main() { gl_Position = aPos; vTex = (uTex * aTex).xy; }\n";
    private static final String FS =
            "#extension GL_OES_EGL_image_external : require\n"
            + "precision mediump float; varying vec2 vTex; uniform samplerExternalOES sTex;\n"
            + "void main() { gl_FragColor = texture2D(sTex, vTex); }\n";

    private final int outW, outH, inW, inH;
    private final HandlerThread thread = new HandlerThread("gl-scaler");
    private Handler handler;
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface eglSurface = EGL14.EGL_NO_SURFACE;
    private SurfaceTexture texture;
    private Surface input;
    private int program, texId, aPos, aTex, uTex;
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
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], output, new int[]{EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) throw new IllegalStateException("eglMakeCurrent failed");

        program = link(compile(GLES20.GL_VERTEX_SHADER, VS), compile(GLES20.GL_FRAGMENT_SHADER, FS));
        aPos = GLES20.glGetAttribLocation(program, "aPos");
        aTex = GLES20.glGetAttribLocation(program, "aTex");
        uTex = GLES20.glGetUniformLocation(program, "uTex");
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
        texture.getTransformMatrix(matrix);
        GLES20.glViewport(0, 0, outW, outH);
        GLES20.glClearColor(0, 0, 0, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        // keep the picture's shape: fit inside, black bars on the sides (4:3) or top and bottom
        float s = Math.min(outW / (float) inW, outH / (float) inH);
        int w = Math.round(inW * s), h = Math.round(inH * s), x = (outW - w) / 2, y = (outH - h) / 2;
        GLES20.glViewport(x, y, w, h);
        drawPicture();
        if (mr != null) {
            try {
                mr.frame(this::drawPicture, x, y, w, h);
            } catch (RuntimeException e) {       // never lose the picture to the overlay
                android.util.Log.w("GlScaler", "MR overlay off: " + e);
                mr.release();
                mr = null;
            }
        }
        long ts = texture.getTimestamp();             // 0 from some producers (the UVC driver): use the clock
        EGLExt.eglPresentationTimeANDROID(display, eglSurface, ts != 0 ? ts : System.nanoTime());
        EGL14.eglSwapBuffers(display, eglSurface);
    }

    /** The camera picture into the current framebuffer and viewport. */
    private void drawPicture() {
        GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId);
        GLES20.glUniformMatrix4fv(uTex, 1, false, matrix, 0);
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
            if (mr != null) { mr.release(); mr = null; }
            if (input != null) input.release();
            if (texture != null) { texture.release(); texture = null; }
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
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
