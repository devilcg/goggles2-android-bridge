// SPDX-License-Identifier: GPL-3.0-or-later
// Phase 3: an analog 5.8 GHz receiver that is a USB video device (UVC: Eachine ROTG02, Skydroid UVC, ...).
// Most phones (Samsung included) do not offer USB cameras through Camera2, so this talks to the receiver
// directly with a userspace UVC driver (libuvc + libusb through Android's USB host API, isochronous transfers),
// from AndroidUSBCamera's libuvc module (Apache-2.0, jiangdongguo; based on saki4510t/UVCCamera).
// The receiver's picture (720x480 / 640x480, MJPEG or YUYV) is drawn into GlScaler, which fits it into the
// encoder's 1280x720 with black bars.
package com.devilcg.goggles2bridge;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.view.Surface;
import com.devilcg.goggles2bridge.mr.MrSession;
import com.jiangdg.usb.USBMonitor;
import com.jiangdg.uvc.UVCCamera;
import com.jiangdg.utils.Size;
import java.util.List;

final class UvcSource implements VideoEncoder.Source {
    static final int USB_CLASS_VIDEO = 14, USB_CLASS_MISC = 0xEF;

    private final Context context;
    private final UsbDevice device;
    private USBMonitor monitor;
    private UVCCamera camera;
    private GlScaler scaler;
    private String described = "analog receiver";
    private final MrSession mr;

    /** Receiver formats for {@code formatChoice}: auto, YUY2 (uncompressed) first, MJPEG first. */
    static final int FORMAT_AUTO = 0, FORMAT_YUYV = 1, FORMAT_MJPEG = 2;
    private final int formatChoice;

    /** {@code mr}: draw the MR gates over the picture, or null. */
    UvcSource(Context context, UsbDevice device, MrSession mr) {
        this(context, device, mr, FORMAT_AUTO);
    }

    UvcSource(Context context, UsbDevice device, MrSession mr, int formatChoice) {
        this.formatChoice = formatChoice;
        this.context = context.getApplicationContext();
        this.device = device;
        this.mr = mr;
    }

