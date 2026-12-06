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

    /** {@code mr}: draw the MR gates over the picture, or null. */
    UvcSource(Context context, UsbDevice device, MrSession mr) {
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

        // largest picture that fits the encoder; MJPEG first (less USB bandwidth), else YUYV
        int format = UVCCamera.FRAME_FORMAT_MJPEG;
        Size best = pick(camera.getSupportedSizeList(UVCCamera.FRAME_FORMAT_MJPEG), width, height);
        if (best == null) {
            format = UVCCamera.FRAME_FORMAT_YUYV;
            best = pick(camera.getSupportedSizeList(UVCCamera.FRAME_FORMAT_YUYV), width, height);
        }
        if (best == null) throw new IllegalStateException("The receiver lists no picture sizes.");
        try {
            camera.setPreviewSize(best.width, best.height, format);
        } catch (RuntimeException e) {     // some receivers only stream one format well
            format = format == UVCCamera.FRAME_FORMAT_MJPEG ? UVCCamera.FRAME_FORMAT_YUYV : UVCCamera.FRAME_FORMAT_MJPEG;
            camera.setPreviewSize(best.width, best.height, format);
        }
        scaler = new GlScaler(target, width, height, best.width, best.height, mr == null ? null : mr.renderer(true));
        scaler.watchFlat = true;
        camera.setPreviewDisplay(scaler.input());
        camera.startPreview();
        described = "analog receiver " + name(device) + ", " + best.width + "x" + best.height
                + (format == UVCCamera.FRAME_FORMAT_MJPEG ? " MJPEG" : " YUYV") + " fitted into " + width + "x" + height
                + (mr != null ? ", MR gates" : "");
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
