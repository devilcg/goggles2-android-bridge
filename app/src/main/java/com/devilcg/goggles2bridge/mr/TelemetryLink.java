// SPDX-License-Identifier: GPL-3.0-or-later
// The pilot's radio on the phone's USB (through the same hub as the goggles and the receiver): an EdgeTX radio set to
// USB "Serial (VCP)" with the port in "Telemetry Mirror" mode passes on the CRSF telemetry of its ExpressLRS / Crossfire
// module. This reads that serial stream (USB CDC-ACM, no driver library needed) and feeds it to Crsf on its own thread.
package com.devilcg.goggles2bridge.mr;

import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.SystemClock;

public final class TelemetryLink {
    static final int CDC_COMM = 0x02, CDC_DATA = 0x0A;

    private final UsbManager usb;
    private final UsbDevice device;
    private final Crsf crsf;
    private UsbDeviceConnection conn;
    private UsbInterface data;
    private volatile boolean running;
    private Thread thread;
    public volatile long bytes;

    public TelemetryLink(UsbManager usb, UsbDevice device, Crsf crsf) {
        this.usb = usb; this.device = device; this.crsf = crsf;
    }

    /** A USB serial device (CDC-ACM: a communication and a data interface), e.g. an EdgeTX radio in VCP mode. */
    public static boolean isRadio(UsbDevice d) {
        if (d == null || d.getVendorId() == 0x2CA3) return false;                // DJI goggles
        boolean comm = false, dat = false;
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            int c = d.getInterface(i).getInterfaceClass();
            if (c == CDC_COMM) comm = true;
            if (c == CDC_DATA) dat = true;
        }
        return comm && dat;
    }

    public static UsbDevice find(UsbManager usb) {
        for (UsbDevice d : usb.getDeviceList().values()) if (isRadio(d)) return d;
        return null;
    }

    public UsbDevice device() { return device; }

    public String name() {
        String p = device.getProductName();
        return p != null ? p : String.format("USB serial %04x:%04x", device.getVendorId(), device.getProductId());
    }

    /** Opens the serial port and starts reading; false if it could not. Needs the USB permission. */
    public boolean start() {
        conn = usb.openDevice(device);
        if (conn == null) return false;
        UsbEndpoint in = null;
        int commId = 0;
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface f = device.getInterface(i);
            if (f.getInterfaceClass() == CDC_COMM) { commId = f.getId(); conn.claimInterface(f, true); }
            if (f.getInterfaceClass() == CDC_DATA && in == null)
                for (int e = 0; e < f.getEndpointCount(); e++) {
                    UsbEndpoint ep = f.getEndpoint(e);
                    if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.getDirection() == UsbConstants.USB_DIR_IN) {
                        in = ep;
                        data = f;
                    }
                }
        }
        if (in == null || !conn.claimInterface(data, true)) { conn.close(); conn = null; return false; }
        // 420000 baud 8N1 (CRSF), DTR + RTS on; a virtual port ignores the rate but some want the lines up
        byte[] coding = {(byte) 0xA0, (byte) 0x68, 0x06, 0x00, 0, 0, 8};
        conn.controlTransfer(0x21, 0x20, 0, commId, coding, coding.length, 200);
        conn.controlTransfer(0x21, 0x22, 0x03, commId, null, 0, 200);
        final UsbEndpoint ep = in;
        running = true;
        thread = new Thread(() -> {
            byte[] buf = new byte[512];
            while (running) {
                int n = conn.bulkTransfer(ep, buf, buf.length, 200);
                if (n > 0) {
                    bytes += n;
                    crsf.feed(buf, 0, n, SystemClock.elapsedRealtimeNanos() / 1e9);
                }
            }
        }, "crsf-telemetry");
        thread.start();
        return true;
    }

    public void stop() {
        running = false;
        if (thread != null) {
            try { thread.join(500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            thread = null;
        }
        if (conn != null) {
            if (data != null) conn.releaseInterface(data);
            conn.close();
            conn = null;
        }
    }
}
