// SPDX-License-Identifier: GPL-3.0-or-later
// Two steps on screen: (1) video source - an analog 5.8 GHz receiver (UVC) if one is plugged in, else the
// phone's camera; (2) goggles - DJI Goggles 2 / Integra on USB (through a hub's USB-A port), Virtual Flight
// handshake, then sending. Refuses more than one DJI 2ca3:0020 device (Goggles 3 shares the id).
// Between them, MR gates (from bangguseok-drone-ar): virtual FPV gates on printed ArUco markers, drawn over the
// picture before it goes to the goggles, with lap times.
// The gear opens the developer panel: picture override (test picture with a millisecond clock, cameras),
// resolution, encoder numbers and the log.
package com.devilcg.goggles2bridge;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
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
import android.widget.ImageView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.devilcg.goggles2bridge.mr.Course;
import com.devilcg.goggles2bridge.mr.CourseDraft;
import com.devilcg.goggles2bridge.mr.CourseLoader;
import com.devilcg.goggles2bridge.mr.MarkerMap;
import com.devilcg.goggles2bridge.mr.MrSession;
import com.devilcg.goggles2bridge.mr.Records;
import com.devilcg.goggles2bridge.mr.TelemetryLink;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

public class MainActivity extends Activity implements Bridge.Listener {
    private static final String ACTION_PERMISSION = "com.devilcg.goggles2bridge.USB_PERMISSION";
    private static final int FPS = 60;
    private static final int REQ_CAMERA_SOURCE = 1;

    // AERORUSH FPV orange on near-black, like the club logo
    private static final int BG = 0xFF0E0E10, CARD = 0xFF18181C, CARD2 = 0xFF24242A, TEXT = 0xFFF4F2EF,
            MUTED = 0xFF8F8C95, ORANGE = 0xFFF08E45, GREEN = 0xFF3DDC97, YELLOW = 0xFFFFD54F, RED = 0xFFFF5C6C;

    /** Picture override in the developer panel. AUTO: receiver if plugged in, else the back camera. */
    private static final int AUTO = 0, TEST = 1, BACK = 2, FRONT = 3;
    private static final String[] PICTURES = {"Auto", "Test", "Back cam", "Front cam"};
    private static final String[] SIZES = {"720p", "1080p"};
    /** Camera field of view for the MR gates (no calibration): Auto = phone 70°, receiver 110°. */
    private static final String[] LENSES = {"Auto", "70°", "100°", "130°"};
    private static final double[] LENS_DEG = {0, 70, 100, 130};

    /** What the source step settled on. */
    private enum Kind { NONE, RECEIVER, USB_CAMERA, BACK_CAMERA, FRONT_CAMERA, TEST_PICTURE }

    private UsbManager usb;
    private SharedPreferences prefs;
    private Bridge bridge;
    private int picture = AUTO;
    private boolean hd720 = true;       // 1280x720 (default): Goggles 2 shows it, and fast motion has no blocks, unlike 1080p
    private Kind kind = Kind.NONE;
    private UsbDevice receiverDevice;
    private boolean startAfterSource;   // the goggles step was pressed first: start once the source is ready

    private Step sourceStep, mrStep, gogglesStep;
    private String mrCourse;            // null: MR gates off
    private int mrLaps;                 // 0: practice, else a race of that many laps
    private static final String[] MODES = {"Practice · free laps", "Race · 3 laps (3-2-1 start)", "Race · 5 laps (3-2-1 start)",
            "Time attack · arcade (every gate adds time)"};
    private static final int[] MODE_LAPS = {0, 3, 5, -1};
    private int lens;
    private MrSession mrSession;
    private TextView clock, hint, logView, logToggle, vFps, vMbps, vStep, vKey, vP, vDropped, budgetText;
    private View budgetFill;
    private LinearLayout devPanel, picturePicker, sizePicker, lensPicker;
    private final TextView[] pictureTabs = new TextView[PICTURES.length], sizeTabs = new TextView[SIZES.length],
            lensTabs = new TextView[LENSES.length];
    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private boolean logOpen;

