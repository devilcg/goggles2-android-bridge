// SPDX-License-Identifier: GPL-3.0-or-later
// Find DJI Goggles 2 / Integra on USB (through a hub's USB-A port), ask for permission, run the Virtual Flight
// handshake and send a picture: the test picture (phase 1) or a phone camera (phase 2). Refuses more than one
// DJI 2ca3:0020 device (Goggles 3 shares the id). The millisecond clock is the same one the test picture draws:
// photograph the phone and the goggles' view together to read the delay.
package com.devilcg.goggles2bridge;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

public class MainActivity extends Activity implements Bridge.Listener {
    private static final String ACTION_PERMISSION = "com.devilcg.goggles2bridge.USB_PERMISSION";
    private static final int FPS = 60;

    // colours: AERORUSH FPV orange on near-black, like the club logo
    private static final int BG = 0xFF0E0E10, CARD = 0xFF18181C, CARD2 = 0xFF24242A, TEXT = 0xFFF4F2EF,
            MUTED = 0xFF8F8C95, PINK = 0xFFF08E45, PURPLE = 0xFFE5572E, GREEN = 0xFF3DDC97,
            YELLOW = 0xFFFFD54F, RED = 0xFFFF5C6C;

    private static final String[] SOURCES = {"Test picture", "Back camera", "Front camera"};
    private static final String[] SIZES = {"720p", "1080p"};

    private UsbManager usb;
    private Bridge bridge;
    private int source = 1;             // back camera
    private boolean hd720 = true;       // 1280x720 (default): Goggles 2 shows it, and fast motion has no blocks, unlike 1080p

    private TextView clock, statusText, startButton, logView, logToggle, hint;
    private View statusDot, budgetFill;
    private LinearLayout sourcePicker, sizePicker;
    private TextView[] sourceTabs = new TextView[SOURCES.length], sizeTabs = new TextView[SIZES.length];
    private TextView vFps, vMbps, vStep, vKey, vP, vDropped, budgetText;
    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private boolean logOpen;

