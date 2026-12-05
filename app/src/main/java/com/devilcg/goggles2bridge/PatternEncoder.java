// SPDX-License-Identifier: GPL-3.0-or-later
// A 1920x1080 H.264 test picture from the phone's hardware encoder (MediaCodec), drawn on its input surface:
// a moving bar, a frame counter and a millisecond clock (photograph the phone and the goggles together to read
// the delay). Baseline profile (no B-frames), keyframe every second, CBR.
package com.devilcg.goggles2bridge;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Locale;

final class PatternEncoder {
    static final int WIDTH = 1920, HEIGHT = 1080;

    interface Sink {
        /** One encoded access unit (Annex-B). Called on the encoder's output thread. */
        void onFrame(byte[] accessUnit, boolean keyframe, long encodedAtMs);
        void onConfig(byte[] spsPps);
        void onError(Exception e);
    }

    private final int fps, bitrate, qpMin;
    private final Sink sink;
    private MediaCodec codec;
    private Surface surface;
    private Thread drawer, drainer;
    private volatile boolean running;
    private volatile String encoderName = "?";

    /** {@code qpMin} > 0 raises the lowest quantizer of keyframes and of the frames in between (Android 12+):
     *  smaller, softer frames. Only a floor: rate control still lowers quality further when it has to. */
    PatternEncoder(int fps, int bitrateBps, int qpMin, Sink sink) {
        this.fps = fps;
        this.bitrate = bitrateBps;
        this.qpMin = qpMin;
        this.sink = sink;
    }

    String encoderName() { return encoderName; }

    void start() throws IOException {
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT);
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
        f.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel42);
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR);
        f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        f.setInteger(MediaFormat.KEY_PRIORITY, 0);                 // real time
        f.setInteger(MediaFormat.KEY_LATENCY, 1);
        f.setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1);
        if (qpMin > 0 && android.os.Build.VERSION.SDK_INT >= 31) {
            // Fold4 run: with a floor on keyframes only, keyframes were 19 KB but P-frames reached 53-60 KB
            f.setInteger(MediaFormat.KEY_VIDEO_QP_I_MIN, qpMin);
            f.setInteger(MediaFormat.KEY_VIDEO_QP_I_MAX, 51);
            f.setInteger(MediaFormat.KEY_VIDEO_QP_P_MIN, qpMin);
            f.setInteger(MediaFormat.KEY_VIDEO_QP_P_MAX, 51);
        }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        encoderName = codec.getName();
        try {
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        } catch (RuntimeException e) {
            // some encoders refuse an optional key: retry with the plain set
            f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, WIDTH, HEIGHT);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            codec.reset();
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        }
        surface = codec.createInputSurface();
        codec.start();
        running = true;
        drainer = new Thread(this::drain, "encoder-out");
        drawer = new Thread(this::draw, "pattern");
        drainer.start();
        drawer.start();
    }

    /** Asks the encoder for a keyframe now (after a dropped frame). */
    void requestKeyframe() {
        MediaCodec c = codec;
        if (c == null) return;
        Bundle b = new Bundle();
        b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        try { c.setParameters(b); } catch (IllegalStateException ignored) { }
    }

    private void draw() {
        Paint bg = new Paint(), bar = new Paint(), text = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(Color.rgb(12, 16, 40));
        bar.setColor(Color.rgb(255, 60, 170));
        text.setColor(Color.WHITE);
        text.setTextSize(150);
        text.setTextAlign(Paint.Align.CENTER);
        small.setColor(Color.rgb(255, 220, 80));
        small.setTextSize(56);
        small.setTextAlign(Paint.Align.CENTER);
        long clock0 = MainActivity.CLOCK_START, start = SystemClock.elapsedRealtime(), n = 0, period = 1000 / fps;
        while (running) {
            long t = SystemClock.elapsedRealtime();
            Canvas c;
            try { c = surface.lockHardwareCanvas(); } catch (RuntimeException e) { break; }
            c.drawRect(0, 0, WIDTH, HEIGHT, bg);
            float x = (n * 16) % WIDTH;
            c.drawRect(x, 0, x + 60, HEIGHT, bar);
            c.drawText(String.format(Locale.US, "%d.%03d s", (t - clock0) / 1000, (t - clock0) % 1000), WIDTH / 2f, HEIGHT / 2f, text);
            c.drawText("frame " + n + "   goggles2-android-bridge test picture", WIDTH / 2f, HEIGHT / 2f + 120, small);
            try { surface.unlockCanvasAndPost(c); } catch (RuntimeException e) { break; }
            n++;
            long sleep = start + n * period - SystemClock.elapsedRealtime();
            if (sleep > 0) SystemClock.sleep(sleep);
        }
    }

    private void drain() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        try {
            while (running) {
                int i = codec.dequeueOutputBuffer(info, 10_000);
                if (i < 0) continue;
                ByteBuffer b = codec.getOutputBuffer(i);
                if (b != null && info.size > 0) {
                    byte[] d = new byte[info.size];
                    b.position(info.offset);
                    b.get(d);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) sink.onConfig(d);
                    else sink.onFrame(d, (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0, SystemClock.elapsedRealtime());
                }
                codec.releaseOutputBuffer(i, false);
            }
        } catch (RuntimeException e) {
            if (running) sink.onError(e);
        }
    }

    void stop() {
        running = false;
        try { if (drawer != null) drawer.join(500); } catch (InterruptedException ignored) { }
        try { if (drainer != null) drainer.join(500); } catch (InterruptedException ignored) { }
        if (codec != null) {
            try { codec.stop(); } catch (RuntimeException ignored) { }
            codec.release();
            codec = null;
        }
        if (surface != null) surface.release();
    }
}