    /** One clock for the phone screen and the test picture: photograph both to read the delay. */
    static final long CLOCK_START = SystemClock.elapsedRealtime();

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (ACTION_PERMISSION.equals(a)) {
                boolean ok = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && d != null;
                if (TelemetryLink.isRadio(d)) {
                    if (ok) startTelemetry(d);
                    else say("USB permission for the radio was not given: MR gates without its telemetry.");
                } else if (d != null && d.getVendorId() == GogglesLink.VENDOR_ID) {
                    if (ok) begin(d);
                    else { say("USB permission for the goggles was not given."); gogglesStep.set(Step.IDLE, "Goggles", "USB permission not given. Tap to try again."); }
                } else {
                    if (ok) receiverReady(d);
                    else { say("USB permission for the receiver was not given."); sourceStep.set(Step.ERROR, "Video source", "USB permission not given. Tap to try again."); }
                }
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(a) && d != null) {
                MrSession ms = mrSession;
                if (ms != null && ms.telemetry() != null && d.getDeviceName().equals(ms.telemetry().device().getDeviceName())) {
                    ms.stopTelemetry();
                    say("Radio unplugged: MR gates go on with the markers alone.");
                } else if (d.getVendorId() == GogglesLink.VENDOR_ID && bridge != null) {
                    say("Goggles unplugged.");
                    bridge.stop();
                } else if (receiverDevice != null && d.getDeviceName().equals(receiverDevice.getDeviceName())) {
                    say("Receiver unplugged.");
                    receiverDevice = null;
                    if (bridge == null) {
                        kind = Kind.NONE;
                        sourceStep.set(Step.IDLE, "Video source", "Receiver unplugged. Tap to connect.");
                    }
                }
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(a) && TelemetryLink.isRadio(d)) {
                if (mrSession != null) connectRadio();
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(a) && d != null && bridge == null
                    && d.getVendorId() != GogglesLink.VENDOR_ID && UvcSource.find(usb) != null && picture == AUTO) {
                say("USB video device plugged in: " + UvcSource.name(d));
                connectSource();
            }
        }
    };

    // ---------------------------------------------------------------- layout

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        usb = (UsbManager) getSystemService(USB_SERVICE);
        prefs = getSharedPreferences("bridge", MODE_PRIVATE);
        picture = prefs.getInt("picture", AUTO);
        hd720 = prefs.getBoolean("hd720", true);
        mrCourse = prefs.getString("mrCourse", null);
        mrLaps = prefs.getInt("mrLaps", 0);
        lens = prefs.getInt("lens", 0);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(12), dp(20), dp(28));
        col.addView(header());

        sourceStep = new Step("1", "Video source", "Tap to connect the analog receiver (or the phone camera).", v -> connectSource());
        mrStep = new Step("MR", "MR gates", "Off. Tap to pick a course.", v -> mrClick());
        gogglesStep = new Step("2", "Goggles", "Tap to connect. Open More › DJI Virtual Flight on the goggles first.", v -> toggleGoggles());
        col.addView(sourceStep.view, gap(20));
        col.addView(mrStep.view, gap(12));
        col.addView(gogglesStep.view, gap(12));
        showMr();

        hint = label("Phone → USB-C hub → receiver and goggles (goggles with a USB-A to USB-C cable).", 13, MUTED);
        hint.setLineSpacing(dp(3), 1f);
        hint.setPadding(dp(6), 0, dp(6), 0);
        col.addView(hint, gap(16));

        devPanel = new LinearLayout(this);
        devPanel.setOrientation(LinearLayout.VERTICAL);
        devPanel.addView(caps("Developer"), gap(0));
        devPanel.addView(clockCard(), gap(10));
        devPanel.addView(pickers(), gap(12));
        devPanel.addView(statsGrid(), gap(12));
        devPanel.addView(budgetBar(), gap(12));
        devPanel.addView(logCard(), gap(12));
        devPanel.setVisibility(prefs.getBoolean("dev", false) ? View.VISIBLE : View.GONE);
        col.addView(devPanel, gap(24));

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
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver, f);

        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long t) {
                if (devPanel.getVisibility() == View.VISIBLE) {
                    long ms = SystemClock.elapsedRealtime() - CLOCK_START;
                    clock.setText(String.format(Locale.US, "%d.%03d", ms / 1000, ms % 1000));
                }
                Choreographer.getInstance().postFrameCallback(this);
            }
        });
        clearMetrics();
        say("Ready.");
        if (UvcSource.find(usb) != null && picture == AUTO) connectSource();   // receiver already plugged in
    }

    /** One numbered step: a round badge (grey / orange / green / red), a title and a line under it. */
    private final class Step {
        static final int IDLE = 0, BUSY = 1, OK = 2, ERROR = 3;
        final LinearLayout view = new LinearLayout(MainActivity.this);
        final TextView badge, title, line;
        final String number;

        Step(String number, String t, String l, View.OnClickListener click) {
            this.number = number;
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(dp(16), dp(18), dp(18), dp(18));
            view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), round(CARD, 22), null));
            view.setOnClickListener(click);
            badge = label(number, 20, Color.WHITE);
            badge.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            badge.setGravity(Gravity.CENTER);
            view.addView(badge, new LinearLayout.LayoutParams(dp(52), dp(52)));
            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(16), 0, dp(8), 0);
            title = label(t, 19, TEXT);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            texts.addView(title);
            line = label(l, 13, MUTED);
            line.setPadding(0, dp(3), 0, 0);
            texts.addView(line);
            view.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            view.addView(label("›", 28, MUTED));
            set(IDLE, t, l);
        }

        void set(int state, String t, String l) {
            runOnUiThread(() -> {
                int c = state == OK ? GREEN : state == BUSY ? ORANGE : state == ERROR ? RED : CARD2;
                badge.setBackground(round(c, 50));
                badge.setTextColor(state == IDLE ? MUTED : state == OK ? BG : Color.WHITE);
                badge.setText(state == OK ? "✓" : state == ERROR ? "!" : number);
                title.setText(t);
                line.setText(l);
                line.setTextColor(state == ERROR ? RED : MUTED);
            });
        }
    }

    private View header() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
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
        titles.addView(label("AERORUSH FPV  ·  analog → DJI Goggles 2", 13, MUTED));
        row.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView gear = label("⚙", 24, MUTED);
        gear.setGravity(Gravity.CENTER);
        gear.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), round(CARD, 50), null));
        gear.setOnClickListener(v -> {
            boolean open = devPanel.getVisibility() != View.VISIBLE;
            devPanel.setVisibility(open ? View.VISIBLE : View.GONE);
            prefs.edit().putBoolean("dev", open).apply();
        });
        row.addView(gear, new LinearLayout.LayoutParams(dp(46), dp(46)));
        return row;
    }

    private View clockCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(caps("Latency clock"));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        clock = label("0.000", 48, YELLOW);
        clock.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        row.addView(clock);
        TextView unit = label(" s", 20, YELLOW);
        unit.setPadding(0, 0, 0, dp(9));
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
        picturePicker = segmented(PICTURES, pictureTabs, picture, i -> {
            picture = i;
            prefs.edit().putInt("picture", i).apply();
            kind = Kind.NONE;
            sourceStep.set(Step.IDLE, "Video source", "Tap to connect.");
        });
        c.addView(picturePicker, gap(8));
        c.addView(caps("Resolution"), gap(14));
        sizePicker = segmented(SIZES, sizeTabs, hd720 ? 0 : 1, i -> {
            hd720 = i == 0;
            prefs.edit().putBoolean("hd720", hd720).apply();
        });
        c.addView(sizePicker, gap(8));
        c.addView(caps("MR lens (field of view)"), gap(14));
        lensPicker = segmented(LENSES, lensTabs, lens, i -> {
            lens = i;
            prefs.edit().putInt("lens", i).apply();
        });
        c.addView(lensPicker, gap(8));
        return card(c);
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
        TextView v = label("–", 22, TEXT);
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        lp.topMargin = dp(10);
        c.addView(track, lp);
        return card(c);
    }

    private View logCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(caps("Log"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        logToggle = label("Show", 13, ORANGE);
        top.addView(logToggle);
        top.setOnClickListener(v -> {
            logOpen = !logOpen;
            logView.setVisibility(logOpen ? View.VISIBLE : View.GONE);
            logToggle.setText(logOpen ? "Hide" : "Show");
        });
        c.addView(top);
        logView = label("", 11, 0xFFC9C6CF);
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
            tabs[i].setBackground(on ? round(ORANGE, 11) : null);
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

    private void lockPickers(boolean on) {
        float a = on ? 0.45f : 1f;
        picturePicker.setAlpha(a);
        sizePicker.setAlpha(a);
        lensPicker.setAlpha(a);
    }

    private void clearMetrics() {
        for (TextView v : new TextView[]{vFps, vMbps, vStep, vKey, vP, vDropped}) v.setText("–");
        budgetText.setText("–");
        budgetFill.getLayoutParams().width = 0;
        budgetFill.requestLayout();
    }

    private boolean needCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) return false;
        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_SOURCE);
        return true;
    }

    private void askUsb(UsbDevice d) {
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        Intent i = new Intent(ACTION_PERMISSION).setPackage(getPackageName());
        usb.requestPermission(d, PendingIntent.getBroadcast(this, d.getDeviceId(), i, flags));
    }

    // ---------------------------------------------------------------- step 1: video source

    /** Settles the picture source. Receivers are USB video devices: Android asks for the camera permission
     *  before it lets an app open one. */
    private void connectSource() {
        if (bridge != null) return;                      // stop first to change the source
        if (picture == TEST) { sourceReady(Kind.TEST_PICTURE, "Test picture", "Moving bar and the latency clock."); return; }
        if (needCamera()) return;
        if (picture == BACK) { sourceReady(Kind.BACK_CAMERA, "Phone back camera", "Chosen in the developer panel."); return; }
        if (picture == FRONT) { sourceReady(Kind.FRONT_CAMERA, "Phone front camera", "Chosen in the developer panel."); return; }
        UsbDevice r = UvcSource.find(usb);
        if (r != null) {
            receiverDevice = r;
            sourceStep.set(Step.BUSY, "Video source", "Found " + UvcSource.name(r) + ". Allow USB access.");
            if (usb.hasPermission(r)) receiverReady(r);
            else askUsb(r);
            return;
        }
        if (CameraSource.find(this, CameraSource.EXTERNAL) != null) {
            sourceReady(Kind.USB_CAMERA, "USB camera", "Android offers a USB camera; used as the receiver.");
            return;
        }
        sourceReady(Kind.BACK_CAMERA, "Phone camera", "No analog receiver found, so the back camera is used. "
                + "Plug the receiver into the hub and tap again.");
    }

    private void receiverReady(UsbDevice d) {
        receiverDevice = d;
        sourceReady(Kind.RECEIVER, "Analog receiver", UvcSource.name(d) + " ready.");
    }

    private void sourceReady(Kind k, String title, String line) {
        kind = k;
        sourceStep.set(Step.OK, title, line);
        say("Video source: " + title + ". " + line);
        showMr();
        if (startAfterSource) {
            startAfterSource = false;
            toggleGoggles();
        }
    }

    private VideoEncoder.Source newSource() {
        switch (kind) {
            case TEST_PICTURE: return new PatternSource();
            case RECEIVER: return new UvcSource(this, receiverDevice, mrSession);
            case USB_CAMERA: return new CameraSource(this, CameraSource.EXTERNAL, mrSession);
            case FRONT_CAMERA: return new CameraSource(this, CameraSource.FRONT, mrSession);
            default: return new CameraSource(this, CameraSource.BACK, mrSession);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            if (code == REQ_CAMERA_SOURCE) connectSource();
        } else {
            startAfterSource = false;
            sourceStep.set(Step.ERROR, "Video source", "Camera permission is needed for cameras and receivers.");
        }
    }

    // ---------------------------------------------------------------- MR gates

    /** Before sending: pick a course (or off). While sending with MR on: restart the lap. */
    private void mrClick() {
        if (bridge != null) {
            if (mrSession != null) {
                final MrSession ms = mrSession;
                String[] items = {mrLaps > 0 ? "Restart the race" : "Restart the lap",
                        ms.calibrating() ? "Stop the lens calibration" : "Calibrate the lens (ChArUco board)",
                        "Forget this source's lens calibration",
                        "Music: " + (ms.sfx.musicOn ? "on (tap to turn off)" : "off (tap to turn on)"),
                        "Sound effects: " + (ms.sfx.effectsOn ? "on (tap to turn off)" : "off (tap to turn on)"),
                        "Leaderboard of this course",
                        ms.mapping() ? "Finish the marker map now" : "Measure the marker map (walk the room)",
                        ms.mapping() ? "Cancel the marker map" : "Forget the measured marker map",
                        "Race together on Wi-Fi: " + (ms.lobby() != null ? "on (tap to leave)" : "off (tap to join)"),
                        "Pilot name: " + pilotName()};
                new AlertDialog.Builder(this)
                        .setTitle("MR gates")
                        .setItems(items, (d, which) -> {
                            if (which == 0) {
                                ms.restart();
                                say(mrLaps > 0 ? "MR gates: race restarted." : "MR gates: lap restarted.");
                            } else if (which == 1) {
                                if (ms.calibrating()) {
                                    ms.cancelCalibration();
                                    say("Lens calibration stopped.");
                                } else {
                                    ms.startCalibration();
                                    say("Lens calibration: show the printed ChArUco board to the camera from many angles ("
                                            + "15 views). Board: docs/charuco-board.png in the repository.");
                                }
                            } else if (which == 3) {
                                ms.sfx.musicOn = !ms.sfx.musicOn;
                                prefs.edit().putBoolean("mrMusic", ms.sfx.musicOn).apply();
                            } else if (which == 4) {
                                ms.sfx.effectsOn = !ms.sfx.effectsOn;
                                prefs.edit().putBoolean("mrEffects", ms.sfx.effectsOn).apply();
                            } else if (which == 5) {
                                showBoard(mrCourse, ms.game.records());
                            } else if (which == 6) {
                                if (ms.mapping()) {
                                    ms.finishMapping();
                                } else {
                                    ms.startMapping();
                                    say("Marker map: walk the room slowly with the camera so that two or more markers are in "
                                            + "view at a time, until every course marker is joined. Extra markers (any other id "
                                            + "of the 4x4_50 set, same size) join the map too.");
                                }
                            } else if (which == 8) {
                                if (ms.lobby() != null) { leaveMulti(ms); say("Left the Wi-Fi race."); }
                                else joinMulti(ms);
                            } else if (which == 9) {
                                askPilotName(ms);
                            } else if (which == 7) {
                                if (ms.mapping()) {
                                    ms.cancelMapping();
                                    say("Marker map cancelled.");
                                } else {
                                    prefs.edit().remove("map_" + mrCourse).apply();
                                    ms.game.course().usePlan();
                                    say("Measured marker map forgotten: the course plan is used again.");
                                    showMr();
                                }
                            } else {
                                prefs.edit().remove(calibKey()).apply();
                                say("Lens calibration forgotten for this source: stop and start sending to use the field of view.");
                                showMr();
                            }
                        })
                        .show();
            } else {
                say("Stop sending first to turn the MR gates on.");
            }
            return;
        }
        List<String> names;
        List<String> labels = new ArrayList<>();
        try {
            names = CourseLoader.names(this);
            labels.add("Off");
            for (String n : names) labels.add((CourseLoader.isMine(n) ? "★ " : "") + courseLine(CourseLoader.load(this, n)));
        } catch (Exception e) {
            say("Could not read the courses: " + e.getMessage());
            return;
        }
        final List<Runnable> extras = new ArrayList<>();
        labels.add("＋ New course (editor)");
        extras.add(this::newCourse);
        if (mrCourse != null) {
            final String cur = mrCourse;
            labels.add("✎ Edit " + cur + (CourseLoader.isMine(cur) ? "" : " (as a copy)"));
            extras.add(() -> editCourse(cur));
            labels.add("Leaderboard: " + cur);
            extras.add(() -> showBoard(cur, records(cur)));
        }
        labels.add("📡 Send a course to phones nearby (Wi-Fi)");
        extras.add(this::sendCourse);
        labels.add("📥 Receive courses (Wi-Fi)");
        extras.add(this::receiveCourses);
        final List<String> courseNames = names;
        new AlertDialog.Builder(this)
                .setTitle("MR gates: course")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    int extra = which - courseNames.size() - 1;
                    if (extra >= 0) { extras.get(extra).run(); return; }
                    if (which == 0) {
                        mrCourse = null;
                    } else if (!MrSession.loadOpenCv()) {
                        say("OpenCV is not available on this phone's CPU: MR gates stay off.");
                        mrCourse = null;
                    } else {
                        mrCourse = courseNames.get(which - 1);
                    }
                    prefs.edit().putString("mrCourse", mrCourse).apply();
                    showMr();
                    if (mrCourse != null) pickMode();
                })
                .show();
    }

    // ---------------------------------------------------------------- course sharing (Wi-Fi)

    /** Picks one of the pilot's own courses and sends it round for 30 s to every phone on this Wi-Fi that listens. */
    private void sendCourse() {
        final List<String> mine = CourseLoader.mine(this);
        if (mine.isEmpty()) { say("No course of your own yet: make one with ＋ New course, then share it."); return; }
        List<String> labels = new ArrayList<>();
        for (String n : mine) {
            try { labels.add(CourseLoader.load(this, n).title + "  (" + n + ")"); } catch (Exception e) { labels.add(n); }
        }
        new AlertDialog.Builder(this)
                .setTitle("Send which course?")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    String name = mine.get(which);
                    try {
                        String json = new String(java.nio.file.Files.readAllBytes(new java.io.File(new java.io.File(getFilesDir(),
                                "courses"), name + ".json").toPath()), java.nio.charset.StandardCharsets.UTF_8);
                        Course c = CourseLoader.parse(name, json);
                        final com.devilcg.goggles2bridge.mr.CourseShare share = new com.devilcg.goggles2bridge.mr.CourseShare();
                        final AlertDialog[] dlg = new AlertDialog[1];
                        boolean ok = share.send(com.devilcg.goggles2bridge.mr.CourseShare.packets(name, c.title, pilotName(), json), 30,
                                () -> runOnUiThread(() -> { if (dlg[0] != null && dlg[0].isShowing()) dlg[0].dismiss(); }));
                        if (!ok) { say("Could not open the network to send the course."); return; }
                        dlg[0] = new AlertDialog.Builder(this)
                                .setTitle("Sending " + c.title)
                                .setMessage("For 30 s to every phone on this Wi-Fi (or hotspot) with 📥 Receive courses open.")
                                .setNegativeButton("Stop", (x, y) -> share.stop())
                                .setCancelable(false)
                                .show();
                    } catch (Exception e) {
                        say("Could not read " + name + ": " + e.getMessage());
                    }
                })
                .show();
    }

    /** Listens for courses sent from phones nearby; each one heard can be saved (same name, so Wi-Fi races match). */
    private void receiveCourses() {
        holdMulticast();
        final com.devilcg.goggles2bridge.mr.CourseShare share = new com.devilcg.goggles2bridge.mr.CourseShare();
        final TextView msg = new TextView(this);
        msg.setPadding(dp(20), dp(12), dp(20), dp(8));
        msg.setText("Waiting… On the other phone: MR gates → 📡 Send a course. Both phones on the same Wi-Fi (or hotspot).");
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Receive courses")
                .setView(msg)
                .setNegativeButton("Done", (x, y) -> share.stop())
                .setOnDismissListener(x -> { share.stop(); if (mrSession == null || mrSession.lobby() == null) releaseMulticast(); })
                .show();
        boolean ok = share.receive(o -> runOnUiThread(() -> offerCourse(o, msg)));
        if (!ok) { dlg.dismiss(); say("Could not listen on the network (port " + com.devilcg.goggles2bridge.mr.CourseShare.PORT + ")."); }
    }

    private void offerCourse(com.devilcg.goggles2bridge.mr.CourseShare.Offer o, TextView msg) {
        final Course c;
        try {
            c = CourseLoader.parse(o.name, o.json);
        } catch (Exception e) {
            say("A course from " + o.from + " could not be read: " + e.getMessage());
            return;
        }
        String name = CourseLoader.isMine(o.name) ? o.name : CourseDraft.slug(o.title);
        boolean have = CourseLoader.mine(this).contains(name);
        String same = null;
        if (have) {
            try {
                same = new String(java.nio.file.Files.readAllBytes(new java.io.File(new java.io.File(getFilesDir(), "courses"),
                        name + ".json").toPath()), java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception ignored) { }
        }
        if (o.json.equals(same)) {
            msg.append("\n✓ " + c.title + " from " + o.from + ": you have it already.");
            return;
        }
        final String target = name;
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(c.title)
                .setMessage(String.format(Locale.US, "From %s: %d gates, %d markers. %s", o.from, c.gates().size(),
                        c.markerList().size(), have ? "You have a different course with this name." : "Save it?"))
                .setPositiveButton(have ? "Replace mine" : "Save", (x, y) -> storeCourse(target, o.json, c.title, msg))
                .setNegativeButton("Skip", null);
        if (have) b.setNeutralButton("Save as a copy", (x, y) -> storeCourse(uniqueName(target), o.json, c.title, msg));
        b.show();
    }

    private void storeCourse(String name, String json, String title, TextView msg) {
        try {
            // keep the file's own name in step with where it is saved
            String j = json.replaceFirst("\"name\"\\s*:\\s*\"[^\"]*\"", "\"name\": \"" + name + "\"");
            CourseLoader.save(this, name, j);
            msg.append("\n★ Saved " + title + " (" + name + ").");
            say("Course received and saved: " + title + " (" + name + ").");
        } catch (Exception e) {
            say("Could not save the course: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- course editor

    private void newCourse() {
        editDraft(CourseDraft.blank(null, "My course"), null);
    }

    /** Edits a course: the pilot's own in place, a built-in one as a copy. With a measured marker map the markers sit
     *  where they were measured, so the gates can be placed around the room as it really is. */
    private void editCourse(String name) {
        try {
            Course c = CourseLoader.load(this, name);
            java.util.Map<Integer, double[][]> measured = MarkerMap.load(prefs.getString("map_" + name, null));
            CourseDraft d = CourseDraft.of(c, measured);
            if (!CourseLoader.isMine(name)) { d.name = null; d.title = c.title + " (my copy)"; }
            editDraft(d, name);
            if (!measured.isEmpty()) say("Editor: the markers are where the marker map measured them.");
        } catch (Exception e) {
            say("Could not open " + name + ": " + e.getMessage());
        }
    }

    private void editDraft(CourseDraft d, String from) {
        final android.app.Dialog dlg = new android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(0xFF0C0E14);
        final TextView info = new TextView(this);
        info.setTextColor(0xFFE6E8EE);
        info.setTextSize(13);
        info.setPadding(dp(12), dp(8), dp(12), dp(6));
        final com.devilcg.goggles2bridge.mr.CourseEditorView ed = new com.devilcg.goggles2bridge.mr.CourseEditorView(this, d);
        col.addView(info);
        col.addView(ed, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        final Runnable[] refresh = new Runnable[1];
        LinearLayout row1 = toolRow(col), row2 = toolRow(col);
        final Button type = tool(row1, "Type: " + CourseDraft.TYPE_LABELS[0], v -> {
            int i = java.util.Arrays.asList(CourseDraft.TYPES).indexOf(ed.selGate >= 0 ? d.gates.get(ed.selGate).type : ed.addType);
            String t = CourseDraft.TYPES[(i + 1) % CourseDraft.TYPES.length];
            ed.addType = t;
            if (ed.selGate >= 0) d.gates.get(ed.selGate).type = t;
            refresh[0].run();
        });
        final Button add = tool(row1, "＋ Gate", v -> { ed.adding = !ed.adding; refresh[0].run(); });
        tool(row1, "＋ Marker", v -> {
            CourseDraft.M m = d.addMarker(0, 0);
            if (m == null) { say("All 50 marker ids are used."); return; }
            ed.selMarker = d.markers.indexOf(m);
            ed.selGate = -1;
            refresh[0].run();
        });
        tool(row1, "↺ 15°", v -> turn(d, ed, 15, refresh[0]));
        tool(row1, "↻ 15°", v -> turn(d, ed, -15, refresh[0]));
        tool(row1, "Higher", v -> lift(d, ed, 0.05, refresh[0]));
        tool(row1, "Lower", v -> lift(d, ed, -0.05, refresh[0]));
        tool(row1, "Delete", v -> {
            if (ed.selGate >= 0 && d.gates.size() > 1) { d.gates.remove(ed.selGate); ed.selGate = -1; }
            else if (ed.selMarker >= 0 && d.markers.size() > 1) { d.markers.remove(ed.selMarker); ed.selMarker = -1; }
            refresh[0].run();
        });
        tool(row2, "◀ Earlier", v -> reorder(d, ed, -1, refresh[0]));
        tool(row2, "Later ▶", v -> reorder(d, ed, 1, refresh[0]));
        tool(row2, "Face along", v -> { d.faceAlongCourse(); refresh[0].run(); });
        tool(row2, "Fit view", v -> ed.fit());
        tool(row2, "Save", v -> saveDraft(d, from, dlg));
        if (CourseLoader.isMine(from)) tool(row2, "Delete course", v -> new AlertDialog.Builder(this)
                .setTitle("Delete " + d.title + "?")
                .setMessage("The course file, its leaderboard and its marker map are deleted. This cannot be undone.")
                .setPositiveButton("Delete", (x, y) -> {
                    CourseLoader.delete(this, from);
                    prefs.edit().remove("records_" + from).remove("map_" + from).apply();
                    if (from.equals(mrCourse)) { mrCourse = null; prefs.edit().remove("mrCourse").apply(); }
                    dlg.dismiss();
                    showMr();
                    say("Course " + d.title + " deleted.");
                })
                .setNegativeButton("Cancel", null).show());
        tool(row2, "Close", v -> new AlertDialog.Builder(this)
                .setMessage("Close the editor? Changes not saved are lost.")
                .setPositiveButton("Close", (x, y) -> dlg.dismiss())
                .setNegativeButton("Keep editing", null).show());
        refresh[0] = () -> {
            ed.invalidate();
            String t = ed.selGate >= 0 ? d.gates.get(ed.selGate).type : ed.addType;
            type.setText("Type: " + CourseDraft.TYPE_LABELS[java.util.Arrays.asList(CourseDraft.TYPES).indexOf(t)]);
            add.setText(ed.adding ? "＋ Gate: tap floor" : "＋ Gate");
            StringBuilder b = new StringBuilder(d.title).append("  ·  ").append(d.gates.size()).append(" gates, ")
                    .append(d.markers.size()).append(" markers\n");
            if (ed.selGate >= 0) {
                CourseDraft.G g = d.gates.get(ed.selGate);
                b.append(String.format(Locale.US, "%s %s  x %.2f  y %.2f m  ·  facing %.0f°  ·  height %.2f m",
                        ed.selGate == 0 ? "Start/finish" : "Gate " + ed.selGate, CourseDraft.TYPE_LABELS[java.util.Arrays.asList(
                        CourseDraft.TYPES).indexOf(g.type)], g.x, g.y, g.yaw, g.height()));
            } else if (ed.selMarker >= 0) {
                CourseDraft.M m = d.markers.get(ed.selMarker);
                b.append(String.format(Locale.US, "Marker %d (%s, %.0f cm)  x %.2f  y %.2f m  ·  turned %.0f°", m.id,
                        m.wall ? "wall" : "floor", m.size * 100, m.x, m.y, m.yaw));
            } else {
                b.append("Tap a gate or marker to select, drag it to move. ＋ Gate, then tap the floor: it goes after the "
                        + "selected gate. S = start / finish, arrows = direction of flight.");
            }
            for (String pr : d.problems()) b.append("\n⚠ ").append(pr);
            info.setText(b);
        };
        ed.setListener(() -> refresh[0].run());
        refresh[0].run();
        dlg.setContentView(col);
        dlg.show();
    }

    private LinearLayout toolRow(LinearLayout parent) {
        android.widget.HorizontalScrollView sc = new android.widget.HorizontalScrollView(this);
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(6), dp(4), dp(6), dp(4));
        sc.addView(row);
        parent.addView(sc);
        return row;
    }

    private Button tool(LinearLayout row, String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setOnClickListener(l);
        row.addView(b);
        return b;
    }

    private static void turn(CourseDraft d, com.devilcg.goggles2bridge.mr.CourseEditorView ed, double deg, Runnable r) {
        if (ed.selGate >= 0) { CourseDraft.G g = d.gates.get(ed.selGate); g.yaw = norm180(g.yaw + deg); }
        else if (ed.selMarker >= 0) { CourseDraft.M m = d.markers.get(ed.selMarker); m.yaw = norm180(m.yaw + deg); }
        r.run();
    }

    private static double norm180(double a) { a = ((a % 360) + 540) % 360 - 180; return a == -180 ? 180 : a; }

    private static void lift(CourseDraft d, com.devilcg.goggles2bridge.mr.CourseEditorView ed, double dz, Runnable r) {
        if (ed.selGate < 0) return;
        CourseDraft.G g = d.gates.get(ed.selGate);
        g.zc = Math.max(0.1, Math.min(2.5, Math.round((g.height() + dz) * 100) / 100.0));
        r.run();
    }

    private static void reorder(CourseDraft d, com.devilcg.goggles2bridge.mr.CourseEditorView ed, int step, Runnable r) {
        int i = ed.selGate, j = i + step;
        if (i < 0 || j < 0 || j >= d.gates.size()) return;
        java.util.Collections.swap(d.gates, i, j);
        ed.selGate = j;
        r.run();
    }

    private void saveDraft(CourseDraft d, String from, android.app.Dialog dlg) {
        List<String> pr = d.problems();
        if (!pr.isEmpty()) { say("Not saved: " + pr.get(0)); return; }
        final android.widget.EditText title = new android.widget.EditText(this);
        title.setText(d.title);
        title.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("Save the course")
                .setView(title)
                .setPositiveButton("Save", (x, y) -> {
                    d.title = title.getText().toString().trim().isEmpty() ? "My course" : title.getText().toString().trim();
                    if (d.name == null || !CourseLoader.isMine(d.name)) d.name = uniqueName(CourseDraft.slug(d.title));
                    try {
                        CourseLoader.save(this, d.name, d.toJson());
                        String map = from == null ? null : prefs.getString("map_" + from, null);
                        if (map != null && !d.name.equals(from)) prefs.edit().putString("map_" + d.name, map).apply();
                        mrCourse = d.name;
                        prefs.edit().putString("mrCourse", mrCourse).apply();
                        dlg.dismiss();
                        showMr();
                        say("Course saved: " + d.title + " (" + d.name + "). It is the MR course now.");
                    } catch (Exception e) {
                        say("Could not save the course: " + e.getMessage());
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String uniqueName(String base) {
        List<String> mine = CourseLoader.mine(this);
        if (!mine.contains(base)) return base;
        for (int i = 2; ; i++) if (!mine.contains(base + "_" + i)) return base + "_" + i;
    }

    private void pickMode() {
        new AlertDialog.Builder(this)
                .setTitle("MR gates: mode")
                .setItems(MODES, (d, which) -> {
                    mrLaps = MODE_LAPS[which];
                    prefs.edit().putInt("mrLaps", mrLaps).apply();
                    showMr();
                })
                .show();
    }

    private static String courseLine(Course c) {
        double size = c.markerList().isEmpty() ? 0 : c.markerList().get(0).size;
        return String.format(Locale.US, "%s  ·  %s  ·  %d marker%s %.0f cm", c.title, c.level,
                c.markerList().size(), c.markerList().size() == 1 ? "" : "s", size * 100);
    }

    // ---------------------------------------------------------------- radio telemetry (MR gates)

    /** An EdgeTX radio on USB (Serial VCP, Telemetry Mirror) gives the drone's attitude: the gates turn with the drone
     *  even without markers in view. Optional: without it the markers alone steer the gates. */
    private void connectRadio() {
        if (mrSession == null) return;
        UsbDevice r = TelemetryLink.find(usb);
        if (r == null) return;
        if (usb.hasPermission(r)) startTelemetry(r);
        else askUsb(r);
    }

    private void startTelemetry(UsbDevice d) {
        MrSession ms = mrSession;
        if (ms == null) return;
        TelemetryLink l = new TelemetryLink(usb, d, ms.crsf);
        if (ms.startTelemetry(l)) say("Radio telemetry: " + l.name() + ". The gates follow the drone's attitude once it matches the markers.");
        else say("Could not open the radio's USB serial port (" + l.name() + ").");
    }

    // ---------------------------------------------------------------- racing together (Wi-Fi)

    private android.net.wifi.WifiManager.MulticastLock multicast;

    private String pilotName() {
        String n = prefs.getString("pilotName", null);
        if (n == null) {
            n = "Pilot " + (10 + new java.util.Random().nextInt(90));
            prefs.edit().putString("pilotName", n).apply();
        }
        return n;
    }

    private int pilotId() {
        int id = prefs.getInt("pilotId", 0);
        if (id == 0) {
            id = 1 + new java.util.Random().nextInt(Integer.MAX_VALUE - 1);
            prefs.edit().putInt("pilotId", id).apply();
        }
        return id;
    }

    /** Joins the other pilots on this Wi-Fi (same course and mode): their drones in view, standings, a shared start. */
    private void joinMulti(MrSession ms) {
        holdMulticast();
        if (ms.startMulti(pilotId(), pilotName())) {
            prefs.edit().putBoolean("mrMulti", true).apply();
            say("Racing together as " + pilotName() + ": phones on the same Wi-Fi (or one phone's hotspot) with the same course and "
                    + "mode see each other. Races start together once everyone holds at the start.");
        } else {
            say("Could not open the network for racing together (port " + com.devilcg.goggles2bridge.mr.NetLink.PORT + ").");
        }
    }

    /** Some phones drop broadcasts while the screen's Wi-Fi saves power: hold them while listening. */
    private void holdMulticast() {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm != null && multicast == null) {
                multicast = wm.createMulticastLock("mr-race");
                multicast.setReferenceCounted(false);
                multicast.acquire();
            }
        } catch (RuntimeException ignored) {
            // broadcasts may still get through
        }
    }

    private void leaveMulti(MrSession ms) {
        ms.stopMulti();
        prefs.edit().putBoolean("mrMulti", false).apply();
        releaseMulticast();
    }

    private void releaseMulticast() {
        if (multicast != null) {
            try { multicast.release(); } catch (RuntimeException ignored) { }
            multicast = null;
        }
    }

    private void askPilotName(MrSession ms) {
        final android.widget.EditText e = new android.widget.EditText(this);
        e.setText(pilotName());
        e.setSelectAllOnFocus(true);
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(12)});
        new AlertDialog.Builder(this)
                .setTitle("Pilot name")
                .setView(e)
                .setPositiveButton("OK", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    prefs.edit().putString("pilotName", n).apply();
                    if (ms.lobby() != null) { ms.stopMulti(); ms.startMulti(pilotId(), n); }
                    say("Pilot name: " + n);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------------------------------------------------------------- leaderboard (MR gates)

    /** The course's leaderboard and ghost from the preferences; saved again whenever they change. */
    private Records records(String course) {
        final String key = "records_" + course;
        final Records r = Records.load(prefs.getString(key, null));
        r.onChange(() -> prefs.edit().putString(key, r.save()).apply());
        return r;
    }

    private void showBoard(String course, Records r) {
        StringBuilder b = new StringBuilder();
        java.text.DateFormat df = java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT);
        b.append("Best laps\n");
        List<Records.Entry> laps = r.laps();
        if (laps.isEmpty()) b.append("  none yet\n");
        for (int i = 0; i < laps.size(); i++)
            b.append(String.format(Locale.US, "  %2d.  %7.2f s   %s\n", i + 1, laps.get(i).time, df.format(new java.util.Date(laps.get(i).when))));
        for (int n : r.raceLapCounts()) {
            b.append("\nRaces of ").append(n).append(" laps\n");
            List<Records.Entry> l = r.races(n);
            for (int i = 0; i < l.size(); i++)
                b.append(String.format(Locale.US, "  %2d.  %7.2f s   %s\n", i + 1, l.get(i).time, df.format(new java.util.Date(l.get(i).when))));
        }
        List<Records.Entry> sc = r.scores();
        if (!sc.isEmpty()) b.append("\nTime attack\n");
        for (int i = 0; i < sc.size(); i++)
            b.append(String.format(Locale.US, "  %2d.  %,7d pts   %s\n", i + 1, (int) sc.get(i).time, df.format(new java.util.Date(sc.get(i).when))));
        if (!Double.isNaN(r.ghostTime())) b.append(String.format(Locale.US, "\nGhost: the %.2f s lap", r.ghostTime()));
        new AlertDialog.Builder(this)
                .setTitle("Leaderboard · " + course)
                .setMessage(b.toString())
                .setPositiveButton("OK", null)
                .setNeutralButton("Clear", (d, w) -> new AlertDialog.Builder(this)
                        .setTitle("Clear the leaderboard?")
                        .setMessage("Every lap and race time of " + course + " and its ghost are deleted. This cannot be undone.")
                        .setPositiveButton("Clear", (d2, w2) -> {
                            r.clear();
                            prefs.edit().remove("records_" + course).apply();
                            say("Leaderboard of " + course + " cleared.");
                        })
                        .setNegativeButton("Cancel", null)
                        .show())
                .show();
    }

    /** Saved lens calibration per video source (receiver, USB camera, phone cameras). */
    private String calibKey() { return "calib_" + kind.name(); }

    private void showMr() {
        if (mrCourse == null) {
            mrStep.set(Step.IDLE, "MR gates", "Off. Tap to pick a course: virtual gates on printed markers.");
            return;
        }
        String line;
        try {
            Course c = CourseLoader.load(this, mrCourse);
            line = courseLine(c) + (c.note.isEmpty() ? "" : "\n" + c.note);
        } catch (Exception e) {
            line = mrCourse;
        }
        boolean calibrated = prefs.getString(calibKey(), null) != null;
        int mapped = MarkerMap.load(prefs.getString("map_" + mrCourse, null)).size();
        line = (mrLaps > 0 ? "Race · " + mrLaps + " laps" : mrLaps < 0 ? "Time attack" : "Practice") + " · lens " + (calibrated ? "calibrated" : LENSES[lens].equals("Auto")
                ? "auto" : LENSES[lens]) + " · " + line;
        line = (mapped > 0 ? "Measured map · " + mapped + " markers · " : "") + line;
        if (bridge != null && mrSession != null) line = "Live · tap: restart, lens, marker map, sound, Wi-Fi race, leaderboard\n" + line;
        else if (kind == Kind.TEST_PICTURE) line += "\nNot drawn on the test picture: use a camera or the receiver.";
        mrStep.set(Step.OK, "MR gates · on", line);
    }

    // ---------------------------------------------------------------- step 2: goggles

    private void toggleGoggles() {
        if (bridge != null) {
            bridge.stop();
            return;
        }
        if (kind == Kind.NONE) {                         // source first, then come back here
            startAfterSource = true;
            connectSource();
            return;
        }
        List<UsbDevice> found = GogglesLink.djiDevices(usb);
        if (found.isEmpty()) {
            problem("No goggles on USB. Goggles on? Data cable? Use a USB-A port of the hub "
                    + "(with a USB-C to USB-C cable the goggles can become the host and the phone sees nothing).");
            return;
        }
        if (found.size() > 1) {
            problem(found.size() + " DJI devices with USB id 2ca3:0020 are connected. Goggles 3 uses the same id, "
                    + "so the app does not guess. Unplug the other one.");
            return;
        }
        UsbDevice d = found.get(0);
        if (GogglesLink.controlInterface(d) == null) {
            problem("This DJI device has no Virtual Flight interface (MI_04).");
            return;
        }
        gogglesStep.set(Step.BUSY, "Goggles", "Allow USB access…");
        if (usb.hasPermission(d)) begin(d);
        else askUsb(d);
    }

    private void problem(String s) {
        say(s);
        gogglesStep.set(Step.ERROR, "Goggles", s);
    }

    private void begin(UsbDevice d) {
        try {
            GogglesLink link = new GogglesLink(usb, d);
            say("Opened " + d.getDeviceName() + " (interface 4).");
            boolean phoneCam = kind == Kind.BACK_CAMERA || kind == Kind.FRONT_CAMERA;
            mrSession = null;
            if (mrCourse != null && kind != Kind.TEST_PICTURE && MrSession.loadOpenCv()) {
                try {
                    Course course = CourseLoader.load(this, mrCourse);
                    java.util.Map<Integer, double[][]> measured = MarkerMap.load(prefs.getString("map_" + mrCourse, null));
                    if (!measured.isEmpty()) course.useMeasured(measured);
                    mrSession = new MrSession(course, LENS_DEG[lens], mrLaps,
                            prefs.getString(calibKey(), null), records(mrCourse));
                    final String mapKey = "map_" + mrCourse;
                    mrSession.setMapListener(r -> runOnUiThread(() -> {
                        if (r == null) {
                            say("Marker map: nothing measured (no course marker was joined). The plan stays.");
                        } else {
                            prefs.edit().putString(mapKey, MarkerMap.save(r.corners)).apply();
                            StringBuilder b = new StringBuilder();
                            for (java.util.Map.Entry<Integer, Double> e : r.offPlan.entrySet())
                                b.append(String.format(Locale.US, " #%d %.0f cm", e.getKey(), e.getValue() * 100));
                            say(String.format(Locale.US, "Marker map saved: %d markers (%d extra). Off the plan:%s. "
                                    + "The gates now sit on the measured markers.", r.corners.size(),
                                    r.corners.size() - r.offPlan.size(), b));
                        }
                        showMr();
                    }));
                    mrSession.sfx.musicOn = prefs.getBoolean("mrMusic", true);
                    mrSession.sfx.effectsOn = prefs.getBoolean("mrEffects", true);
                    if (prefs.getBoolean("mrMulti", false)) joinMulti(mrSession);
                    final String key = calibKey();
                    mrSession.setCalibrationListener(json -> runOnUiThread(() -> {
                        if (json != null) {
                            prefs.edit().putString(key, json).apply();
                            say("Lens calibrated and saved for this source: " + json);
                        } else {
                            say("Lens calibration failed: try again with more angles and the whole board in view.");
                        }
                        showMr();
                    }));
                    say("MR gates on: " + mrCourse + (mrLaps > 0 ? ", race of " + mrLaps + " laps." : ", practice."));
                    connectRadio();
                } catch (Exception e) {
                    say("MR gates off: could not read course " + mrCourse + " (" + e.getMessage() + ").");
                }
            }
            // Fold4 cameras at 1080p: P-frames of 59-72 KB at 6-5 Mbps, settled at 2.5 Mbps / QP 46
            bridge = new Bridge(link, hd720 ? 1280 : 1920, hd720 ? 720 : 1080, FPS,
                    phoneCam && !hd720 ? 3 : 0, this::newSource, this);
            bridge.start();
            gogglesStep.set(Step.BUSY, "Goggles", "Waiting for Virtual Flight on the goggles…");
            clearMetrics();
            lockPickers(true);
            showMr();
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

    @Override public void status(String line) {
        say(line);
        if (line.contains("trying the picture again"))
            sourceStep.set(Step.BUSY, "Video source", "Picture paused; trying again…");
        if (line.startsWith("Encoder step"))
            runOnUiThread(() -> sourceStep.set(Step.OK, sourceStep.title.getText().toString(), "Sending."));
    }

    @Override public void connected(String goggles) {
        gogglesStep.set(Step.OK, "Live · " + goggles, "Sending. Tap to stop.");
    }

    @Override public void metrics(Bridge.Metrics m) {
        gogglesStep.set(Step.OK, "Live", String.format(Locale.US, "%.0f fps · %.1f Mbps · %dx%d · tap to stop",
                m.fps, m.mbps, m.width, m.height));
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
            if (mrSession != null) mrSession.release();
            releaseMulticast();
            mrSession = null;
            lockPickers(false);
            showMr();
            if ("Stopped.".equals(why)) gogglesStep.set(Step.IDLE, "Goggles", "Stopped. Tap to connect again.");
            else gogglesStep.set(Step.ERROR, "Goggles", why);
        });
    }

    @Override protected void onDestroy() {
        if (bridge != null) bridge.stop();
        unregisterReceiver(receiver);
        super.onDestroy();
    }
}