    /** One clock for the phone screen and the test picture: photograph both to read the delay. */
    static final long CLOCK_START = SystemClock.elapsedRealtime();

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (ACTION_PERMISSION.equals(a)) {
                UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && d != null) begin(d);
                else { say("USB permission was not given."); setStatus("Idle", MUTED); }
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(a)) {
                UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (d != null && d.getVendorId() == GogglesLink.VENDOR_ID && bridge != null) {
                    say("Goggles unplugged.");
                    bridge.stop();
                }
            }
        }
    };

    // ---------------------------------------------------------------- layout

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        usb = (UsbManager) getSystemService(USB_SERVICE);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        col.setPadding(pad, dp(12), pad, dp(28));

        col.addView(header());
        col.addView(clockCard(), gap(16));
        col.addView(pickers(), gap(12));
        col.addView(startButton(), gap(16));
        col.addView(statsGrid(), gap(16));
        col.addView(budgetBar(), gap(12));
        hint = label("Phone → USB-C hub → USB-A to USB-C cable → goggles.\nOpen More › DJI Virtual Flight on the goggles first.",
                13, MUTED);
        hint.setLineSpacing(dp(3), 1f);
        col.addView(card(hint), gap(12));
        col.addView(logCard(), gap(12));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.addView(col);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {   // Android 15 draws behind the system bars
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(scroll);

        IntentFilter f = new IntentFilter(ACTION_PERMISSION);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, f);

        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long t) {
                long ms = SystemClock.elapsedRealtime() - CLOCK_START;
                clock.setText(String.format(Locale.US, "%d.%03d", ms / 1000, ms % 1000));
                Choreographer.getInstance().postFrameCallback(this);
            }
        });
        setStatus("Idle", MUTED);
        clearMetrics();
        say("Ready.");
        if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(getIntent().getAction())) say("Goggles attached.");
    }

    private View header() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.drawable.ic_aerorush_mark);
        logo.setPadding(dp(8), dp(8), dp(8), dp(8));
        logo.setBackground(round(CARD, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(52), dp(52));
        lp.rightMargin = dp(14);
        row.addView(logo, lp);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = label("Goggles Bridge", 26, TEXT);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        titles.addView(title);
        titles.addView(label("AERORUSH FPV  ·  DJI Goggles 2 / Integra", 13, MUTED));
        row.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(12), dp(7), dp(14), dp(7));
        pill.setBackground(round(CARD2, 50));
        statusDot = new View(this);
        statusDot.setBackground(round(MUTED, 50));
        pill.addView(statusDot, new LinearLayout.LayoutParams(dp(9), dp(9)));
        statusText = label("Idle", 13, TEXT);
        statusText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        statusText.setPadding(dp(8), 0, 0, 0);
        pill.addView(statusText);
        row.addView(pill);
        return row;
    }

    private View clockCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(caps("Latency clock"));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        clock = label("0.000", 54, YELLOW);
        clock.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        row.addView(clock);
        TextView unit = label(" s", 22, YELLOW);
        unit.setPadding(0, 0, 0, dp(10));
        row.addView(unit);
        c.addView(row);
        TextView cap = label("The test picture shows the same clock. Photograph both to read the delay.", 12, MUTED);
        cap.setGravity(Gravity.CENTER);
        c.addView(cap);
        return card(c);
    }

    private View pickers() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(caps("Picture"));
        sourcePicker = segmented(SOURCES, sourceTabs, source, i -> source = i);
        c.addView(sourcePicker, gap(8));
        c.addView(caps("Resolution"), gap(14));
        sizePicker = segmented(SIZES, sizeTabs, hd720 ? 0 : 1, i -> hd720 = i == 0);
        c.addView(sizePicker, gap(8));
        return card(c);
    }

    private View startButton() {
        startButton = label("", 17, Color.WHITE);
        startButton.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        startButton.setGravity(Gravity.CENTER);
        startButton.setOnClickListener(v -> toggle());
        showRunning(false);
        startButton.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58)));
        return startButton;
    }

    private View statsGrid() {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r1 = new LinearLayout(this), r2 = new LinearLayout(this);
        vFps = tile(r1, "FPS", 0);
        vMbps = tile(r1, "Mbps", 10);
        vStep = tile(r1, "Encoder step", 10);
        vKey = tile(r2, "Keyframe KB", 0);
        vP = tile(r2, "P-frame KB", 10);
        vDropped = tile(r2, "Dropped", 10);
        grid.addView(r1);
        grid.addView(r2, gap(10));
        return grid;
    }

    private TextView tile(LinearLayout row, String name, int leftGapDp) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(dp(14), dp(12), dp(14), dp(12));
        t.setBackground(round(CARD, 16));
        TextView v = label("–", 24, TEXT);
        v.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        t.addView(v);
        t.addView(label(name, 12, MUTED));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(leftGapDp);
        row.addView(t, lp);
        return v;
    }

    /** Largest frame against the goggles' 56 KB cap. */
    private View budgetBar() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.addView(caps("Frame size vs 56 KB cap"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        budgetText = label("–", 12, MUTED);
        top.addView(budgetText);
        c.addView(top);
        FrameLayout track = new FrameLayout(this);
        track.setBackground(round(CARD2, 50));
        budgetFill = new View(this);
        budgetFill.setBackground(round(GREEN, 50));
        track.addView(budgetFill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        c.addView(track, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)) {{ topMargin = dp(10); }});
        return card(c);
    }

    private View logCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(caps("Log"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        logToggle = label("Show", 13, PINK);
        logToggle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        top.addView(logToggle);
        top.setOnClickListener(v -> {
            logOpen = !logOpen;
            logView.setVisibility(logOpen ? View.VISIBLE : View.GONE);
            logToggle.setText(logOpen ? "Hide" : "Show");
        });
        c.addView(top);
        logView = label("", 11, 0xFFC9CFE0);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setLineSpacing(dp(2), 1f);
        logView.setTextIsSelectable(true);
        logView.setVisibility(View.GONE);
        c.addView(logView, gap(10));
        return card(c);
    }

    private LinearLayout segmented(String[] labels, TextView[] tabs, int selected, IntConsumer pick) {
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(4), dp(4), dp(4), dp(4));
        box.setBackground(round(CARD2, 14));
        for (int i = 0; i < labels.length; i++) {
            TextView t = label(labels[i], 14, MUTED);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(10), 0, dp(10));
            final int idx = i;
            t.setOnClickListener(v -> {
                if (bridge != null) return;          // pick before starting
                pick.accept(idx);
                select(tabs, idx);
            });
            tabs[i] = t;
            box.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        select(tabs, selected);
        return box;
    }

    private void select(TextView[] tabs, int idx) {
        for (int i = 0; i < tabs.length; i++) {
            boolean on = i == idx;
            tabs[i].setBackground(on ? round(PINK, 11) : null);
            tabs[i].setTextColor(on ? Color.WHITE : MUTED);
            tabs[i].setTypeface(Typeface.create("sans-serif-medium", on ? Typeface.BOLD : Typeface.NORMAL));
        }
    }

    // ---------------------------------------------------------------- helpers

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout.LayoutParams gap(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView label(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private TextView caps(String s) {
        TextView t = label(s.toUpperCase(Locale.US), 11, MUTED);
        t.setLetterSpacing(0.12f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    private View card(View content) {
        FrameLayout f = new FrameLayout(this);
        f.setPadding(dp(18), dp(16), dp(18), dp(16));
        f.setBackground(round(CARD, 20));
        f.addView(content);
        return f;
    }

    private void showRunning(boolean on) {
        Drawable bg;
        if (on) {
            bg = round(0xFF2A3150, 18);
            startButton.setText("Stop");
            startButton.setTextColor(RED);
        } else {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{PINK, PURPLE});
            g.setCornerRadius(dp(18));
            bg = g;
            startButton.setText("Connect & send");
            startButton.setTextColor(Color.WHITE);
        }
        startButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), bg, null));
        float a = on ? 0.45f : 1f;
        if (sourcePicker != null) sourcePicker.setAlpha(a);
        if (sizePicker != null) sizePicker.setAlpha(a);
    }

    private void setStatus(String s, int color) {
        runOnUiThread(() -> {
            statusText.setText(s);
            statusDot.setBackground(round(color, 50));
        });
    }

    private void clearMetrics() {
        for (TextView v : new TextView[]{vFps, vMbps, vStep, vKey, vP, vDropped}) v.setText("–");
        budgetText.setText("–");
        budgetFill.getLayoutParams().width = 0;
        budgetFill.requestLayout();
    }

    // ---------------------------------------------------------------- actions

    private VideoEncoder.Source newSource() {
        return source == 0 ? new PatternSource() : new CameraSource(this, source == 2);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) toggle();
        else say("Camera permission was not given.");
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
            problem("No goggles on USB. Check: goggles on; a data cable; the goggles in a USB-A port of the hub "
                    + "(a USB-C to USB-C cable can make the goggles the host, then the phone sees nothing).");
            return;
        }
        if (found.size() > 1) {
            problem(found.size() + " DJI devices with USB id 2ca3:0020 are connected. Goggles 3 uses the same id, "
                    + "so the app does not guess. Unplug the other one. Nothing was sent.");
            return;
        }
        UsbDevice d = found.get(0);
        if (GogglesLink.controlInterface(d) == null) {
            problem("This DJI device has no Virtual Flight interface (MI_04). Nothing was sent.");
            return;
        }
        setStatus("Connecting", YELLOW);
        if (usb.hasPermission(d)) begin(d);
        else {
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            Intent i = new Intent(ACTION_PERMISSION).setPackage(getPackageName());
            usb.requestPermission(d, PendingIntent.getBroadcast(this, 0, i, flags));
            say("Asking for USB permission...");
        }
    }

    private void problem(String s) {
        say(s);
        setStatus("Check cable", RED);
        hint.setText(s);
        hint.setTextColor(RED);
    }

    private void begin(UsbDevice d) {
        try {
            GogglesLink link = new GogglesLink(usb, d);
            say("Opened " + d.getDeviceName() + " (interface 4).");
            // Fold4 cameras at 1080p: P-frames of 59-72 KB at 6-5 Mbps, settled at 2.5 Mbps / QP 46
            bridge = new Bridge(link, hd720 ? 1280 : 1920, hd720 ? 720 : 1080, FPS,
                    source == 0 || hd720 ? 0 : 3, this::newSource, this);
            bridge.start();
            setStatus("Waiting for goggles", YELLOW);
            hint.setTextColor(MUTED);
            hint.setText("Open More › DJI Virtual Flight on the goggles.");
            clearMetrics();
            showRunning(true);
        } catch (Exception e) {
            problem("Could not open the goggles: " + e.getMessage());
        }
    }

    private void say(String s) {
        long ms = SystemClock.elapsedRealtime() - CLOCK_START;
        String line = String.format(Locale.US, "[%d.%01d] %s", ms / 1000, (ms % 1000) / 100, s);
        runOnUiThread(() -> {
            lines.addLast(line);
            while (lines.size() > 80) lines.removeFirst();
            logView.setText(String.join("\n", lines));
        });
    }

    // ---------------------------------------------------------------- Bridge.Listener

    @Override public void status(String line) { say(line); }

    @Override public void connected(String goggles) {
        setStatus("Live", GREEN);
        runOnUiThread(() -> hint.setText("Sending to " + goggles + ". Pick the picture and size before starting; "
                + "stop to change them."));
    }

    @Override public void metrics(Bridge.Metrics m) {
        runOnUiThread(() -> {
            vFps.setText(String.format(Locale.US, "%.0f", m.fps));
            vMbps.setText(String.format(Locale.US, "%.1f", m.mbps));
            vStep.setText(m.step + "/" + m.steps);
            vKey.setText(String.valueOf(m.largestKeyKb));
            vP.setText(String.valueOf(m.largestPKb));
            vDropped.setText(String.valueOf(m.dropped));
            vDropped.setTextColor(m.dropped > 0 ? YELLOW : TEXT);
            long big = Math.max(m.largestKeyKb, m.largestPKb);
            float share = Math.min(1f, big / 56f);
            budgetText.setText(big + " / 56 KB  ·  " + m.width + "x" + m.height);
            View track = (View) budgetFill.getParent();
            budgetFill.getLayoutParams().width = Math.round(track.getWidth() * share);
            budgetFill.setBackground(round(share > 0.9f ? RED : share > 0.75f ? YELLOW : GREEN, 50));
            budgetFill.requestLayout();
        });
    }

    @Override public void stopped(String why) {
        say(why);
        runOnUiThread(() -> {
            bridge = null;
            showRunning(false);
            boolean plain = "Stopped.".equals(why);
            setStatus(plain ? "Idle" : "Stopped", plain ? MUTED : RED);
            hint.setTextColor(plain ? MUTED : RED);
            hint.setText(plain ? "Phone → USB-C hub → USB-A to USB-C cable → goggles.\nOpen More › DJI Virtual Flight on the goggles first."
                    : why);
        });
    }

    @Override protected void onDestroy() {
        if (bridge != null) bridge.stop();
        unregisterReceiver(receiver);
        super.onDestroy();
    }
}