    /** The first USB video (UVC) device that is not the goggles, or null. */
    static UsbDevice find(UsbManager usb) {
        for (UsbDevice d : usb.getDeviceList().values()) {
            if (d.getVendorId() == GogglesLink.VENDOR_ID) continue;
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                UsbInterface f = d.getInterface(i);
                if (f.getInterfaceClass() == USB_CLASS_VIDEO) return d;
            }
        }
        return null;
    }

    static String name(UsbDevice d) {
        String p = d.getProductName();
        return (p != null && !p.trim().isEmpty() ? p.trim() : "USB video device")
                + String.format(" (%04x:%04x)", d.getVendorId(), d.getProductId());
    }

    private volatile Surface pvSurface;
    private volatile int pvW, pvH;

    /** Show the receiver's picture on an on-screen surface too (the phone preview); null stops it. Kept pending if
     *  the scaler isn't up yet, and applied when {@link #start} builds it. */
    void setPreview(Surface s, int w, int h) {
        pvSurface = s; pvW = w; pvH = h;
        GlScaler sc = scaler;
        if (sc != null) { if (s != null) sc.setPreview(s, w, h); else sc.clearPreview(); }
    }
    void clearPreview() { setPreview(null, 0, 0); }

    @Override public String describe() { return described; }

    @Override public int frameRate(int wanted) { return 30; }    // analog video: 30 (NTSC) or 25 (PAL)

    @Override public void start(Surface target, int width, int height, int fps, VideoEncoder.Sink errors) throws Exception {
        UsbManager usb = context.getSystemService(UsbManager.class);
        if (!usb.hasPermission(device)) throw new VideoEncoder.SourceLost("No USB permission for the receiver.");
        monitor = new USBMonitor(context, new USBMonitor.OnDeviceConnectListener() {
            @Override public void onAttach(UsbDevice d) { }
            @Override public void onDetach(UsbDevice d) { }
            @Override public void onConnect(UsbDevice d, USBMonitor.UsbControlBlock b, boolean createNew) { }
            @Override public void onDisconnect(UsbDevice d, USBMonitor.UsbControlBlock b) { }
            @Override public void onCancel(UsbDevice d) { }
        });
        camera = new UVCCamera();
        camera.open(monitor.openDevice(device));

        // Auto, lowest delay first: the fastest frame rate, and at the same rate YUYV, which comes uncompressed (MJPEG
        // has to be decoded on the phone first). MJPEG when YUYV can't give the same picture size, or doesn't work.
        // The developer panel can force YUY2 or MJPEG, to compare receivers and capture sticks.
        java.util.List<Size> mjpegs = camera.getSupportedSizeList(UVCCamera.FRAME_FORMAT_MJPEG);
        Size mjpeg = pick(mjpegs, width, height);
        Size yuyv = pick(camera.getSupportedSizeList(UVCCamera.FRAME_FORMAT_YUYV), width, height);
        if (mjpeg == null && yuyv == null) throw new IllegalStateException("The receiver lists no picture sizes.");
        boolean sameSize = mjpeg != null && yuyv != null && mjpeg.width == yuyv.width && mjpeg.height == yuyv.height;
        boolean useYuyv;
        switch (formatChoice) {
            case FORMAT_YUYV: useYuyv = yuyv != null; break;
            case FORMAT_MJPEG: useYuyv = mjpeg == null; break;
            default: useYuyv = yuyv != null && (mjpeg == null || (sameSize && maxFps(yuyv) >= maxFps(mjpeg)));
        }
        int format = useYuyv ? UVCCamera.FRAME_FORMAT_YUYV : UVCCamera.FRAME_FORMAT_MJPEG;
        Size best = useYuyv ? yuyv : mjpeg;
        try {
            preview(best, format);
        } catch (RuntimeException e) {     // some receivers only stream one format well
            format = format == UVCCamera.FRAME_FORMAT_MJPEG ? UVCCamera.FRAME_FORMAT_YUYV : UVCCamera.FRAME_FORMAT_MJPEG;
            preview(best, format);
        }
        this.size = best;
        this.format = format;
        // MJPEG at the same size to fall back to, if YUYV sends nothing
        this.otherFormatFits = format == UVCCamera.FRAME_FORMAT_YUYV && has(mjpegs, best);
        scaler = new GlScaler(target, width, height, best.width, best.height, mr == null ? null : mr.renderer(true));
        scaler.watchFlat = true;
        if (pvSurface != null) scaler.setPreview(pvSurface, pvW, pvH);   // a phone preview asked for before the scaler was up
        camera.setPreviewDisplay(scaler.input());
        camera.startPreview();
        this.outW = width;
        this.outH = height;
        describe(best, format);
        // A receiver behind a USB hub (shared with the goggles) can accept uncompressed YUYV and then send
        // nothing: no bandwidth for it. Then MJPEG, at the same size, so the picture keeps its shape.
        if (format == UVCCamera.FRAME_FORMAT_YUYV && otherFormatFits) {
            Thread t = new Thread(this::checkYuyv, "uvc-yuyv-check");
            t.setDaemon(true);
            t.start();
        }
    }

    private Size size;
    private int format, outW, outH;
    private boolean otherFormatFits;

    private void preview(Size s, int format) {
        int fps = Math.max(1, Math.round(maxFps(s)));
        camera.setPreviewSize(s.width, s.height, UVCCamera.DEFAULT_PREVIEW_MIN_FPS, Math.max(fps, 30), format,
                UVCCamera.DEFAULT_BANDWIDTH);
    }

    private void describe(Size s, int format) {
        described = "analog receiver " + name(device) + ", " + s.width + "x" + s.height
                + (format == UVCCamera.FRAME_FORMAT_MJPEG ? " MJPEG" : " YUYV (uncompressed, lower delay)")
                + " fitted into " + outW + "x" + outH + (mr != null ? ", MR gates" : "");
    }

    private void checkYuyv() {
        try { Thread.sleep(2500); } catch (InterruptedException e) { return; }
        UVCCamera c = camera;
        GlScaler sc = scaler;
        if (c == null || sc == null || sc.framesIn() > 0) return;
        android.util.Log.w("UvcSource", "No pictures in YUYV after 2.5 s: switching the receiver to MJPEG");
        try {
            c.stopPreview();
            camera.setPreviewSize(size.width, size.height, UVCCamera.DEFAULT_PREVIEW_MIN_FPS,
                    Math.max(30, Math.round(maxFps(size))), UVCCamera.FRAME_FORMAT_MJPEG, UVCCamera.DEFAULT_BANDWIDTH);
            c.setPreviewDisplay(sc.input());
            c.startPreview();
            format = UVCCamera.FRAME_FORMAT_MJPEG;
            describe(size, format);
        } catch (RuntimeException e) {
            android.util.Log.w("UvcSource", "MJPEG didn't start either: " + e);
        }
    }

    static boolean has(java.util.List<Size> sizes, Size s) {
        if (sizes == null || s == null) return false;
        for (Size o : sizes) if (o.width == s.width && o.height == s.height) return true;
        return false;
    }

    /** The highest frame rate the receiver lists for this size; 30 when it lists none. */
    static float maxFps(Size s) {
        float best = 0;
        if (s != null && s.fps != null) for (float f : s.fps) best = Math.max(best, f);
        return best > 0 ? best : 30;
    }

    private static Size pick(List<Size> sizes, int maxW, int maxH) {
        Size best = null;
        if (sizes == null) return null;
        for (Size s : sizes) {
            boolean fits = s.width <= maxW && s.height <= maxH;
            boolean bestFits = best != null && best.width <= maxW && best.height <= maxH;
            if (best == null || (fits && !bestFits) || (fits == bestFits && s.width * s.height > best.width * best.height))
                best = s;
        }
        return best;
    }

    @Override public void stop() {
        UVCCamera c = camera;
        camera = null;
        if (c != null) {
            try { c.stopPreview(); } catch (RuntimeException ignored) { }
            try { c.destroy(); } catch (RuntimeException ignored) { }
        }
        if (scaler != null) { scaler.release(); scaler = null; }
        if (monitor != null) { try { monitor.destroy(); } catch (RuntimeException ignored) { } monitor = null; }
    }
}
