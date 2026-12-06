// SPDX-License-Identifier: GPL-3.0-or-later
// The phone's hardware H.264 encoder (MediaCodec) at 1920x1080 or 1280x720 with a picture source drawing into its input surface:
// the test picture (PatternSource) or a camera (CameraSource). Baseline profile (no B-frames), keyframe every
// second, CBR, a QP floor on every frame so each frame stays under the goggles' 56 KB cap.
package com.devilcg.goggles2bridge;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Surface;
import java.nio.ByteBuffer;

final class VideoEncoder {
    /** The picture source stopped but may come back (camera taken by another app, app in the background). */
    static final class SourceLost extends Exception {
        private static final long serialVersionUID = 1L;
        SourceLost(String m) { super(m); }
    }

    final int width, height;

    interface Sink {
        /** One encoded access unit (Annex-B), with the time its picture was drawn (System.nanoTime / 1000). Called on
         *  the encoder's output thread. */
        void onFrame(byte[] accessUnit, boolean keyframe, long encodedAtMs, long drawnAtUs);
        void onConfig(byte[] spsPps);
        void onError(Exception e);
    }

    /** Draws or streams pictures into the encoder's input surface. */
    interface Source {
        void start(Surface target, int width, int height, int fps, Sink errors) throws Exception;
        void stop();
        /** One line for the log, valid after start(). */
        String describe();
        /** The frame rate this source really gives when {@code wanted} is asked for (a camera may only do 30). */
        default int frameRate(int wanted) throws Exception { return wanted; }
    }

    private final int fps, bitrate, qpMin;
    private final Sink sink;
    private final Source source;
    private MediaCodec codec;
    private Surface surface;
    private Thread drainer;
    private volatile boolean running;
    private volatile String encoderName = "?";
    private volatile int actualFps;

    /** {@code qpMin} > 0 raises the lowest quantizer of keyframes and of the frames in between (Android 12+):
     *  smaller, softer frames. Only a floor: rate control still lowers quality further when it has to. */
    VideoEncoder(int width, int height, int fps, int bitrateBps, int qpMin, Source source, Sink sink) {
        this.width = width;
        this.height = height;
        this.fps = fps;
        this.bitrate = bitrateBps;
        this.qpMin = qpMin;
        this.sink = sink;
        this.source = source;
    }

    String encoderName() { return encoderName; }
    String sourceName() { return source.describe(); }
    int fps() { return actualFps; }

    void start() throws Exception {
        int fps = source.frameRate(this.fps);   // tell the encoder the real rate: its per-frame budget depends on it
        actualFps = fps;
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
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
            f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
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
        drainer.start();
        source.start(surface, width, height, fps, sink);
    }

    /** Asks the encoder for a keyframe now (after a dropped frame). */
    void requestKeyframe() {
        MediaCodec c = codec;
        if (c == null) return;
        Bundle b = new Bundle();
        b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
        try { c.setParameters(b); } catch (IllegalStateException ignored) { }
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
                    else sink.onFrame(d, (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0, SystemClock.elapsedRealtime(),
                            info.presentationTimeUs);
                }
                codec.releaseOutputBuffer(i, false);
            }
        } catch (RuntimeException e) {
            if (running) sink.onError(e);
        }
    }

    void stop() {
        running = false;
        source.stop();                      // stop feeding the surface before the encoder goes away
        try { if (drainer != null) drainer.join(500); } catch (InterruptedException ignored) { }
        if (codec != null) {
            try { codec.stop(); } catch (RuntimeException ignored) { }
            codec.release();
            codec = null;
        }
        if (surface != null) surface.release();
    }
}
