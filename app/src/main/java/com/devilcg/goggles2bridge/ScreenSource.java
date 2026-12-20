// SPDX-License-Identifier: GPL-3.0-or-later
// Mirrors the phone's own screen to the goggles, for flying a sim that runs on the phone — no analog receiver.
// The screen-capture consent is granted once in MainActivity; the MediaProjection is owned and kept alive there.
// This source sizes a VirtualDisplay to the phone's CURRENT display (so a landscape game is captured landscape,
// a portrait screen portrait) and feeds it through GlScaler, which fits it into the goggles' 1280x720 keeping its
// shape (black bars). On screen rotation it rebuilds the display + scaler at the new size, so the picture follows
// the rotation instead of being stuck portrait. Idle "NO SIGNAL" snow is turned off: a still screen produces no
// frames, and that is not a lost signal.
package com.devilcg.goggles2bridge;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;

final class ScreenSource implements VideoEncoder.Source {
    private final MediaProjection projection;
    private final Context ctx;
    private Surface target;
    private int outW, outH;
    private int curW, curH, dpi;
    private GlScaler scaler;
    private VirtualDisplay display;
    private HandlerThread thread;
    private Handler handler;
    private DisplayManager dm;
    private DisplayManager.DisplayListener listener;
    private String described = "phone screen";

    ScreenSource(MediaProjection projection, Context ctx) {
        this.projection = projection;
        this.ctx = ctx.getApplicationContext();
    }

    @Override public String describe() { return described; }

    @Override public void start(Surface target, int width, int height, int fps, VideoEncoder.Sink errors) throws Exception {
        if (projection == null) throw new VideoEncoder.SourceLost("Screen capture was not granted.");
        this.target = target; this.outW = width; this.outH = height;
        thread = new HandlerThread("screen");
        thread.start();
        handler = new Handler(thread.getLooper());
        dm = (DisplayManager) ctx.getSystemService(Context.DISPLAY_SERVICE);
        build();
        // Follow screen rotation: a landscape game must mirror landscape, not stay stuck portrait.
        listener = new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) { }
            @Override public void onDisplayRemoved(int id) { }
            @Override public void onDisplayChanged(int id) {
                if (id != Display.DEFAULT_DISPLAY) return;
                int[] s = displaySize();
                if (s[0] == curW && s[1] == curH) return;   // only when the size/rotation really changed
                try { rebuild(); } catch (Exception e) { android.util.Log.w("ScreenSource", "rotate rebuild failed: " + e); }
            }
        };
        dm.registerDisplayListener(listener, handler);
    }

    /** GL scaler + virtual display sized to the phone's current orientation. Runs on the source's handler thread. */
    private void build() throws Exception {
        int[] s = displaySize();
        curW = s[0]; curH = s[1]; dpi = s[2] > 0 ? s[2] : 320;
        scaler = new GlScaler(target, outW, outH, curW, curH);
        scaler.idleSnow = false;         // a still screen is not "lost signal" — no snow
        display = projection.createVirtualDisplay("aerorush-screen", curW, curH, dpi, 0, scaler.input(), null, handler);
        if (display == null) throw new VideoEncoder.SourceLost("The screen-capture display could not be created.");
        described = "phone screen " + curW + "x" + curH;
    }

    /** Rebuild at the new orientation (runs on the source's handler thread). */
    private void rebuild() throws Exception {
        if (display != null) { display.release(); display = null; }   // stop producing before the scaler goes
        if (scaler != null) { scaler.release(); scaler = null; }
        build();
    }

    private int[] displaySize() {
        Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        DisplayMetrics m = new DisplayMetrics();
        d.getRealMetrics(m);
        return new int[]{m.widthPixels, m.heightPixels, m.densityDpi};
    }

    @Override public void stop() {
        if (dm != null && listener != null) { dm.unregisterDisplayListener(listener); listener = null; }
        if (display != null) { try { display.release(); } catch (RuntimeException ignored) { } display = null; }
        if (scaler != null) { try { scaler.release(); } catch (RuntimeException ignored) { } scaler = null; }
        if (thread != null) { thread.quitSafely(); thread = null; }
        // the MediaProjection itself stays alive for retries; MainActivity stops it when the session ends
    }
}
