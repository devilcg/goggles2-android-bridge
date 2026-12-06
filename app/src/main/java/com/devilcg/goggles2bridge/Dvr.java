// SPDX-License-Identifier: GPL-3.0-or-later
// The phone's DVR: the very H.264 frames sent to the goggles (the receiver's picture with the MR gates and OSD drawn
// in) written to an MP4 in the gallery (Movies/AERORUSH). No second encoder: the encoder's output is muxed as it is.
// A new file starts when the encoder restarts with new settings (the stream changes); recording starts at a keyframe.
package com.devilcg.goggles2bridge;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import com.devilcg.goggles2bridge.core.AnnexB;

import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

final class Dvr {
    interface Listener { void saved(String name, double seconds); void failed(String why); }

    private final Context ctx;
    private final int width, height;
    private final Listener listener;
    private MediaMuxer muxer;
    private ParcelFileDescriptor pfd;
    private Uri uri;
    private String name;
    private int track = -1;
    private byte[] config;
    private long firstMs = -1, lastUs = -1;
    private volatile boolean on;
    private volatile long startedAt;
    private int part;

    Dvr(Context ctx, int width, int height, Listener l) { this.ctx = ctx; this.width = width; this.height = height; this.listener = l; }

    boolean recording() { return on; }

    /** Seconds since recording began (0 when not recording). */
    double seconds() { return on ? (android.os.SystemClock.elapsedRealtime() - startedAt) / 1000.0 : 0; }

    synchronized void start() {
        if (on) return;
        on = true;
        com.devilcg.goggles2bridge.mr.Osd.recording = true;
        part = 0;
        startedAt = android.os.SystemClock.elapsedRealtime();
    }

    synchronized void stop() {
        on = false;
        com.devilcg.goggles2bridge.mr.Osd.recording = false;
        close();
    }

    /** The encoder's SPS + PPS (Annex-B); a different one ends the current file (a new one starts at the next keyframe). */
    synchronized void config(byte[] spsPps) {
        if (config != null && !Arrays.equals(config, spsPps)) close();
        config = spsPps;
    }

    /** One encoded frame, on the encoder's thread. */
    synchronized void frame(byte[] au, boolean key, long atMs) {
        if (!on) return;
        try {
            if (muxer == null) {
                if (!key || config == null) return;          // a file starts at a keyframe
                open();
                firstMs = atMs;
                lastUs = -1;
            }
            long us = (atMs - firstMs) * 1000;
            if (us <= lastUs) us = lastUs + 1;
            lastUs = us;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            info.set(0, au.length, us, key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            muxer.writeSampleData(track, ByteBuffer.wrap(au), info);
        } catch (Exception e) {
            on = false;
            com.devilcg.goggles2bridge.mr.Osd.recording = false;
            close();
            if (listener != null) listener.failed(e.getMessage());
        }
    }

    private void open() throws Exception {
        byte[][] ps = AnnexB.split(config);                  // SPS, PPS with their start codes
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        if (ps.length > 0) f.setByteBuffer("csd-0", ByteBuffer.wrap(ps[0]));
        if (ps.length > 1) f.setByteBuffer("csd-1", ByteBuffer.wrap(ps[1]));
        part++;
        name = "AERORUSH_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + (part > 1 ? "_" + part : "") + ".mp4";
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/AERORUSH");
        v.put(MediaStore.Video.Media.IS_PENDING, 1);
        ContentResolver cr = ctx.getContentResolver();
        uri = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        if (uri == null) throw new IllegalStateException("no space in the gallery");
        pfd = cr.openFileDescriptor(uri, "rw");
        muxer = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        track = muxer.addTrack(f);
        muxer.start();
    }

    private void close() {
        if (muxer == null) return;
        double secs = lastUs / 1e6;
        try { muxer.stop(); } catch (RuntimeException ignored) { }
        try { muxer.release(); } catch (RuntimeException ignored) { }
        muxer = null;
        try { if (pfd != null) pfd.close(); } catch (Exception ignored) { }
        pfd = null;
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.IS_PENDING, 0);
            ctx.getContentResolver().update(uri, v, null, null);
            if (secs < 0.5) ctx.getContentResolver().delete(uri, null, null);    // nothing worth keeping
            else if (listener != null) listener.saved(name, secs);
        } catch (RuntimeException ignored) { }
        uri = null;
    }
}
