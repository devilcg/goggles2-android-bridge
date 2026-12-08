// SPDX-License-Identifier: GPL-3.0-or-later
// The main screen's "Recording & picture" card: the phone DVR (record now, or every flight), how the 4:3 analog
// picture fills the goggles, the no-video warning and the latency (measured on the phone, and a guide for the rest).
package com.devilcg.goggles2bridge;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;

final class VideoCard {
    static final int CARD = 0xFF18181C, CARD2 = 0xFF24242A, TEXT = 0xFFF4F2EF, MUTED = 0xFF8F8C95, ORANGE = 0xFFF08E45,
            GREEN = 0xFF3DDC97, RED = 0xFFFF5C6C, INK = 0xFF1A0E04;

    private final MainActivity a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView rec, recLine, warn, latency;
    private final TextView[] shapes = new TextView[3], looks = new TextView[4];
    volatile double pipelineMs = Double.NaN;
    private String lastSaved;

    VideoCard(MainActivity a) { this.a = a; }

    private int dp(float v) { return a.dp(v); }

    View build() {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(round(CARD, 22));
        TextView title = text(T.s("Recording & picture", "녹화 · 화면"), 17, TEXT, true);
        c.addView(title);

        // record
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(12), 0, 0);
        rec = text("●  REC", 15, Color.WHITE, true);
        rec.setGravity(Gravity.CENTER);
        rec.setPadding(dp(16), dp(10), dp(16), dp(10));
        rec.setOnClickListener(v -> toggleRec());
        r.addView(rec);
        recLine = text("", 13, MUTED, false);
        recLine.setPadding(dp(12), 0, 0, 0);
        r.addView(recLine, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c.addView(r);
        LinearLayout auto = new LinearLayout(a);
        auto.setGravity(Gravity.CENTER_VERTICAL);
        auto.setPadding(0, dp(8), 0, 0);
        auto.addView(text(T.s("Record every flight", "송출할 때마다 자동 녹화"), 14, TEXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(a);
        sw.setChecked(a.prefs().getBoolean("autoRec", false));
        sw.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{Color.WHITE, 0xFFCFCDD4}));
        sw.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{GREEN, 0xFF3A3A42}));
        sw.setOnCheckedChangeListener((v, on) -> a.prefs().edit().putBoolean("autoRec", on).apply());
        auto.addView(sw);
        c.addView(auto);

        // picture shape
        TextView sh = text(T.s("Picture in the goggles", "고글 화면 비율"), 12, MUTED, true);
        sh.setPadding(0, dp(14), 0, dp(8));
        c.addView(sh);
        LinearLayout chips = new LinearLayout(a);
        String[] labels = {T.s("4:3 original", "4:3 원본"), T.s("16:9 stretch", "16:9 늘리기"), T.s("16:9 fill", "16:9 채우기")};
        for (int i = 0; i < 3; i++) {
            final int k = i;
            TextView t = text(labels[i], 13, TEXT, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(4), dp(9), dp(4), dp(9));
            t.setOnClickListener(v -> setShape(k));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            chips.addView(t, lp);
            shapes[i] = t;
        }
        c.addView(chips);
        TextView shHint = text(T.s("Analog video is 4:3. Stretch fills the goggles (wider look); fill crops top and bottom. Changes apply at once.",
                "아날로그 영상은 4:3이에요. 늘리기는 고글을 꽉 채우고(옆으로 넓어 보임), 채우기는 위아래를 잘라요. 바로 적용돼요."), 11, MUTED, false);
        shHint.setPadding(0, dp(6), 0, 0);
        c.addView(shHint);

        // picture clean-up
        TextView lk = text(T.s("Picture clean-up", "화질 개선"), 12, MUTED, true);
        lk.setPadding(0, dp(14), 0, dp(8));
        c.addView(lk);
        LinearLayout lchips = new LinearLayout(a);
        String[] llabels = {T.s("Original", "원본"), T.s("Clean", "깨끗하게"), T.s("Sharp", "선명하게"), T.s("Vivid", "생생하게")};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            TextView t = text(llabels[i], 13, TEXT, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(4), dp(9), dp(4), dp(9));
            t.setOnClickListener(v -> setLook(k));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            lchips.addView(t, lp);
            looks[i] = t;
        }
        c.addView(lchips);
        TextView lkHint = text(T.s("On the phone's GPU, no delay added: Clean takes out analog snow and line flicker and keeps edges; Sharp adds crisper edges; Vivid adds a little contrast and colour. Changes apply at once, the DVR records it too.",
                "폰 GPU로 처리해 지연이 늘지 않아요. 깨끗하게: 아날로그 노이즈·줄 떨림을 줄이고 윤곽은 살려요. 선명하게: 윤곽을 또렷하게. 생생하게: 대비와 색을 조금 더. 바로 적용되고 DVR에도 그대로 녹화돼요."), 11, MUTED, false);
        lkHint.setPadding(0, dp(6), 0, 0);
        c.addView(lkHint);

        // no-video warning and latency
        warn = text("", 13, RED, true);
        warn.setPadding(0, dp(10), 0, 0);
        warn.setVisibility(View.GONE);
        c.addView(warn);
        latency = text("", 14, TEXT, false);
        latency.setPadding(0, dp(12), 0, dp(2));
        latency.setOnClickListener(v -> latencyGuide());
        c.addView(latency);

        GlScaler.aspect = a.prefs().getInt("aspect", 0);
        GlScaler.enhance = Math.max(0, Math.min(3, a.prefs().getInt("enhance", 0)));
        refresh();
        tick();
        return c;
    }

    private void setShape(int k) {
        GlScaler.aspect = k;
        a.prefs().edit().putInt("aspect", k).apply();
        refresh();
    }

    private void setLook(int k) {
        GlScaler.enhance = k;
        a.prefs().edit().putInt("enhance", k).apply();
        refresh();
    }

    private void toggleRec() {
        Dvr d = a.dvr();
        if (d == null) {
            a.tell("Recording starts while sending to the goggles: connect them first (or turn on Record every flight).",
                    "녹화는 고글로 송출하는 동안 돼요. 먼저 고글을 연결하세요(또는 자동 녹화를 켜 두세요).");
            return;
        }
        if (d.recording()) d.stop(); else d.start();
        refresh();
    }

    void saved(String name, double secs) {
        lastSaved = String.format(Locale.US, T.s("Saved %s (%d:%02d) in Movies/AERORUSH", "%s 저장 (%d:%02d) · 갤러리 Movies/AERORUSH"),
                name, (int) secs / 60, (int) secs % 60);
        ui.post(this::refresh);
    }

    void refresh() {
        if (rec == null) return;
        Dvr d = a.dvr();
        boolean live = a.isLive(), on = d != null && d.recording();
        GradientDrawable g = round(on ? RED : live ? CARD2 : CARD2, 20);
        rec.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), g, null));
        rec.setText(on ? "■  STOP" : "●  REC");
        rec.setTextColor(on ? Color.WHITE : live ? RED : MUTED);
        if (on) {
            double s = d.seconds();
            recLine.setText(String.format(Locale.US, T.s("Recording %d:%02d · what the goggles show", "녹화 중 %d:%02d · 고글 화면 그대로"), (int) s / 60, (int) s % 60));
            recLine.setTextColor(RED);
        } else {
            recLine.setText(lastSaved != null ? lastSaved : live ? T.s("Tap to record what the goggles show (gates and OSD included).",
                    "탭하면 고글 화면(게이트·OSD 포함)을 녹화해요.") : T.s("Available while sending.", "송출 중에 쓸 수 있어요."));
            recLine.setTextColor(lastSaved != null ? GREEN : MUTED);
        }
        for (int i = 0; i < 3; i++) {
            boolean sel = GlScaler.aspect == i;
            shapes[i].setBackground(round(sel ? ORANGE : CARD2, 16));
            shapes[i].setTextColor(sel ? INK : TEXT);
        }
        for (int i = 0; i < 4; i++) {
            boolean sel = GlScaler.enhance == i;
            looks[i].setBackground(round(sel ? ORANGE : CARD2, 16));
            looks[i].setTextColor(sel ? INK : TEXT);
        }
        boolean lost = live && GlScaler.signalLost;
        warn.setVisibility(lost ? View.VISIBLE : View.GONE);
        warn.setText(T.s("⚠ No video from the drone: VTX on? Same channel? In range?", "⚠ 드론 영상 없음: VTX 켜짐? 같은 채널? 거리?"));
        latency.setText("⏱  " + (live && !Double.isNaN(pipelineMs)
                ? T.f("Phone latency %.0f ms (picture in → goggles USB) ›", "폰 지연 %.0f ms (영상 입력 → 고글 USB) ›", pipelineMs)
                : T.s("Latency test ›", "지연 측정 ›")));
    }

    private void tick() {
        ui.postDelayed(() -> { refresh(); tick(); }, 500);
    }

    // ---------------------------------------------------------------- latency

    private void latencyGuide() {
        String phone = Double.isNaN(pipelineMs) ? T.s("not measured yet (start sending)", "아직 없음 (송출을 시작하세요)")
                : String.format(Locale.US, "%.0f ms", pipelineMs);
        String msg = T.f("Measured on the phone: %s\\nfrom a picture arriving to its frame leaving for the goggles (drawing, MR gates, encoding, USB).\\n\\n"
                        + "The whole delay (glass to glass) also has the VTX, the receiver and the goggles' screen. To measure it:\\n"
                        + "1. Developer panel (⚙) → Picture: Test. Start sending.\\n"
                        + "2. Tap Show the clock below and hold this phone next to the goggles' lens.\\n"
                        + "3. Take a photo of both with another phone: the clock in the goggles is behind the phone's clock by the delay.\\n"
                        + "Take 3–5 photos and use the middle value.",
                "폰에서 측정: %s\\n영상이 들어와서 고글로 나가기까지(그리기·MR 게이트·인코딩·USB).\\n\\n"
                        + "전체 지연(글래스 투 글래스)에는 VTX, 수신기, 고글 화면도 들어가요. 재는 법:\\n"
                        + "1. 개발자 패널(⚙) → Picture: Test로 바꾸고 송출 시작.\\n"
                        + "2. 아래 시계 보기를 누르고 이 폰을 고글 렌즈 옆에 둬요.\\n"
                        + "3. 다른 폰으로 둘을 같이 찍어요. 고글 속 시계가 폰 시계보다 늦은 만큼이 지연이에요.\\n"
                        + "3~5장 찍어 가운데 값을 쓰세요.", phone);
        new AlertDialog.Builder(a)
                .setTitle(T.s("⏱ Latency", "⏱ 지연 측정"))
                .setMessage(msg)
                .setPositiveButton(T.s("Show the clock", "시계 보기"), (d, w) -> bigClock())
                .setNegativeButton("OK", null)
                .show();
    }

    /** A full-screen clock (the same clock as the test picture) to photograph next to the goggles. */
    private void bigClock() {
        Dialog d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        TextView t = text("0.000", 96, 0xFFFFD54F, true);
        t.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        t.setGravity(Gravity.CENTER);
        t.setBackgroundColor(Color.BLACK);
        t.setOnClickListener(v -> d.dismiss());
        d.setContentView(t);
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            long ms = SystemClock.elapsedRealtime() - MainActivity.CLOCK_START;
            t.setText(String.format(Locale.US, "%d.%03d", ms / 1000, ms % 1000));
            if (d.isShowing()) t.postOnAnimation(step[0]);
        };
        d.show();
        t.postOnAnimation(step[0]);
    }

    // ---------------------------------------------------------------- pieces

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    private GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }
}
