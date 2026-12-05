// SPDX-License-Identifier: GPL-3.0-or-later
// Phase 2 / 3: a phone camera, or an analog 5.8 GHz receiver that Android offers as an external USB camera
// (Camera2 LENS_FACING_EXTERNAL), into the encoder. When the camera can give the encoder's size it writes straight
// into the encoder's surface; otherwise (a receiver's 720x480) GlScaler fits it in with black bars.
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
import com.devilcg.goggles2bridge.mr.MrSession;
import java.util.Collections;

final class CameraSource implements VideoEncoder.Source {
    private final Context context;
    static final int BACK = CameraCharacteristics.LENS_FACING_BACK, FRONT = CameraCharacteristics.LENS_FACING_FRONT,
            EXTERNAL = CameraCharacteristics.LENS_FACING_EXTERNAL;
    private final int facing;
    private GlScaler scaler;
    private HandlerThread thread;
    private volatile CameraDevice device;
    private volatile CameraCaptureSession session;
    private volatile boolean stopped;
    private String described = "camera";
    private final MrSession mr;

    CameraSource(Context context, int facing) { this(context, facing, null); }

    /** {@code mr}: draw the MR gates over the picture (always through GlScaler), or null. */
    CameraSource(Context context, int facing, MrSession mr) {
        this.context = context.getApplicationContext();
        this.facing = facing;
        this.mr = mr;
    }

    private String facingName() { return facing == EXTERNAL ? "USB camera / receiver" : facing == FRONT ? "front camera" : "back camera"; }

    /** The id of the first camera facing that way, or null. An analog receiver shows up as EXTERNAL if the phone
     *  supports USB cameras (UVC) in Camera2. */
    static String find(Context context, int facing) {
        try {
            CameraManager cm = context.getSystemService(CameraManager.class);
            for (String id : cm.getCameraIdList()) {
                Integer f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (f != null && f == facing) return id;
            }
        } catch (CameraAccessException | RuntimeException ignored) { }
        return null;
    }

    private String cameraId;
    private Range<Integer> range;

    @Override public String describe() { return described; }

    @Override public int frameRate(int wanted) throws Exception {
        CameraManager cm = context.getSystemService(CameraManager.class);
        cameraId = find(context, facing);
        if (cameraId == null) throw new VideoEncoder.SourceLost("No " + facingName() + " found.");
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
        if (map == null) throw new IllegalStateException("Camera " + id + " lists no picture sizes.");
        boolean direct = false;
        Size[] codecSizes = map.getOutputSizes(MediaCodec.class);
        if (codecSizes != null)
            for (Size s : codecSizes) if (s.getWidth() == width && s.getHeight() == height) direct = true;
        Surface into = target;
        String size = width + "x" + height;
        if (mr != null) direct = false;     // the gates are drawn by OpenGL
        if (!direct) {          // e.g. a receiver at 720x480: the largest size it has, fitted in by OpenGL
            Size best = null;
            for (Size s : map.getOutputSizes(android.graphics.SurfaceTexture.class)) {
                long a = (long) s.getWidth() * s.getHeight();
                boolean fits = s.getWidth() <= width && s.getHeight() <= height;
                if (best == null || (fits && (a > (long) best.getWidth() * best.getHeight()
                        || best.getWidth() > width || best.getHeight() > height))) best = s;
            }
            if (best == null) throw new IllegalStateException("Camera " + id + " lists no picture sizes.");
            scaler = new GlScaler(target, width, height, best.getWidth(), best.getHeight(),
                    mr == null ? null : mr.renderer(facing == EXTERNAL));
            into = scaler.input();
            size = best.getWidth() + "x" + best.getHeight() + " fitted into " + width + "x" + height;
        }
        final Surface out = into;
        described = facingName() + " " + id + ", " + size + ", " + range.getLower() + "-" + range.getUpper() + " fps"
                + (mr != null ? ", MR gates" : "");

        thread = new HandlerThread("camera");
        thread.start();
        Handler h = new Handler(thread.getLooper());
        cm.openCamera(id, new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice d) {
                device = d;
                if (stopped) { d.close(); return; }
                try {
                    CaptureRequest.Builder rb = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                    rb.addTarget(out);
                    rb.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range);
                    rb.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF);
                    rb.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_FAST);
                    rb.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_FAST);
                    SessionConfiguration sc = new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                            Collections.singletonList(new OutputConfiguration(out)), h::post,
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
        if (scaler != null) { scaler.release(); scaler = null; }
    }
}
