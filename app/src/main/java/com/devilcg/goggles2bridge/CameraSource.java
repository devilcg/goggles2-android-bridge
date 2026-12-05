// SPDX-License-Identifier: GPL-3.0-or-later
// Phase 2: a phone camera straight into the encoder's input surface (Camera2, no preview, no copies).
// Asks for the wanted frame rate as a fixed range when the camera has one (e.g. [60, 60]); stabilisation off and
// fast noise reduction / edges, to keep the delay low.
package com.devilcg.goggles2bridge;

import android.annotation.SuppressLint;
import android.content.Context;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaCodec;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Range;
import android.util.Size;
import android.view.Surface;
import java.util.Collections;

final class CameraSource implements VideoEncoder.Source {
    private final Context context;
    private final boolean front;
    private HandlerThread thread;
    private volatile CameraDevice device;
    private volatile CameraCaptureSession session;
    private volatile boolean stopped;
    private String described = "camera";

    CameraSource(Context context, boolean front) {
        this.context = context.getApplicationContext();
        this.front = front;
    }

    private String cameraId;
    private Range<Integer> range;

    @Override public String describe() { return described; }

    @Override public int frameRate(int wanted) throws Exception {
        CameraManager cm = context.getSystemService(CameraManager.class);
        cameraId = pick(cm);
        if (cameraId == null) throw new IllegalStateException("No " + (front ? "front" : "back") + " camera found.");
        range = pickRange(cm.getCameraCharacteristics(cameraId), wanted);
        return range.getUpper();
    }

    @SuppressLint("MissingPermission")   // MainActivity asks for CAMERA before choosing this source
    @Override public void start(Surface target, int width, int height, int fps, VideoEncoder.Sink errors) throws Exception {
        CameraManager cm = context.getSystemService(CameraManager.class);
        if (cameraId == null) frameRate(fps);
        String id = cameraId;
        CameraCharacteristics cc = cm.getCameraCharacteristics(id);
        StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        boolean sizeOk = false;
        if (map != null)
            for (Size s : map.getOutputSizes(MediaCodec.class))
                if (s.getWidth() == width && s.getHeight() == height) sizeOk = true;
        if (!sizeOk) throw new IllegalStateException("Camera " + id + " cannot give " + width + "x" + height + " to the encoder.");
        described = (front ? "front" : "back") + " camera " + id + ", " + range.getLower() + "-" + range.getUpper() + " fps";

        thread = new HandlerThread("camera");
        thread.start();
        Handler h = new Handler(thread.getLooper());
        cm.openCamera(id, new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice d) {
                device = d;
                if (stopped) { d.close(); return; }
                try {
                    CaptureRequest.Builder rb = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                    rb.addTarget(target);
                    rb.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range);
                    rb.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
                    rb.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_FAST);
                    rb.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_FAST);
                    SessionConfiguration sc = new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                            Collections.singletonList(new OutputConfiguration(target)), h::post,
                            new CameraCaptureSession.StateCallback() {
                                @Override public void onConfigured(CameraCaptureSession s) {
                                    session = s;
                                    if (stopped) return;
                                    try {
                                        s.setRepeatingRequest(rb.build(), null, h);
                                    } catch (CameraAccessException | IllegalStateException e) {
                                        if (!stopped) errors.onError(e);
                                    }
                                }
                                @Override public void onConfigureFailed(CameraCaptureSession s) {
                                    if (!stopped) errors.onError(new VideoEncoder.SourceLost("The camera session could not be set up."));
                                }
                            });
                    d.createCaptureSession(sc);
                } catch (CameraAccessException | RuntimeException e) {
                    if (!stopped) errors.onError(e);
                }
            }
            @Override public void onDisconnected(CameraDevice d) {
                d.close();
                if (!stopped) errors.onError(new VideoEncoder.SourceLost("Camera disconnected (another app took it?)."));
            }
            @Override public void onError(CameraDevice d, int error) {
                d.close();
                if (!stopped) errors.onError(new VideoEncoder.SourceLost(error == ERROR_CAMERA_DISABLED
                        ? "Camera paused by Android (app not in front, or folded/unfolded)." : "Camera error " + error + "."));
            }
        }, h);
    }

    private String pick(CameraManager cm) throws CameraAccessException {
        int want = front ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
        for (String id : cm.getCameraIdList()) {
            Integer facing = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == want) return id;      // the first one is the main camera
        }
        return null;
    }

    /** A fixed range at the wanted rate if there is one, else the widest ending there, else a fixed 30. */
    private static Range<Integer> pickRange(CameraCharacteristics cc, int fps) {
        Range<Integer>[] ranges = cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        Range<Integer> best = null;
        if (ranges != null) {
            for (Range<Integer> r : ranges) if (r.getLower() == fps && r.getUpper() == fps) return r;
            for (Range<Integer> r : ranges)
                if (r.getUpper() == fps && (best == null || r.getLower() > best.getLower())) best = r;
            if (best != null) return best;
            for (Range<Integer> r : ranges) if (r.getLower() == 30 && r.getUpper() == 30) return r;
            for (Range<Integer> r : ranges) if (best == null || r.getUpper() > best.getUpper()) best = r;
        }
        return best != null ? best : new Range<>(30, 30);
    }

    @Override public void stop() {
        stopped = true;
        CameraCaptureSession s = session;
        if (s != null) try { s.close(); } catch (RuntimeException ignored) { }
        CameraDevice d = device;
        if (d != null) try { d.close(); } catch (RuntimeException ignored) { }
        if (thread != null) thread.quitSafely();
    }
}
