// SPDX-License-Identifier: GPL-3.0-or-later
// Find DJI Goggles 2 / Integra on USB (through a hub's USB-A port), ask for permission, run the Virtual Flight
// handshake and send a picture: the test picture (phase 1) or a phone camera (phase 2). Refuses more than one DJI 2ca3:0020 device (Goggles 3
// shares the id). Shows a millisecond clock too: photograph the phone and the goggles' view together.
package com.devilcg.goggles2bridge;

import android.app.Activity;
import android.Manifest;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements Bridge.Listener {
    private static final String ACTION_PERMISSION = "com.devilcg.goggles2bridge.USB_PERMISSION";
    private static final int FPS = 60;

    private UsbManager usb;
    private TextView log, stats, clock;
    private Button startButton, sourceButton, sizeButton;
    private boolean hd720 = true;   // 1280x720 (default): Goggles 2 shows it, and fast motion has no blocks, unlike 1080p
    private static final String[] SOURCES = {"Test picture", "Back camera", "Front camera"};
    private int source;
    private Bridge bridge;
    /** One clock for the phone screen and the test picture: photograph both to read the delay. */
    static final long CLOCK_START = SystemClock.elapsedRealtime();
    private final long clockStart = CLOCK_START;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (ACTION_PERMISSION.equals(a)) {
                UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && d != null) begin(d);
                else say("USB permission was not given.");
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(a)) {
                UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (d != null && d.getVendorId() == GogglesLink.VENDOR_ID && bridge != null) {
                    say("Goggles unplugged.");
                    bridge.stop();
                }
            }
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        usb = (UsbManager) getSystemService(USB_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 48, 32, 32);
        root.setBackgroundColor(Color.rgb(12, 16, 40));
        TextView title = text("Goggles 2 Android Bridge", 22, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text("Test picture (phase 1) or phone camera (phase 2) into DJI Goggles 2 / Integra (Virtual Flight). "
                + "Phone → USB-C hub → USB-A to USB-C cable → goggles.", 14, Color.LTGRAY));
        clock = text("", 44, Color.rgb(255, 220, 80));
        clock.setTypeface(Typeface.MONOSPACE);
        clock.setGravity(Gravity.CENTER);
        root.addView(clock);
        sourceButton = new Button(this);
        sourceButton.setOnClickListener(v -> {
            if (bridge != null) return;                 // pick before starting
            source = (source + 1) % SOURCES.length;
            showSource();
        });
        root.addView(sourceButton);
        sizeButton = new Button(this);
        sizeButton.setOnClickListener(v -> {
            if (bridge != null) return;
            hd720 = !hd720;
            showSource();
        });
        root.addView(sizeButton);
        startButton = new Button(this);
        startButton.setText(START);
        startButton.setOnClickListener(v -> toggle());
        root.addView(startButton);
        stats = text("", 14, Color.rgb(120, 255, 170));
        stats.setTypeface(Typeface.MONOSPACE);
        root.addView(stats);
        log = text("", 13, Color.WHITE);
        log.setTypeface(Typeface.MONOSPACE);
        ScrollView sv = new ScrollView(this);
        sv.addView(log);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        IntentFilter f = new IntentFilter(ACTION_PERMISSION);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, f);

        // same clock as the test picture (elapsed time since the app started): photograph both to read the delay
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long t) {
                long ms = SystemClock.elapsedRealtime() - clockStart;
                clock.setText(String.format(Locale.US, "%d.%03d s", ms / 1000, ms % 1000));
                Choreographer.getInstance().postFrameCallback(this);
            }
        });
        showSource();
        say("Ready. Goggles on, data cable into a USB-A port of the hub, then press the button.");
        if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(getIntent().getAction())) say("Goggles attached.");
    }

    private static final String START = "Connect goggles and send";

    private void showSource() {
        sourceButton.setText("Picture: " + SOURCES[source] + "  (tap to change)");
        sizeButton.setText("Size: " + (hd720 ? "1280x720" : "1920x1080") + "  (tap to change)");
    }

    private VideoEncoder.Source newSource() {
        return source == 0 ? new PatternSource() : new CameraSource(this, source == 2);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) toggle();
        else say("Camera permission was not given.");
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setPadding(0, 8, 0, 8);
        return t;
    }

    private void toggle() {
        if (bridge != null) {
            bridge.stop();
            return;
        }
        if (source != 0 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
            return;
        }
        List<UsbDevice> found = GogglesLink.djiDevices(usb);
        if (found.isEmpty()) {
            say("No DJI 2ca3:0020 device on USB. Check: goggles on; a data cable; the goggles in a USB-A port of the "
                    + "hub (a USB-C to USB-C cable can make the goggles the host, then the phone sees nothing).");
            return;
        }
        if (found.size() > 1) {
            say(found.size() + " DJI devices with USB id 2ca3:0020 are connected. Goggles 3 uses the same id, "
                    + "so the app does not guess. Unplug the other one. Nothing was sent.");
            return;
        }
        UsbDevice d = found.get(0);
        if (GogglesLink.controlInterface(d) == null) {
            say("This DJI device has no Virtual Flight interface (MI_04). Nothing was sent.");
            return;
        }
        if (usb.hasPermission(d)) begin(d);
        else {
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            Intent i = new Intent(ACTION_PERMISSION).setPackage(getPackageName());
            usb.requestPermission(d, PendingIntent.getBroadcast(this, 0, i, flags));
            say("Asking for USB permission...");
        }
    }

    private void begin(UsbDevice d) {
        try {
            GogglesLink link = new GogglesLink(usb, d);
            say("Opened " + d.getDeviceName() + " (interface 4).");
            // Fold4 cameras at 1080p: P-frames of 59-72 KB at 6-5 Mbps, settled at 2.5 Mbps / QP 46
            bridge = new Bridge(link, hd720 ? 1280 : 1920, hd720 ? 720 : 1080, FPS,
                    source == 0 || hd720 ? 0 : 3, this::newSource, this);
            bridge.start();
            startButton.setText("Stop");
        } catch (Exception e) {
            say("Could not open the goggles: " + e.getMessage());
        }
    }

    private void say(String s) {
        runOnUiThread(() -> {
            long ms = SystemClock.elapsedRealtime() - clockStart;
            log.append(String.format(Locale.US, "[%d.%01d] %s%n", ms / 1000, (ms % 1000) / 100, s));
        });
    }

    // ---- Bridge.Listener ----
    @Override public void status(String line) { say(line); }
    @Override public void stats(String line) { runOnUiThread(() -> stats.setText(line)); }
    @Override public void stopped(String why) {
        say(why);
        runOnUiThread(() -> {
            bridge = null;
            startButton.setText(START);
        });
    }

    @Override protected void onDestroy() {
        if (bridge != null) bridge.stop();
        unregisterReceiver(receiver);
        super.onDestroy();
    }
}
