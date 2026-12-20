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
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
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
import com.devilcg.goggles2bridge.mr.Vtx;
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
    private static final int REQ_SCREEN = 2;

    // AERORUSH FPV orange on near-black, like the club logo
    private static final int BG = 0xFF0E0E10, CARD = 0xFF18181C, CARD2 = 0xFF24242A, TEXT = 0xFFF4F2EF,
            MUTED = 0xFF8F8C95, ORANGE = 0xFFF08E45, GREEN = 0xFF3DDC97, YELLOW = 0xFFFFD54F, RED = 0xFFFF5C6C;

    /** Picture override in the developer panel. AUTO: receiver if plugged in, else the back camera. */
    private static final int AUTO = 0, TEST = 1, BACK = 2, FRONT = 3, SCREEN = 4;
    private static final String[] PICTURES = {"Auto", "Test", "Rear", "Front", "Screen"};
    private static final String[] SIZES = {"720p", "1080p", "540p test", "480p test"};
    /** Sent picture sizes, same order as SIZES. 540p and 480p: smaller frames encode and decode faster, but whether
     *  Goggles 2 shows them is not known yet; if the goggles stay black, go back to 720p. */
    private static final int[][] SIZE_WH = {{1280, 720}, {1920, 1080}, {960, 540}, {848, 480}};
    /** Camera field of view for the MR gates (no calibration): Auto = phone 70°, receiver 110°. */
    private static final String[] LENSES = {"Auto", "70°", "100°", "130°"};
    /** Receiver video format, same order as UvcSource.FORMAT_*: auto, YUY2 (uncompressed) or MJPEG. */
    private static final String[] FORMATS = {"Auto", "YUY2", "MJPEG"};
    /** App language, same order as T.choice: the phone's, English, Korean. */
    private static final String[] LANGUAGES = {"Phone", "English", "한국어"};
    private static final double[] LENS_DEG = {0, 70, 100, 130};

    /** What the source step settled on. */
    private enum Kind { NONE, RECEIVER, USB_CAMERA, BACK_CAMERA, FRONT_CAMERA, TEST_PICTURE, SCREEN }

    private UsbManager usb;
    private SharedPreferences prefs;
    private Bridge bridge;
    private int picture = AUTO;
    private int size;                   // 0 = 1280x720 (default): Goggles 2 shows it, and fast motion has no blocks, unlike 1080p
    private Kind kind = Kind.NONE;
    private UsbDevice receiverDevice;
    private boolean startAfterSource;   // the goggles step was pressed first: start once the source is ready

    private Step sourceStep, gogglesStep;
    private MrScreen mrScreen;
    private VideoCard videoCard;
    private volatile UvcSource activeUvc;     // the receiver source now running, for the phone preview (null: none)
    private FrameLayout previewBox;           // the live phone preview at the top (gone until a receiver is streaming)
    private SurfaceView previewView;
    private Surface previewSurface;           // the preview's surface once the view is ready
    private int previewW, previewH;
    private TextView previewRec, previewLook; // overlay controls on the small preview
    private FrameLayout fsOverlay;            // landscape fullscreen preview, over the whole screen
    private SurfaceView fsView;
    private Surface fsSurface;
    private int fsW, fsH;
    private boolean fullscreenOpen;
    private TextView fsRec, fsLook;
    private volatile Dvr dvr;
    private android.media.projection.MediaProjection screenProjection;   // held across encoder restarts (one grant)

    Dvr dvr() { return dvr; }
    private String mrCourse;            // null: MR gates off
    private int mrLaps;                 // 0: practice, else a race of that many laps
    private int lens, receiverFormat;
    private MrSession mrSession;
    private TextView clock, hint, logView, logToggle, vFps, vMbps, vStep, vKey, vP, vDropped, budgetText;
    private View budgetFill;
    private LinearLayout devPanel, picturePicker, sizePicker, lensPicker, formatPicker, languagePicker;
    private final TextView[] pictureTabs = new TextView[PICTURES.length], sizeTabs = new TextView[SIZES.length],
            lensTabs = new TextView[LENSES.length], formatTabs = new TextView[FORMATS.length],
            languageTabs = new TextView[LANGUAGES.length];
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
                    else { say("USB permission for the goggles was not given."); gogglesStep.set(Step.IDLE, T.s("Goggles", "고글"), T.s("USB permission not given. Tap to try again.", "USB 권한이 없어요. 탭해서 다시 시도하세요.")); }
                } else {
                    if (ok) receiverReady(d);
                    else { say("USB permission for the receiver was not given."); sourceStep.set(Step.ERROR, T.s("Video source", "영상 소스"), T.s("USB permission not given. Tap to try again.", "USB 권한이 없어요. 탭해서 다시 시도하세요.")); }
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
                        sourceStep.set(Step.IDLE, T.s("Video source", "영상 소스"), T.s("Receiver unplugged. Tap to connect.", "수신기가 빠졌어요. 탭해서 연결하세요."));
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
        Crash.install(this);   // capture any uncaught (incl. worker-thread) exception to crash.log
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        usb = (UsbManager) getSystemService(USB_SERVICE);
        prefs = getSharedPreferences("bridge", MODE_PRIVATE);
        T.choice = Math.max(0, Math.min(LANGUAGES.length - 1, prefs.getInt("language", 0)));
        picture = prefs.getInt("picture", AUTO);
        size = prefs.getInt("size", prefs.getBoolean("hd720", true) ? 0 : 1);
        if (size < 0 || size >= SIZES.length) size = 0;
        receiverFormat = prefs.getInt("receiverFormat", UvcSource.FORMAT_AUTO);
        if (receiverFormat < 0 || receiverFormat >= FORMATS.length) receiverFormat = UvcSource.FORMAT_AUTO;
        mrCourse = prefs.getString("mrCourse", null);
        mrLaps = prefs.getInt("mrLaps", 0);
        lens = prefs.getInt("lens", 0);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(12), dp(20), dp(28));
        col.addView(header());

        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(-1, dp(200));
        pvLp.topMargin = dp(12);
        col.addView(buildPreview(), pvLp);

        sourceStep = new Step("1", T.s("Video source", "영상 소스"), T.s("Tap to connect the analog receiver (or the phone camera).", "탭해서 아날로그 수신기(또는 폰 카메라)를 연결하세요."), v -> connectSource());
        mrScreen = new MrScreen(this);
        gogglesStep = new Step("2", T.s("Goggles", "고글"), T.s("Tap to connect. Open More › DJI Virtual Flight on the goggles first.", "탭해서 연결. 먼저 고글에서 더보기 › DJI Virtual Flight를 여세요."), v -> toggleGoggles());
        col.addView(sourceStep.view, gap(20));
        col.addView(sourcePicker(), gap(10));
        col.addView(mrScreen.card(), gap(12));
        col.addView(gogglesStep.view, gap(12));
        videoCard = new VideoCard(this);
        col.addView(videoCard.build(), gap(12));
        showMr();

        hint = label(T.s("Phone → USB-C hub → receiver and goggles (goggles with a USB-A to USB-C cable).", "폰 → USB-C 허브 → 수신기와 고글 (고글은 USB-A to USB-C 케이블로)."), 13, MUTED);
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
        addContentView(buildFullscreen(), new FrameLayout.LayoutParams(-1, -1));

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
        String lastCrash = Crash.readLast(this);
        if (lastCrash != null) {                       // a previous run crashed — surface it
            devPanel.setVisibility(View.VISIBLE);      // the log lives in the Developer panel
            say("── previous crash (" + Crash.path(this) + ") ──");
            say(lastCrash);
            say("── end crash ── (fixed? clear it from the Developer panel)");
            tell("A previous crash was logged — see the Developer panel, or pull "
                            + Crash.path(this),
                    "이전 크래쉬가 기록됐어요 — 개발자 패널에서 보거나 " + Crash.path(this) + " 를 꺼내세요.");
        }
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
        titles.addView(label(T.s("AERORUSH FPV  ·  analog → DJI Goggles 2", "AERORUSH FPV  ·  아날로그 → DJI 고글 2"), 13, MUTED));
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

    /** Source selector at the top, right under the Video source step: Auto / Test / Rear / Front / Screen.
     *  Single control (the dev panel no longer duplicates it), so there is nothing to keep in sync. */
    private View sourcePicker() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(caps(T.s("Source", "소스")));
        picturePicker = segmented(PICTURES, pictureTabs, picture, i -> {
            picture = i;
            prefs.edit().putInt("picture", i).apply();
            kind = Kind.NONE;
            if (i != SCREEN) releaseScreen();   // free the screen-capture grant when switching to another source
            sourceStep.set(Step.IDLE, T.s("Video source", "영상 소스"), T.s("Tap to connect.", "탭해서 연결하세요."));
        });
        c.addView(picturePicker, gap(8));
        return card(c);
    }

    private View pickers() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.addView(caps("Resolution"));
        sizePicker = segmented(SIZES, sizeTabs, size, i -> {
            size = i;
            prefs.edit().putInt("size", size).apply();
        });
        c.addView(sizePicker, gap(8));
        c.addView(caps("Receiver format"), gap(14));
        formatPicker = segmented(FORMATS, formatTabs, receiverFormat, i -> {
            receiverFormat = i;
            prefs.edit().putInt("receiverFormat", receiverFormat).apply();
        });
        c.addView(formatPicker, gap(8));
        c.addView(caps("Language"), gap(14));
        languagePicker = segmented(LANGUAGES, languageTabs, T.choice, i -> {
            if (i == T.choice) return;
            if (isLive()) { tell("Stop the goggles to change the language.", "언어는 고글 송출을 멈춘 뒤에 바꿀 수 있어요."); return; }
            prefs.edit().putInt("language", i).apply();
            T.choice = i;
            recreate();                     // the screens are built in code: build them again in the new language
        });
        c.addView(languagePicker, gap(8));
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

    int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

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

    // ---- phone preview: the receiver's live picture on the phone, tap to enlarge. Shown while a receiver streams. ----
    private View buildPreview() {
        previewBox = new FrameLayout(this);
        previewBox.setVisibility(View.GONE);
        previewBox.setBackground(round(0xFF000000, 16));
        previewBox.setClipToOutline(true);
        previewView = new SurfaceView(this);
        previewBox.addView(previewView, new FrameLayout.LayoutParams(-1, -1));
        previewView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { }
            @Override public void surfaceChanged(SurfaceHolder h, int fmt, int w, int ht) {
                previewSurface = h.getSurface(); previewW = w; previewH = ht; attachPreview();
            }
            @Override public void surfaceDestroyed(SurfaceHolder h) {
                previewSurface = null;
                UvcSource u = activeUvc;
                if (u != null) u.clearPreview();
            }
        });
        previewView.setOnClickListener(v -> openFullscreen());

        previewRec = chip("●  REC", RED);
        previewRec.setOnClickListener(v -> {
            Dvr d = dvr();
            if (d == null) { tell("Recording starts while sending to the goggles: connect them first.",
                    "녹화는 고글로 송출하는 동안 돼요. 먼저 고글을 연결하세요."); return; }
            if (d.recording()) d.stop(); else d.start();
            updatePreviewOverlay();
        });
        previewLook = chip(lookName(), ORANGE);
        previewLook.setOnClickListener(v -> {
            int k = (GlScaler.enhance + 1) % 4;
            GlScaler.enhance = k;
            prefs.edit().putInt("enhance", k).apply();
            updatePreviewOverlay();
        });
        TextView expand = chip("⤢", TEXT);
        expand.setOnClickListener(v -> openFullscreen());

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(8), dp(8), dp(8), dp(8));
        bar.addView(previewRec);
        LinearLayout.LayoutParams g = new LinearLayout.LayoutParams(dp(8), dp(1));
        bar.addView(new View(this), g);
        bar.addView(previewLook);
        previewBox.addView(bar, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));

        FrameLayout.LayoutParams exLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        exLp.setMargins(0, dp(8), dp(8), 0);
        previewBox.addView(expand, exLp);
        return previewBox;
    }

    private TextView chip(String text, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(13);
        t.setPadding(dp(14), dp(7), dp(14), dp(7));
        t.setBackground(round(0xCC000000, 18));
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private String lookName() {
        switch (GlScaler.enhance) {
            case 1: return T.s("Clean", "깨끗");
            case 2: return T.s("Sharp", "선명");
            case 3: return T.s("Vivid", "생생");
            default: return T.s("Original", "원본");
        }
    }

    /** Point the receiver's preview at the surface now on screen: the fullscreen one when open, else the small one. */
    private void attachPreview() {
        UvcSource u = activeUvc;
        if (u == null) return;
        if (fullscreenOpen && fsSurface != null && fsW > 0) u.setPreview(fsSurface, fsW, fsH);
        else if (previewSurface != null && previewW > 0) u.setPreview(previewSurface, previewW, previewH);
    }

    private void updatePreviewOverlay() {
        boolean on = dvr() != null && dvr().recording();
        if (previewRec != null) { previewRec.setText(on ? "■  STOP" : "●  REC"); previewRec.setTextColor(on ? 0xFFFFFFFF : RED); }
        if (previewLook != null) previewLook.setText(lookName());
        if (fsRec != null) { fsRec.setText(on ? "■  STOP" : "●  REC"); fsRec.setTextColor(on ? 0xFFFFFFFF : RED); }
        if (fsLook != null) fsLook.setText(lookName());
        if (videoCard != null) videoCard.refresh();
    }

    /** Show or hide the phone preview (called as a receiver source starts or stops). */
    private void showPreview(boolean on) {
        runOnUiThread(() -> {
            if (previewBox == null) return;
            previewBox.setVisibility(on ? View.VISIBLE : View.GONE);
            if (on) { updatePreviewOverlay(); attachPreview(); }
            else if (fullscreenOpen) closeFullscreen();
        });
    }

    // ---- landscape fullscreen preview ----
    private View buildFullscreen() {
        fsOverlay = new FrameLayout(this);
        fsOverlay.setBackgroundColor(0xFF000000);
        fsOverlay.setVisibility(View.GONE);
        fsView = new SurfaceView(this);
        fsView.setZOrderMediaOverlay(true);   // above the small preview's surface, below the control views
        fsOverlay.addView(fsView, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        fsView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { }
            @Override public void surfaceChanged(SurfaceHolder h, int fmt, int w, int ht) {
                fsSurface = h.getSurface(); fsW = w; fsH = ht; if (fullscreenOpen) attachPreview();
            }
            @Override public void surfaceDestroyed(SurfaceHolder h) { fsSurface = null; }
        });

        TextView close = chip("✕", TEXT);
        close.setOnClickListener(v -> closeFullscreen());
        FrameLayout.LayoutParams clLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        clLp.setMargins(dp(16), dp(16), 0, 0);
        fsOverlay.addView(close, clLp);

        fsRec = chip("●  REC", RED);
        fsRec.setOnClickListener(v -> {
            Dvr d = dvr();
            if (d == null) { tell("Recording starts while sending to the goggles: connect them first.",
                    "녹화는 고글로 송출하는 동안 돼요. 먼저 고글을 연결하세요."); return; }
            if (d.recording()) d.stop(); else d.start();
            updatePreviewOverlay();
        });
        fsLook = chip(lookName(), ORANGE);
        fsLook.setOnClickListener(v -> {
            int k = (GlScaler.enhance + 1) % 4;
            GlScaler.enhance = k; prefs.edit().putInt("enhance", k).apply();
            updatePreviewOverlay();
        });
        TextView gog = chip(T.s("Goggles", "고글"), GREEN);
        gog.setOnClickListener(v -> toggleGoggles());

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(16), dp(12), dp(16), dp(16));
        bar.addView(fsRec); bar.addView(fsGap()); bar.addView(fsLook); bar.addView(fsGap()); bar.addView(gog);
        fsOverlay.addView(bar, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        return fsOverlay;
    }

    private View fsGap() {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(10), dp(1)));
        return v;
    }

    private void openFullscreen() {
        if (fsOverlay == null || activeUvc == null) return;
        fullscreenOpen = true;
        fsOverlay.setVisibility(View.VISIBLE);
        fsOverlay.bringToFront();
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        immersive(true);
        updatePreviewOverlay();
        attachPreview();
    }

    private void closeFullscreen() {
        fullscreenOpen = false;
        if (fsOverlay != null) fsOverlay.setVisibility(View.GONE);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        immersive(false);
        attachPreview();   // back to the small preview
    }

    private void immersive(boolean on) {
        android.view.WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        if (on) {
            c.hide(WindowInsets.Type.systemBars());
            c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            c.show(WindowInsets.Type.systemBars());
        }
    }

    @Override public void onBackPressed() {
        if (fullscreenOpen) { closeFullscreen(); return; }
        super.onBackPressed();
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
        formatPicker.setAlpha(a);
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
        if (picture == TEST) { sourceReady(Kind.TEST_PICTURE, T.s("Test picture", "테스트 화면"), T.s("Moving bar and the latency clock.", "움직이는 막대와 지연 시계.")); return; }
        if (picture == SCREEN) { requestScreen(); return; }   // mirror the phone's own screen (no receiver, no camera)
        if (needCamera()) return;
        if (picture == BACK) { sourceReady(Kind.BACK_CAMERA, T.s("Phone back camera", "폰 후면 카메라"), T.s("Chosen in the developer panel.", "개발자 패널에서 선택함.")); return; }
        if (picture == FRONT) { sourceReady(Kind.FRONT_CAMERA, T.s("Phone front camera", "폰 전면 카메라"), T.s("Chosen in the developer panel.", "개발자 패널에서 선택함.")); return; }
        UsbDevice r = UvcSource.find(usb);
        if (r != null) {
            receiverDevice = r;
            sourceStep.set(Step.BUSY, T.s("Video source", "영상 소스"), T.s("Found ", "찾음: ") + UvcSource.name(r) + T.s(". Allow USB access.", ". USB 접근을 허용해 주세요."));
            if (usb.hasPermission(r)) receiverReady(r);
            else askUsb(r);
            return;
        }
        if (CameraSource.find(this, CameraSource.EXTERNAL) != null) {
            sourceReady(Kind.USB_CAMERA, T.s("USB camera", "USB 카메라"), T.s("Android offers a USB camera; used as the receiver.", "안드로이드 USB 카메라를 수신기로 사용해요."));
            return;
        }
        sourceReady(Kind.BACK_CAMERA, T.s("Phone camera", "폰 카메라"), T.s("No analog receiver found, so the back camera is used. "
                + "Plug the receiver into the hub and tap again.", "아날로그 수신기가 없어 후면 카메라를 써요. 수신기를 허브에 꽂고 다시 탭하세요."));
    }

    private void receiverReady(UsbDevice d) {
        receiverDevice = d;
        sourceReady(Kind.RECEIVER, T.s("Analog receiver", "아날로그 수신기"), UvcSource.name(d) + T.s(" ready.", " 준비됨."));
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
            case SCREEN: return new ScreenSource(screenProjection, getApplicationContext());
            case RECEIVER: {
                UvcSource u = new UvcSource(this, receiverDevice, mrSession, receiverFormat);
                activeUvc = u;
                if (previewSurface != null) u.setPreview(previewSurface, previewW, previewH);
                showPreview(true);
                return u;
            }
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
            sourceStep.set(Step.ERROR, T.s("Video source", "영상 소스"), T.s("Camera permission is needed for cameras and receivers.", "카메라와 수신기를 쓰려면 카메라 권한이 필요해요."));
        }
    }

    // ---------------------------------------------------------------- screen mirror (MediaProjection)

    /** Mirror the phone's own screen. Asks for screen-capture consent once; the projection is then kept until the
     *  source changes or the session ends. */
    private void requestScreen() {
        if (screenProjection != null) {
            sourceReady(Kind.SCREEN, T.s("Phone screen", "폰 화면"), T.s("Mirroring the phone screen.", "폰 화면을 미러링해요."));
            return;
        }
        android.media.projection.MediaProjectionManager m =
                (android.media.projection.MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        sourceStep.set(Step.BUSY, T.s("Video source", "영상 소스"), T.s("Allow screen capture…", "화면 캡처를 허용해 주세요…"));
        try {
            startActivityForResult(m.createScreenCaptureIntent(), REQ_SCREEN);
        } catch (RuntimeException e) {
            startAfterSource = false;
            sourceStep.set(Step.ERROR, T.s("Video source", "영상 소스"), T.s("Screen capture is not available on this phone.", "이 폰에서는 화면 캡처를 쓸 수 없어요."));
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_SCREEN) return;
        if (res != RESULT_OK || data == null) {
            startAfterSource = false;
            sourceStep.set(Step.ERROR, T.s("Video source", "영상 소스"), T.s("Screen capture was not allowed. Tap to try again.", "화면 캡처가 허용되지 않았어요. 탭해서 다시 시도하세요."));
            return;
        }
        // Android 14+: the mediaProjection foreground service must be running before getMediaProjection(). Start it,
        // then finish setting up the projection once it is foreground (correct order, no race).
        final int resCode = res;
        final Intent resData = data;
        ProjectionService.start(this, () -> startScreenProjection(resCode, resData));
    }

    private void startScreenProjection(int resCode, Intent data) {
        try {
            android.media.projection.MediaProjectionManager m =
                    (android.media.projection.MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            screenProjection = m.getMediaProjection(resCode, data);
            if (screenProjection == null) throw new IllegalStateException("no projection token");
            // Android 14+ needs a callback registered before createVirtualDisplay. onStop: the user revoked capture.
            screenProjection.registerCallback(new android.media.projection.MediaProjection.Callback() {
                @Override public void onStop() {
                    runOnUiThread(() -> {
                        if (bridge != null) bridge.stop();   // stopped() releases the rest
                        else releaseScreen();
                    });
                }
            }, new android.os.Handler(getMainLooper()));
            sourceReady(Kind.SCREEN, T.s("Phone screen", "폰 화면"), T.s("Mirroring the phone screen.", "폰 화면을 미러링해요."));
        } catch (RuntimeException e) {
            releaseScreen();
            startAfterSource = false;
            sourceStep.set(Step.ERROR, T.s("Video source", "영상 소스"),
                    T.s("Could not start screen capture: ", "화면 캡처를 시작하지 못했어요: ") + e.getMessage());
        }
    }

    /** Stops and forgets the screen projection and its foreground service. Safe to call when there is none. */
    private void releaseScreen() {
        if (screenProjection != null) {
            try { screenProjection.stop(); } catch (RuntimeException ignored) { }
            screenProjection = null;
        }
        ProjectionService.stop(this);
    }

    // ---------------------------------------------------------------- MR gates

    // ---------------------------------------------------------------- MR gates: state for MrScreen

    /** MR gates on: switched on and a course picked. */
    boolean mrOn() { return mrCourse != null && prefs.getBoolean("mrOn", true); }

    void setMrOn(boolean on) {
        if (on && !MrSession.loadOpenCv()) {
            tell("OpenCV is not available on this phone's CPU: MR gates stay off.", "이 폰 CPU에서는 OpenCV를 쓸 수 없어 MR 게이트를 켤 수 없어요.");
            on = false;
        }
        prefs.edit().putBoolean("mrOn", on).apply();
        showMr();
    }

    String mrCourse() { return mrCourse; }

    int mrLaps() { return mrLaps; }

    void setMode(int laps) {
        mrLaps = laps;
        prefs.edit().putInt("mrLaps", laps).apply();
        showMr();
    }

    /** Picks a course (and turns the MR gates on). */
    void pickCourse(String name) {
        if (isLive()) { tell("Stop the goggles to change the course.", "코스는 고글 송출을 멈춘 뒤에 바꿀 수 있어요."); return; }
        mrCourse = name;
        prefs.edit().putString("mrCourse", name).apply();
        if (!mrOn()) setMrOn(true); else showMr();
    }

    boolean isLive() { return bridge != null; }

    boolean isTestPicture() { return kind == Kind.TEST_PICTURE; }

    MrSession session() { return mrSession; }

    SharedPreferences prefs() { return prefs; }

    int mapped(String course) { return course == null ? 0 : MarkerMap.load(prefs.getString("map_" + course, null)).size(); }

    boolean lensCalibrated() { return prefs.getString(calibKey(), null) != null; }

    String lensName() { return LENSES[lens].equals("Auto") ? T.s("auto", "자동") : LENSES[lens]; }

    void forgetLens(Runnable after) {
        prefs.edit().remove(calibKey()).apply();
        tell("Lens calibration forgotten for this source (from the next start).", "이 영상 소스의 렌즈 보정을 지웠어요(다음 송출부터 적용).");
        showMr();
        if (after != null) after.run();
    }

    void forgetMap(MrSession ms, Runnable after) {
        new AlertDialog.Builder(this)
                .setTitle(T.s("Forget the marker map?", "마커 맵을 지울까요?"))
                .setMessage(T.s("The gates go back to the course plan.", "게이트가 코스 설계 위치로 돌아가요."))
                .setPositiveButton(T.s("Forget", "지우기"), (d, w) -> {
                    prefs.edit().remove("map_" + mrCourse).apply();
                    if (ms != null) ms.game.course().usePlan();
                    tell("Marker map forgotten.", "마커 맵을 지웠어요.");
                    showMr();
                    if (after != null) after.run();
                })
                .setNegativeButton(T.s("Cancel", "취소"), null)
                .show();
    }

    void deleteCourse(String name, String title, Runnable after) {
        new AlertDialog.Builder(this)
                .setTitle(T.f("Delete %s?", "%s 코스를 삭제할까요?", title))
                .setMessage(T.s("The course, its records and its marker map are deleted. This cannot be undone.",
                        "코스 파일과 기록, 마커 맵이 함께 지워져요. 되돌릴 수 없어요."))
                .setPositiveButton(T.s("Delete", "삭제"), (d, w) -> {
                    CourseLoader.delete(this, name);
                    prefs.edit().remove("records_" + name).remove("map_" + name).apply();
                    if (name.equals(mrCourse)) { mrCourse = null; prefs.edit().remove("mrCourse").apply(); }
                    tell("Course deleted: " + title, "코스를 삭제했어요: " + title);
                    showMr();
                    if (after != null) after.run();
                })
                .setNegativeButton(T.s("Cancel", "취소"), null)
                .show();
    }

    /** Saves the gates and obstacles placed by hovering: into the pilot's own course, or a new ★ copy of a built-in one. */
    void savePlaced(MrSession ms, Runnable after) {
        Course c = ms.game.course();
        if (c.gates().size() < 2) { tell("Place at least two gates first (the first is the start).", "게이트를 2개 이상 놓아 주세요(첫 게이트가 출발)."); return; }
        CourseDraft d = CourseDraft.of(c, null);
        String from = c.name;
        if (!CourseLoader.isMine(from)) { d.title = c.title + T.s(" (my copy)", " (내 복사본)"); d.name = uniqueName(CourseDraft.slug(d.title)); }
        else d.name = from;
        try {
            CourseLoader.save(this, d.name, d.toJson());
            String map = prefs.getString("map_" + from, null);
            if (map != null && !d.name.equals(from)) prefs.edit().putString("map_" + d.name, map).apply();
            mrCourse = d.name;
            prefs.edit().putString("mrCourse", d.name).apply();
            tell("Course saved: " + d.title + " (" + c.gates().size() + " gates).", "코스 저장: " + d.title + " (게이트 " + c.gates().size() + "개).");
            showMr();
            if (after != null) after.run();
        } catch (Exception e) {
            tell("Could not save: " + e.getMessage(), "저장하지 못했어요.");
        }
    }

    /** A message the pilot should see now (a short toast) and in the log. */
    void tell(String en, String ko) {
        say(en);
        runOnUiThread(() -> android.widget.Toast.makeText(this, T.s(en, ko), android.widget.Toast.LENGTH_LONG).show());
    }

    // ---------------------------------------------------------------- course sharing (Wi-Fi)

    /** Picks one of the pilot's own courses and sends it round for 30 s to every phone on this Wi-Fi that listens. */
    /** Sends one of the pilot's own courses round for 30 s to every phone on this Wi-Fi that listens. */
    void sendCourse(String name) {
        try {
            String json = new String(java.nio.file.Files.readAllBytes(new java.io.File(new java.io.File(getFilesDir(),
                    "courses"), name + ".json").toPath()), java.nio.charset.StandardCharsets.UTF_8);
            Course c = CourseLoader.parse(name, json);
            final com.devilcg.goggles2bridge.mr.CourseShare share = new com.devilcg.goggles2bridge.mr.CourseShare();
            final AlertDialog[] dlg = new AlertDialog[1];
            boolean ok = share.send(com.devilcg.goggles2bridge.mr.CourseShare.packets(name, c.title, pilotName(), json), 30,
                    () -> runOnUiThread(() -> { if (dlg[0] != null && dlg[0].isShowing()) dlg[0].dismiss(); }));
            if (!ok) { tell("Could not open the network to send the course.", "네트워크를 열 수 없어 코스를 보내지 못했어요."); return; }
            ProgressCountdown pc = new ProgressCountdown(30);
            dlg[0] = new AlertDialog.Builder(this)
                    .setTitle(T.f("📡 Sending %s", "📡 %s 보내는 중", c.title))
                    .setView(pc.view)
                    .setNegativeButton(T.s("Stop", "중지"), (x, y) -> share.stop())
                    .setCancelable(false)
                    .show();
            pc.start(T.s("On the other phones: MR gates → 📥 Receive. Same Wi-Fi or hotspot.",
                    "받을 폰: MR 게이트 → 📥 받기. 같은 와이파이나 핫스팟에 연결해 주세요."));
        } catch (Exception e) {
            tell("Could not read " + name + ": " + e.getMessage(), "코스를 읽지 못했어요: " + name);
        }
    }

    /** A line of text and a bar running down for {@code secs}. */
    private final class ProgressCountdown {
        final LinearLayout view = new LinearLayout(MainActivity.this);
        final TextView line = label("", 14, TEXT);
        final android.widget.ProgressBar bar = new android.widget.ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
        final int secs;

        ProgressCountdown(int secs) {
            this.secs = secs;
            view.setOrientation(LinearLayout.VERTICAL);
            view.setPadding(dp(24), dp(12), dp(24), dp(4));
            line.setLineSpacing(dp(2), 1f);
            view.addView(line);
            bar.setMax(secs * 10);
            bar.setProgressTintList(ColorStateList.valueOf(ORANGE));
            view.addView(bar, gap(14));
        }

        void start(String text) {
            line.setText(text);
            final long t0 = SystemClock.elapsedRealtime();
            view.postOnAnimation(new Runnable() {
                @Override public void run() {
                    long ms = SystemClock.elapsedRealtime() - t0;
                    bar.setProgress((int) Math.max(0, secs * 10 - ms / 100));
                    if (ms < secs * 1000L && view.isAttachedToWindow()) view.postDelayed(this, 100);
                }
            });
        }
    }

    /** Listens for courses sent from phones nearby; each one heard can be saved (same name, so Wi-Fi races match). */
    void receiveCourses(Runnable after) {
        holdMulticast();
        final com.devilcg.goggles2bridge.mr.CourseShare share = new com.devilcg.goggles2bridge.mr.CourseShare();
        final TextView msg = label("", 14, TEXT);
        msg.setPadding(dp(24), dp(12), dp(24), dp(8));
        msg.setLineSpacing(dp(3), 1f);
        msg.setText(T.s("📥 Waiting for a course…\nOn the other phone: MR gates → long-press a ★ course (or 📡 Send). Both phones on the same Wi-Fi or hotspot.",
                "📥 코스를 기다리는 중…\n보내는 폰: MR 게이트 → ★ 코스 길게 누르기(또는 📡 보내기). 두 폰 모두 같은 와이파이나 핫스팟에 연결해 주세요."));
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(T.s("Receive courses", "코스 받기"))
                .setView(msg)
                .setNegativeButton(T.s("Done", "완료"), (x, y) -> share.stop())
                .setOnDismissListener(x -> {
                    share.stop();
                    if (mrSession == null || mrSession.lobby() == null) releaseMulticast();
                    if (after != null) after.run();
                })
                .show();
        boolean ok = share.receive(o -> runOnUiThread(() -> offerCourse(o, msg)));
        if (!ok) { dlg.dismiss(); tell("Could not listen on the network.", "네트워크에서 받을 수 없어요."); }
    }

    private void offerCourse(com.devilcg.goggles2bridge.mr.CourseShare.Offer o, TextView msg) {
        final Course c;
        try {
            c = CourseLoader.parse(o.name, o.json);
        } catch (Exception e) {
            tell("A course from " + o.from + " could not be read.", o.from + "님이 보낸 코스를 읽지 못했어요.");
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
            msg.append(T.f("\n✓ %s from %s: you have it already.", "\n✓ %s (%s): 이미 있어요.", c.title, o.from));
            return;
        }
        final String target = name;
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("★ " + c.title)
                .setMessage(T.f("From %s · %d gates · %d markers\n%s", "보낸 사람 %s · 게이트 %d개 · 마커 %d개\n%s", o.from, c.gates().size(),
                        c.markerList().size(), have ? T.s("You have a different course with this name.", "같은 이름의 다른 코스가 이미 있어요.")
                                : T.s("Save it?", "저장할까요?")))
                .setPositiveButton(have ? T.s("Replace mine", "내 것 바꾸기") : T.s("Save", "저장"), (x, y) -> storeCourse(target, o.json, c.title, msg))
                .setNegativeButton(T.s("Skip", "건너뛰기"), null);
        if (have) b.setNeutralButton(T.s("Save as a copy", "복사본 저장"), (x, y) -> storeCourse(uniqueName(target), o.json, c.title, msg));
        b.show();
    }

    private void storeCourse(String name, String json, String title, TextView msg) {
        try {
            // keep the file's own name in step with where it is saved
            String j = json.replaceFirst("\"name\"\\s*:\\s*\"[^\"]*\"", "\"name\": \"" + name + "\"");
            CourseLoader.save(this, name, j);
            msg.append(T.f("\n★ Saved %s.", "\n★ %s 저장했어요.", title));
            tell("Course received and saved: " + title, "코스를 받아서 저장했어요: " + title);
            showMr();
        } catch (Exception e) {
            tell("Could not save the course: " + e.getMessage(), "코스를 저장하지 못했어요.");
        }
    }

    // ---------------------------------------------------------------- course editor

    void newCourse() {
        editDraft(CourseDraft.blank(null, T.s("My course", "내 코스")), null);
    }

    /** Edits a course: the pilot's own in place, a built-in one as a copy. With a measured marker map the markers sit
     *  where they were measured, so the gates can be placed around the room as it really is. */
    void editCourse(String name) {
        try {
            Course c = CourseLoader.load(this, name);
            java.util.Map<Integer, double[][]> measured = MarkerMap.load(prefs.getString("map_" + name, null));
            CourseDraft d = CourseDraft.of(c, measured);
            if (!CourseLoader.isMine(name)) { d.name = null; d.title = c.title + T.s(" (my copy)", " (내 복사본)"); }
            editDraft(d, name);
            if (!measured.isEmpty()) tell("The markers are where the marker map measured them.", "마커가 실측한 위치에 놓여 있어요.");
        } catch (Exception e) {
            tell("Could not open " + name + ": " + e.getMessage(), "코스를 열 수 없어요: " + name);
        }
    }

    static String typeLabel(String type) {
        int k = java.util.Arrays.asList(com.devilcg.goggles2bridge.mr.Obstacle.TYPES).indexOf(type);
        if (k >= 0) return T.s(com.devilcg.goggles2bridge.mr.Obstacle.LABELS[k], com.devilcg.goggles2bridge.mr.Obstacle.LABELS_KO[k]);
        int i = java.util.Arrays.asList(CourseDraft.TYPES).indexOf(type);
        if (i < 0) return type;
        return T.s(CourseDraft.TYPE_LABELS[i], CourseDraft.TYPE_LABELS_KO[i]);
    }

    private void editDraft(CourseDraft d, String from) {
        final android.app.Dialog dlg = new android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(BG);
        col.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets bars = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        final boolean[] dirty = {false};
        Runnable close = () -> {
            if (!dirty[0]) { dlg.dismiss(); return; }
            new AlertDialog.Builder(this)
                    .setMessage(T.s("Close without saving?", "저장하지 않고 닫을까요?"))
                    .setPositiveButton(T.s("Close", "닫기"), (x, y) -> dlg.dismiss())
                    .setNegativeButton(T.s("Keep editing", "계속 편집"), null).show();
        };
        // top bar: close, title, save
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(6), dp(12), dp(6));
        TextView x = label("✕", 20, MUTED);
        x.setGravity(Gravity.CENTER);
        x.setOnClickListener(v -> close.run());
        top.addView(x, new LinearLayout.LayoutParams(dp(48), dp(48)));
        final TextView title = label(d.title, 18, TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView save = pillButton(T.s("Save", "저장"), true);
        save.setOnClickListener(v -> saveDraft(d, from, dlg));
        top.addView(save);
        col.addView(top);
        dlg.setOnKeyListener((di, code, ev) -> {
            if (code == android.view.KeyEvent.KEYCODE_BACK && ev.getAction() == android.view.KeyEvent.ACTION_UP) { close.run(); return true; }
            return false;
        });

        final TextView info = label("", 13, 0xFFCFCDD4);
        info.setLineSpacing(dp(2), 1f);
        info.setPadding(dp(16), dp(2), dp(16), dp(8));
        col.addView(info);
        final com.devilcg.goggles2bridge.mr.CourseEditorView ed = new com.devilcg.goggles2bridge.mr.CourseEditorView(this, d);
        col.addView(ed, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        final Runnable[] refresh = new Runnable[1];
        // gate palette: pick the type to add, or change the selected gate
        android.widget.HorizontalScrollView ps = new android.widget.HorizontalScrollView(this);
        ps.setHorizontalScrollBarEnabled(false);
        final LinearLayout palette = new LinearLayout(this);
        palette.setPadding(dp(10), dp(8), dp(10), dp(4));
        ps.addView(palette);
        col.addView(ps);
        final String[] palTypes = new String[CourseDraft.TYPES.length + com.devilcg.goggles2bridge.mr.Obstacle.TYPES.length];
        System.arraycopy(CourseDraft.TYPES, 0, palTypes, 0, CourseDraft.TYPES.length);
        System.arraycopy(com.devilcg.goggles2bridge.mr.Obstacle.TYPES, 0, palTypes, CourseDraft.TYPES.length, com.devilcg.goggles2bridge.mr.Obstacle.TYPES.length);
        final TextView[] chips = new TextView[palTypes.length];
        for (int i = 0; i < chips.length; i++) {
            final String type = palTypes[i];
            TextView c = label("●  " + typeLabel(type), 13, TEXT);
            android.text.SpannableString sp = new android.text.SpannableString(c.getText());
            sp.setSpan(new android.text.style.ForegroundColorSpan(com.devilcg.goggles2bridge.mr.CourseEditorView.colourOf(type)), 0, 1, 0);
            c.setText(sp);
            c.setPadding(dp(12), dp(8), dp(12), dp(8));
            c.setOnClickListener(v -> {
                ed.addType = type;
                boolean obs = CourseDraft.isObstacle(type);
                if (!obs && ed.selGate >= 0) { d.gates.get(ed.selGate).type = type; dirty[0] = true; }
                else if (obs && ed.selObstacle >= 0) { d.obstacles.get(ed.selObstacle).type = type; dirty[0] = true; }
                else { ed.adding = true; ed.selGate = ed.selObstacle = ed.selMarker = -1; }
                refresh[0].run();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            palette.addView(c, lp);
            chips[i] = c;
        }
        // tools
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.VERTICAL);
        tools.setPadding(dp(10), dp(4), dp(10), dp(10));
        LinearLayout r1 = new LinearLayout(this), r2 = new LinearLayout(this);
        tools.addView(r1);
        tools.addView(r2, gap(6));
        col.addView(tools);
        final TextView add = toolButton(r1, T.s("＋ Gate", "＋ 게이트"), v -> { ed.adding = !ed.adding; refresh[0].run(); });
        toolButton(r1, "↺ 15°", v -> { turn(d, ed, 15, refresh[0]); dirty[0] = true; });
        toolButton(r1, "↻ 15°", v -> { turn(d, ed, -15, refresh[0]); dirty[0] = true; });
        toolButton(r1, T.s("▲ Up", "▲ 높게"), v -> { lift(d, ed, 0.05, refresh[0]); dirty[0] = true; });
        toolButton(r1, T.s("▼ Down", "▼ 낮게"), v -> { lift(d, ed, -0.05, refresh[0]); dirty[0] = true; });
        toolButton(r2, T.s("◀ Earlier", "◀ 앞으로"), v -> { reorder(d, ed, -1, refresh[0]); dirty[0] = true; });
        toolButton(r2, T.s("Later ▶", "뒤로 ▶"), v -> { reorder(d, ed, 1, refresh[0]); dirty[0] = true; });
        toolButton(r2, T.s("⟳ Face along", "⟳ 방향 맞춤"), v -> { d.faceAlongCourse(); dirty[0] = true; refresh[0].run(); });
        toolButton(r2, T.s("＋ Marker", "＋ 마커"), v -> {
            CourseDraft.M m = d.addMarker(0, 0);
            if (m == null) { tell("All 50 marker ids are used.", "마커 번호 50개를 다 썼어요."); return; }
            ed.selMarker = d.markers.indexOf(m);
            ed.selGate = -1;
            dirty[0] = true;
            refresh[0].run();
        });
        final TextView del = toolButton(r2, T.s("🗑 Delete", "🗑 삭제"), v -> {
            if (ed.selObstacle >= 0) { d.obstacles.remove(ed.selObstacle); ed.selObstacle = -1; dirty[0] = true; }
            else if (ed.selGate >= 0 && d.gates.size() > 1) { d.gates.remove(ed.selGate); ed.selGate = -1; dirty[0] = true; }
            else if (ed.selMarker >= 0 && d.markers.size() > 1) { d.markers.remove(ed.selMarker); ed.selMarker = -1; dirty[0] = true; }
            refresh[0].run();
        });
        refresh[0] = () -> {
            ed.invalidate();
            String cur = ed.selGate >= 0 ? d.gates.get(ed.selGate).type : ed.selObstacle >= 0 ? d.obstacles.get(ed.selObstacle).type : ed.addType;
            for (int i = 0; i < chips.length; i++) {
                boolean on = palTypes[i].equals(cur);
                chips[i].setBackground(round(on ? 0xFF2A1C10 : CARD, 16));
                chips[i].setTextColor(on ? ORANGE : TEXT);
            }
            add.setBackground(round(ed.adding ? ORANGE : CARD2, 12));
            add.setTextColor(ed.adding ? 0xFF1A0E04 : TEXT);
            add.setText(ed.adding ? T.s("Tap the floor", "바닥을 탭") : CourseDraft.isObstacle(ed.addType) ? T.s("＋ Obstacle", "＋ 장애물") : T.s("＋ Gate", "＋ 게이트"));
            boolean any = ed.selGate >= 0 || ed.selMarker >= 0 || ed.selObstacle >= 0;
            del.setAlpha(any ? 1f : 0.4f);
            StringBuilder b = new StringBuilder();
            if (ed.selGate >= 0) {
                CourseDraft.G g = d.gates.get(ed.selGate);
                b.append(ed.selGate == 0 ? T.s("Start / finish", "출발·결승") : T.f("Gate %d", "게이트 %d", ed.selGate)).append(" · ")
                        .append(typeLabel(g.type)).append(T.f("\nx %.2f  y %.2f m · facing %.0f° · height %.2f m",
                        "\nx %.2f  y %.2f m · 방향 %.0f° · 높이 %.2f m", g.x, g.y, g.yaw, g.height()));
            } else if (ed.selObstacle >= 0) {
                CourseDraft.O o = d.obstacles.get(ed.selObstacle);
                b.append("⚠ ").append(typeLabel(o.type)).append(T.f("\nx %.2f  y %.2f m · turned %.0f° · height %.2f m · touching it costs 2 s",
                        "\nx %.2f  y %.2f m · 회전 %.0f° · 높이 %.2f m · 닿으면 +2초", o.x, o.y, o.yaw, o.height()));
            } else if (ed.selMarker >= 0) {
                CourseDraft.M m = d.markers.get(ed.selMarker);
                b.append(T.f("Marker %d · %s · %.0f cm\nx %.2f  y %.2f m · turned %.0f°", "마커 %d · %s · %.0fcm\nx %.2f  y %.2f m · 회전 %.0f°",
                        m.id, m.wall ? T.s("wall", "벽") : T.s("floor", "바닥"), m.size * 100, m.x, m.y, m.yaw));
            } else {
                b.append(T.f("%d gates · %d markers · %d obstacles", "게이트 %d개 · 마커 %d개 · 장애물 %d개", d.gates.size(), d.markers.size(), d.obstacles.size()))
                        .append(T.s("\nTap to select, drag to move. Pick a gate type, then tap the floor: it goes after the selected gate.",
                                "\n탭해서 선택, 끌어서 이동. 아래에서 게이트 종류를 고르고 바닥을 탭하면 선택한 게이트 다음에 놓여요."));
            }
            for (String pr : d.problems()) b.append("\n⚠ ").append(T.ko() ? problemKo(pr) : pr);
            info.setText(b);
        };
        ed.setListener(() -> { dirty[0] = true; refresh[0].run(); });
        refresh[0].run();
        dlg.setContentView(col);
        dlg.show();
    }

    private static String problemKo(String p) {
        if (p.startsWith("Add at least one marker")) return "마커를 하나 이상 넣어 주세요.";
        if (p.startsWith("Add at least two gates")) return "게이트를 2개 이상 넣어 주세요(첫 게이트가 출발·결승).";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("Gates (\\d+) and (\\d+)").matcher(p);
        if (m.find()) return "게이트 " + m.group(1) + "과 " + m.group(2) + "이 30cm보다 가까워요.";
        return p;
    }

    private TextView pillButton(String text, boolean primary) {
        TextView b = label(text, 14, primary ? 0xFF1A0E04 : TEXT);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(9), dp(18), dp(9));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(primary ? ORANGE : CARD2, 20), null));
        return b;
    }

    private TextView toolButton(LinearLayout row, String text, View.OnClickListener l) {
        TextView b = label(text, 13, TEXT);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setPadding(dp(4), dp(11), dp(4), dp(11));
        b.setBackground(round(CARD2, 12));
        b.setForeground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, round(Color.WHITE, 12)));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) lp.leftMargin = dp(6);
        row.addView(b, lp);
        return b;
    }

    private static void turn(CourseDraft d, com.devilcg.goggles2bridge.mr.CourseEditorView ed, double deg, Runnable r) {
        if (ed.selGate >= 0) { CourseDraft.G g = d.gates.get(ed.selGate); g.yaw = norm180(g.yaw + deg); }
        else if (ed.selMarker >= 0) { CourseDraft.M m = d.markers.get(ed.selMarker); m.yaw = norm180(m.yaw + deg); }
        else if (ed.selObstacle >= 0) { CourseDraft.O o = d.obstacles.get(ed.selObstacle); o.yaw = norm180(o.yaw + deg); }
        r.run();
    }

    private static double norm180(double a) { a = ((a % 360) + 540) % 360 - 180; return a == -180 ? 180 : a; }

    private static void lift(CourseDraft d, com.devilcg.goggles2bridge.mr.CourseEditorView ed, double dz, Runnable r) {
        if (ed.selObstacle >= 0) {
            CourseDraft.O o = d.obstacles.get(ed.selObstacle);
            o.zc = Math.max(0.1, Math.min(2.0, Math.round((o.height() + dz) * 100) / 100.0));
            r.run();
            return;
        }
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
        if (!pr.isEmpty()) { tell("Not saved: " + pr.get(0), "저장 못 했어요: " + problemKo(pr.get(0))); return; }
        final android.widget.EditText title = new android.widget.EditText(this);
        title.setText(d.title);
        title.setSelectAllOnFocus(true);
        title.setSingleLine(true);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(title);
        new AlertDialog.Builder(this)
                .setTitle(T.s("Course name", "코스 이름"))
                .setView(wrap)
                .setPositiveButton(T.s("Save", "저장"), (x, y) -> {
                    d.title = title.getText().toString().trim().isEmpty() ? T.s("My course", "내 코스") : title.getText().toString().trim();
                    if (d.name == null || !CourseLoader.isMine(d.name)) d.name = uniqueName(CourseDraft.slug(d.title));
                    try {
                        CourseLoader.save(this, d.name, d.toJson());
                        String map = from == null ? null : prefs.getString("map_" + from, null);
                        if (map != null && !d.name.equals(from)) prefs.edit().putString("map_" + d.name, map).apply();
                        mrCourse = d.name;
                        prefs.edit().putString("mrCourse", mrCourse).putBoolean("mrOn", true).apply();
                        dlg.dismiss();
                        showMr();
                        tell("Course saved: " + d.title + ". It is the MR course now.", "코스를 저장했어요: " + d.title + ". 지금 MR 코스로 선택됐어요.");
                    } catch (Exception e) {
                        tell("Could not save the course: " + e.getMessage(), "코스를 저장하지 못했어요.");
                    }
                })
                .setNegativeButton(T.s("Cancel", "취소"), null)
                .show();
    }

    private String uniqueName(String base) {
        List<String> mine = CourseLoader.mine(this);
        if (!mine.contains(base)) return base;
        for (int i = 2; ; i++) if (!mine.contains(base + "_" + i)) return base + "_" + i;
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

    String pilotName() {
        String n = prefs.getString("pilotName", null);
        if (n == null) {
            n = T.s("Pilot ", "파일럿 ") + (10 + new java.util.Random().nextInt(90));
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
    void joinMulti(MrSession ms) {
        holdMulticast();
        if (ms.startMulti(pilotId(), pilotName(), Vtx.code(prefs.getString("vtx", "")))) {
            prefs.edit().putBoolean("mrMulti", true).apply();
            say("Racing together as " + pilotName() + ".");
        } else {
            tell("Could not open the network for racing together.", "같이 레이스할 네트워크를 열 수 없어요.");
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

    void leaveMulti(MrSession ms) {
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

    void askPilotName(MrSession ms, Runnable after) {
        final android.widget.EditText e = new android.widget.EditText(this);
        e.setText(pilotName());
        e.setSelectAllOnFocus(true);
        e.setSingleLine(true);
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(12)});
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(e);
        new AlertDialog.Builder(this)
                .setTitle(T.s("Pilot name", "파일럿 이름"))
                .setMessage(T.s("Shown to the other pilots in a Wi-Fi race (up to 12 letters).", "와이파이 레이스에서 다른 파일럿에게 보이는 이름이에요(12자까지)."))
                .setView(wrap)
                .setPositiveButton("OK", (d, w) -> {
                    String n = e.getText().toString().trim();
                    if (n.isEmpty()) return;
                    prefs.edit().putString("pilotName", n).apply();
                    if (ms != null && ms.lobby() != null) { ms.stopMulti(); ms.startMulti(pilotId(), n, Vtx.code(prefs.getString("vtx", ""))); }
                    if (after != null) after.run();
                })
                .setNegativeButton(T.s("Cancel", "취소"), null)
                .show();
    }

    // ---------------------------------------------------------------- leaderboard (MR gates)

    /** The course's leaderboard and ghost from the preferences; saved again whenever they change. */
    Records records(String course) {
        final String key = "records_" + course;
        final Records r = Records.load(prefs.getString(key, null));
        r.onChange(() -> prefs.edit().putString(key, r.save()).apply());
        return r;
    }

    void showBoard(String course, Records r) {
        String title = course;
        try { title = CourseLoader.load(this, course).title; } catch (Exception ignored) { }
        final String courseTitle = title;
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(20), dp(4), dp(20), dp(8));
        java.text.DateFormat df = java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT);
        boolean any = boardSection(v, T.s("🏁 Best laps", "🏁 베스트 랩"), r.laps(), false, df);
        for (int n : r.raceLapCounts()) any |= boardSection(v, T.f("🏆 %d-lap races", "🏆 %d랩 레이스", n), r.races(n), false, df);
        any |= boardSection(v, T.s("⏱ Time attack", "⏱ 타임어택"), r.scores(), true, df);
        if (!Double.isNaN(r.ghostTime())) {
            TextView g = label(T.f("👻 Ghost: the %.2f s lap", "👻 고스트: %.2f초 랩", r.ghostTime()), 13, 0xFFC785FF);
            g.setPadding(0, dp(14), 0, 0);
            v.addView(g);
        }
        if (!any) v.addView(label(T.s("No times yet. Fly a lap!", "아직 기록이 없어요. 한 바퀴 날아 보세요!"), 14, MUTED));
        ScrollView sv = new ScrollView(this);
        sv.addView(v);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(T.s("Records · ", "기록 · ") + courseTitle)
                .setView(sv)
                .setPositiveButton("OK", null);
        if (any) b.setNeutralButton(T.s("Clear", "초기화"), (d, w) -> new AlertDialog.Builder(this)
                .setTitle(T.s("Clear the records?", "기록을 지울까요?"))
                .setMessage(T.f("Every time and score of %s and its ghost are deleted. This cannot be undone.",
                        "%s의 모든 기록과 고스트가 지워져요. 되돌릴 수 없어요.", courseTitle))
                .setPositiveButton(T.s("Clear", "지우기"), (d2, w2) -> {
                    r.clear();
                    prefs.edit().remove("records_" + course).apply();
                    tell("Records cleared.", "기록을 지웠어요.");
                })
                .setNegativeButton(T.s("Cancel", "취소"), null)
                .show());
        b.show();
    }

    private boolean boardSection(LinearLayout v, String title, List<Records.Entry> l, boolean score, java.text.DateFormat df) {
        if (l.isEmpty()) return false;
        TextView h = label(title, 14, TEXT);
        h.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        h.setPadding(0, dp(14), 0, dp(6));
        v.addView(h);
        String[] medal = {"🥇", "🥈", "🥉"};
        for (int i = 0; i < l.size(); i++) {
            LinearLayout row = new LinearLayout(this);
            row.setPadding(0, dp(4), 0, dp(4));
            row.addView(label(i < 3 ? medal[i] : (i + 1) + ".", 14, MUTED), new LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView t = label(score ? String.format(Locale.US, "%,d", (int) l.get(i).time) + T.s(" pts", "점")
                    : String.format(Locale.US, "%.2f", l.get(i).time) + T.s(" s", "초"), 15, i == 0 ? ORANGE : TEXT);
            t.setTypeface(Typeface.create("sans-serif-medium", i == 0 ? Typeface.BOLD : Typeface.NORMAL));
            row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(label(df.format(new java.util.Date(l.get(i).when)), 12, MUTED));
            v.addView(row);
        }
        return true;
    }

    /** Saved lens calibration per video source (receiver, USB camera, phone cameras). */
    private String calibKey() { return "calib_" + kind.name(); }

    private void showMr() {
        if (mrScreen != null) runOnUiThread(() -> mrScreen.refresh());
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
        gogglesStep.set(Step.BUSY, T.s("Goggles", "고글"), T.s("Allow USB access…", "USB 접근을 허용해 주세요…"));
        if (usb.hasPermission(d)) begin(d);
        else askUsb(d);
    }

    private void problem(String s) {
        say(s);
        gogglesStep.set(Step.ERROR, T.s("Goggles", "고글"), s);
    }

    private void begin(UsbDevice d) {
        try {
            GogglesLink link = new GogglesLink(usb, d);
            say("Opened " + d.getDeviceName() + " (interface 4).");
            boolean phoneCam = kind == Kind.BACK_CAMERA || kind == Kind.FRONT_CAMERA;
            mrSession = null;
            if (mrOn() && kind != Kind.TEST_PICTURE && MrSession.loadOpenCv()) {
                try {
                    Course course = CourseLoader.load(this, mrCourse);
                    java.util.Map<Integer, double[][]> measured = MarkerMap.load(prefs.getString("map_" + mrCourse, null));
                    if (!measured.isEmpty()) course.useMeasured(measured);
                    mrSession = new MrSession(course, LENS_DEG[lens], mrLaps,
                            prefs.getString(calibKey(), null), records(mrCourse));
                    final String mapKey = "map_" + mrCourse;
                    mrSession.setMapListener(r -> runOnUiThread(() -> {
                        if (r == null) {
                            tell("Marker map: nothing measured (no course marker was joined). The plan stays.",
                                    "마커 맵: 연결된 코스 마커가 없어 측정하지 못했어요. 설계 위치를 그대로 써요.");
                        } else {
                            prefs.edit().putString(mapKey, MarkerMap.save(r.corners)).apply();
                            StringBuilder b = new StringBuilder();
                            for (java.util.Map.Entry<Integer, Double> e : r.offPlan.entrySet())
                                b.append(String.format(Locale.US, " #%d %.0f cm", e.getKey(), e.getValue() * 100));
                            say(String.format(Locale.US, "Marker map saved: %d markers (%d extra). Off the plan:%s.", r.corners.size(),
                                    r.corners.size() - r.offPlan.size(), b));
                            tell(String.format(Locale.US, "Marker map saved: %d markers. The gates now sit on them.", r.corners.size()),
                                    String.format(Locale.US, "마커 맵 저장: 마커 %d개. 게이트가 실제 위치에 맞춰졌어요.", r.corners.size()));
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
                            tell("Lens calibrated and saved.", "렌즈 보정을 저장했어요.");
                        } else {
                            tell("Lens calibration failed: try again with more angles and the whole board in view.",
                                    "렌즈 보정 실패: 보드 전체가 보이게, 더 여러 각도로 다시 해 주세요.");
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
            final int vw = SIZE_WH[size][0], vh = SIZE_WH[size][1];
            bridge = new Bridge(link, vw, vh, FPS, phoneCam && size == 1 ? 3 : 0, this::newSource, this);
            dvr = new Dvr(this, vw, vh, new Dvr.Listener() {
                @Override public void saved(String name, double seconds) {
                    say(String.format(Locale.US, "DVR: saved %s (%.0f s) in Movies/AERORUSH.", name, seconds));
                    videoCard.saved(name, seconds);
                }
                @Override public void failed(String why) {
                    tell("Recording stopped: " + why, "녹화가 멈췄어요: " + why);
                }
            });
            bridge.dvr = dvr;
            if (prefs.getBoolean("autoRec", false)) dvr.start();
            bridge.start();
            gogglesStep.set(Step.BUSY, T.s("Goggles", "고글"), T.s("Waiting for Virtual Flight on the goggles…", "고글의 Virtual Flight를 기다리는 중…"));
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
            sourceStep.set(Step.BUSY, T.s("Video source", "영상 소스"), T.s("Picture paused; trying again…", "영상이 멈췄어요. 다시 시도 중…"));
        if (line.startsWith("Encoder step"))
            runOnUiThread(() -> sourceStep.set(Step.OK, sourceStep.title.getText().toString(), T.s("Sending.", "송출 중.")));
    }

    @Override public void connected(String goggles) {
        gogglesStep.set(Step.OK, T.s("Live · ", "송출 중 · ") + goggles, T.s("Sending. Tap to stop.", "송출 중. 탭하면 멈춰요."));
    }

    @Override public void metrics(Bridge.Metrics m) {
        videoCard.pipelineMs = m.pipelineMs;
        gogglesStep.set(Step.OK, T.s("Live", "송출 중"), String.format(Locale.US, T.s("%.0f fps · %.1f Mbps · %dx%d · tap to stop", "%.0f fps · %.1f Mbps · %dx%d · 탭하면 멈춰요"),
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
            UvcSource u = activeUvc;
            activeUvc = null;
            if (u != null) u.clearPreview();
            showPreview(false);
            Dvr d = dvr;
            dvr = null;
            if (d != null) d.stop();
            videoCard.refresh();
            if (mrSession != null) mrSession.release();
            releaseMulticast();
            releaseScreen();              // free screen capture + its service if this was a screen-mirror session
            mrSession = null;
            lockPickers(false);
            showMr();
            if ("Stopped.".equals(why)) gogglesStep.set(Step.IDLE, T.s("Goggles", "고글"), T.s("Stopped. Tap to connect again.", "멈췄어요. 탭해서 다시 연결하세요."));
            else gogglesStep.set(Step.ERROR, T.s("Goggles", "고글"), why);
        });
    }

    @Override protected void onDestroy() {
        if (bridge != null) bridge.stop();
        releaseScreen();
        unregisterReceiver(receiver);
        super.onDestroy();
    }
}
