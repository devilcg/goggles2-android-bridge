// SPDX-License-Identifier: GPL-3.0-or-later
// Mirrors the phone's own screen into the encoder, for flying a simulator that runs on the phone — straight to the
// goggles, no analog receiver. The screen-capture consent is granted once in MainActivity
// (MediaProjectionManager.createScreenCaptureIntent) and the MediaProjection is owned and kept alive there; this
// source only creates a VirtualDisplay on that projection whose content (the whole default display, mirrored) is
// written into the encoder's input surface, and releases that display on stop(). The encoder restarts (a lower
// ladder step, or a SourceLost retry) make a fresh ScreenSource on the SAME projection, so the user is asked once.
// Direct into the encoder surface (no GlScaler): lowest latency and no feedback loop from drawing the screen onto
// the screen. The system scales the mirror keeping its shape, so a portrait screen gets black side bars and a
// landscape sim fills the goggles' 16:9.
package com.devilcg.goggles2bridge;

import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;

final class ScreenSource implements VideoEncoder.Source {
    private final MediaProjection projection;
    private final int dpi;
    private VirtualDisplay display;
    private HandlerThread thread;
    private String described = "phone screen";

    ScreenSource(MediaProjection projection, int dpi) {
        this.projection = projection;
        this.dpi = dpi > 0 ? dpi : 320;
    }

    @Override public String describe() { return described; }

    @Override public void start(Surface target, int width, int height, int fps, VideoEncoder.Sink errors) throws Exception {
        if (projection == null) throw new VideoEncoder.SourceLost("Screen capture was not granted.");
        thread = new HandlerThread("screen");
        thread.start();
        Handler h = new Handler(thread.getLooper());
        // flags 0: a MediaProjection virtual display mirrors the default display by default (OWN_CONTENT_ONLY would
        // make it blank). Null VirtualDisplay.Callback: MainActivity's MediaProjection.Callback handles a stop.
        display = projection.createVirtualDisplay("aerorush-screen", width, height, dpi, 0, target, null, h);
        if (display == null) throw new VideoEncoder.SourceLost("The screen-capture display could not be created.");
        described = "phone screen mirror " + width + "x" + height;
    }

    @Override public void stop() {
        if (display != null) { try { display.release(); } catch (RuntimeException ignored) { } display = null; }
        if (thread != null) { thread.quitSafely(); thread = null; }
        // the MediaProjection itself stays alive for retries; MainActivity stops it when the session ends
    }
}
