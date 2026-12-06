// SPDX-License-Identifier: GPL-3.0-or-later
// Everything about the MR gates in one place. On the main screen: a card with an on/off switch and the course in
// short. Tapped: a full screen with the course cards, the mode, the course tools and the settings; while sending,
// what is useful in flight (restart, marker map, lens, the Wi-Fi race and sound) comes first.
package com.devilcg.goggles2bridge;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.devilcg.goggles2bridge.mr.Course;
import com.devilcg.goggles2bridge.mr.CourseLoader;
import com.devilcg.goggles2bridge.mr.CourseThumb;
import com.devilcg.goggles2bridge.mr.Game;
import com.devilcg.goggles2bridge.mr.Lobby;
import com.devilcg.goggles2bridge.mr.MarkerMap;
import com.devilcg.goggles2bridge.mr.MrSession;
import com.devilcg.goggles2bridge.mr.Vtx;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class MrScreen {
    static final int BG = 0xFF0E0E10, CARD = 0xFF18181C, CARD2 = 0xFF24242A, LINE = 0xFF222228, TEXT = 0xFFF4F2EF,
            MUTED = 0xFF8F8C95, ORANGE = 0xFFF08E45, GREEN = 0xFF3DDC97, RED = 0xFFFF5C6C, INK = 0xFF1A0E04;

    static final int[] MODE_LAPS = {0, 3, 5, -1};

    static String modeName(int laps) {
        switch (laps) {
            case 0: return T.s("Practice", "연습");
            case -1: return T.s("Time attack", "타임어택");
            default: return T.f("Race · %d", "레이스 · %d랩", laps);
        }
    }

    static String modeLine(int laps) {
        switch (laps) {
            case 0: return T.s("Free laps against the clock and your ghost.", "시간을 재며 자유롭게 랩을 돌아요. 베스트 랩은 고스트가 돼요.");
            case -1: return T.s("20 s on the clock, every gate adds 3 s. How far can you go?",
                    "20초에서 시작, 게이트마다 +3초. 얼마나 멀리 갈 수 있을까요?");
            default: return T.f("Hold at the start, 3-2-1 GO, %d laps. Races together on Wi-Fi.",
                    "출발점에서 대기 → 3·2·1 GO → %d랩. 와이파이로 같이 레이스해요.", laps);
        }
    }

    private final MainActivity a;
    private Dialog dlg;
    private LinearLayout body;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView liveStatus;
    private LinearLayout pilotList;
    private String pilotKey = "";
    private boolean mapping, calibrating;

    // main-screen card
    private View card;
    private Switch cardSwitch;
    private CourseThumb cardThumb;
    private TextView cardTitle, cardHint;
    private LinearLayout cardPills;
    private boolean quiet;

    MrScreen(MainActivity a) { this.a = a; }

    private int dp(float v) { return a.dp(v); }

    // ---------------------------------------------------------------- the card on the main screen

    View card() {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(ripple(round(CARD, 22, 0x553A2A1C)));
        c.setOnClickListener(v -> open());

        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = text("MR", 14, INK, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(round(ORANGE, 50, 0));
        head.addView(badge, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView title = text(T.s("MR gates", "MR 게이트"), 19, TEXT, true);
        title.setPadding(dp(14), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cardSwitch = toggle(a.mrOn(), on -> {
            if (quiet) return;
            if (a.isLive()) { a.tell("Stop the goggles to turn the MR gates on or off.", "MR 게이트 켜기/끄기는 고글 송출을 멈춘 뒤에 할 수 있어요."); refresh(); return; }
            a.setMrOn(on);
            if (on && a.mrCourse() == null) open();
        });
        head.addView(cardSwitch);
        c.addView(head);

        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, 0);
        cardThumb = new CourseThumb(a);
        row.addView(cardThumb, new LinearLayout.LayoutParams(dp(112), dp(72)));
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(14), 0, 0, 0);
        cardTitle = text("", 15, TEXT, true);
        cardTitle.setMaxLines(2);
        cardTitle.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(cardTitle);
        cardPills = new LinearLayout(a);
        cardPills.setOrientation(LinearLayout.VERTICAL);
        texts.addView(cardPills);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c.addView(row);
        cardHint = text("", 12, MUTED, false);
        cardHint.setPadding(0, dp(10), 0, 0);
        c.addView(cardHint);
        card = c;
        refresh();
        return c;
    }

    /** Brings the card (and the open screen) up to date. */
    void refresh() {
        if (card == null) return;
        quiet = true;
        cardSwitch.setChecked(a.mrOn());
        quiet = false;
        String name = a.mrCourse();
        Course c = name == null ? null : load(name);
        cardThumb.setCourse(a.mrOn() ? c : null);
        cardThumb.setAlpha(a.mrOn() ? 1f : 0.35f);
        cardPills.removeAllViews();
        if (!a.mrOn() || c == null) {
            cardTitle.setText(T.s("Off", "꺼짐"));
            cardTitle.setTextColor(MUTED);
            addPillRow(cardPills, new String[]{T.s("Virtual gates on printed markers", "인쇄한 마커 위에 가상 게이트")}, new int[]{0});
            cardHint.setText(T.s("Tap to pick a course ›", "탭해서 코스 고르기 ›"));
        } else {
            cardTitle.setText((CourseLoader.isMine(name) ? "★ " : "") + c.title);
            cardTitle.setTextColor(TEXT);
            List<String> p = new ArrayList<>();
            List<Integer> k = new ArrayList<>();
            p.add(modeName(a.mrLaps())); k.add(1);
            int st = com.devilcg.goggles2bridge.mr.Stars.count(c, a.records(name).bestLap());
            int lv = com.devilcg.goggles2bridge.mr.Stars.level(name);
            if (lv >= 0 || st > 0) { p.add((lv >= 0 ? T.f("Lv %d ", "%d레벨 ", lv + 1) : "") + com.devilcg.goggles2bridge.mr.Stars.text(st)); k.add(1); }
            if (!c.obstacles().isEmpty()) { p.add(T.f("⚠ %d obstacles", "⚠ 장애물 %d", c.obstacles().size())); k.add(1); }
            if (a.mapped(name) > 0) { p.add(T.s("Map measured", "맵 실측")); k.add(2); }
            if (a.lensCalibrated()) { p.add(T.s("Lens ✓", "렌즈 ✓")); k.add(2); }
            if (a.prefs().getBoolean("mrMulti", false)) { p.add(T.s("Wi-Fi race", "와이파이 레이스")); k.add(2); }
            int[] kk = new int[k.size()];
            for (int i = 0; i < kk.length; i++) kk[i] = k.get(i);
            addPillRow(cardPills, p.toArray(new String[0]), kk);
            cardHint.setText(a.isLive() ? T.s("● Live · tap for restart, marker map, lens, Wi-Fi race ›",
                    "● 송출 중 · 탭: 재시작, 마커 맵, 렌즈, 와이파이 레이스 ›")
                    : a.isTestPicture() ? T.s("Not drawn on the test picture: use a camera or the receiver.",
                    "테스트 화면에는 안 그려져요. 카메라나 수신기를 쓰세요.")
                    : T.s("Tap to change course, mode and settings ›", "탭해서 코스·모드·설정 바꾸기 ›"));
        }
        cardHint.setTextColor(a.isLive() ? GREEN : MUTED);
        if (dlg != null && dlg.isShowing()) render();
    }

    // ---------------------------------------------------------------- the full screen

    void open() {
        if (dlg != null && dlg.isShowing()) { render(); return; }
        dlg = new Dialog(a, android.R.style.Theme_Black_NoTitleBar);
        ScrollView sc = new ScrollView(a);
        sc.setBackgroundColor(BG);
        sc.setFillViewport(true);
        body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(6), 0, dp(32));
        sc.addView(body);
        sc.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets bars = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        dlg.setContentView(sc);
        dlg.setOnDismissListener(d -> { ui.removeCallbacksAndMessages(null); refresh(); });
        render();
        dlg.show();
        tick();
    }

    private void tick() {
        ui.postDelayed(() -> {
            if (dlg == null || !dlg.isShowing()) return;
            MrSession ms = a.session();
            boolean m = ms != null && ms.mapping(), cal = ms != null && ms.calibrating();
            String key = pilotsKey(ms) + (ms == null ? "" : "|" + ms.game.placingType() + ":" + ms.game.course().version);
            if (m != mapping || cal != calibrating || !key.equals(pilotKey)) render();      // a state changed: redraw
            else updateLive();
            tick();
        }, 500);
    }

    private void render() {
        body.removeAllViews();
        MrSession ms = a.session();
        boolean live = a.isLive() && ms != null;
        mapping = ms != null && ms.mapping();
        calibrating = ms != null && ms.calibrating();
        pilotKey = pilotsKey(ms) + (ms == null ? "" : "|" + ms.game.placingType() + ":" + ms.game.course().version);

        // top bar
        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(8), dp(8), dp(18), dp(4));
        TextView back = text("‹", 30, MUTED, false);
        back.setGravity(Gravity.CENTER);
        back.setBackground(ripple(round(BG, 50, 0)));
        back.setOnClickListener(v -> dlg.dismiss());
        top.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        top.addView(text(T.s("MR gates", "MR 게이트"), 22, TEXT, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch on = toggle(a.mrOn(), v -> {
            if (a.isLive()) { a.tell("Stop the goggles to turn the MR gates on or off.", "MR 게이트 켜기/끄기는 고글 송출을 멈춘 뒤에 할 수 있어요."); render(); return; }
            a.setMrOn(v);
            render();
        });
        top.addView(on);
        body.addView(top);

        if (live) renderLive(ms); else renderSetup();
    }

    // ---- before sending

    private void renderSetup() {
        boolean on = a.mrOn();
        if (!on) {
            LinearLayout e = box();
            e.addView(text(T.s("Virtual race gates in the goggles", "고글 속에 가상 레이스 게이트"), 17, TEXT, true));
            TextView t = text(T.s("Print the course markers, lay them on the floor and pick a course below: the gates, a racing line, "
                    + "laps, a ghost and sound come into the drone's picture.",
                    "코스 마커를 인쇄해 바닥에 놓고 아래에서 코스를 고르세요. 드론 화면에 게이트·레이싱 라인·랩 타임·고스트·사운드가 나와요."), 13, MUTED, false);
            t.setPadding(0, dp(6), 0, 0);
            t.setLineSpacing(dp(2), 1f);
            e.addView(t);
            body.addView(e, margins(18, 10, 18, 0));
        }

        section(T.s("Course", "코스"));
        boolean camp = a.prefs().getBoolean("mrCampaign", true);
        LinearLayout tabs = new LinearLayout(a);
        tabs.setPadding(dp(18), 0, dp(18), dp(10));
        for (int i = 0; i < 2; i++) {
            final boolean c = i == 0;
            boolean sel = c == camp;
            TextView t = text(c ? T.s("🏆 Campaign", "🏆 캠페인") : T.s("All courses", "전체 코스"), 14, sel ? INK : 0xFFCFCDD4, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(10), dp(9), dp(10), dp(9));
            t.setBackground(ripple(round(sel ? ORANGE : CARD, 18, 0)));
            t.setOnClickListener(v -> { a.prefs().edit().putBoolean("mrCampaign", c).apply(); render(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            tabs.addView(t, lp);
        }
        body.addView(tabs);
        if (camp) campaign(on);
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(a);
        row.setPadding(dp(18), 0, dp(10), 0);
        hs.addView(row);
        List<String> names;
        try { names = CourseLoader.names(a); } catch (Exception ex) { names = new ArrayList<>(); }
        View sel = null;
        for (String n : names) {
            Course c = load(n);
            if (c == null) continue;
            boolean picked = on && n.equals(a.mrCourse());
            View v = courseCard(n, c, picked);
            if (picked) sel = v;
            row.addView(v);
        }
        row.addView(newCard());
        if (!camp) body.addView(hs);
        final View s = sel;
        if (s != null && !camp) hs.post(() -> hs.smoothScrollTo(Math.max(0, s.getLeft() - dp(18)), 0));

        Course cur = on && a.mrCourse() != null ? load(a.mrCourse()) : null;
        if (cur != null) {
            String info = cur.level + (cur.level.isEmpty() ? "" : " · ") + T.f("%d gates · %d markers %.0f cm", "게이트 %d개 · 마커 %d개 %.0fcm",
                    cur.gates().size(), cur.markerList().size(), cur.markerList().isEmpty() ? 0 : cur.markerList().get(0).size * 100);
            TextView ti = text(info + (cur.note.isEmpty() ? "" : "\n" + cur.note), 12, MUTED, false);
            ti.setLineSpacing(dp(2), 1f);
            ti.setPadding(dp(20), dp(10), dp(20), 0);
            body.addView(ti);
        }

        section(T.s("Mode", "모드"));
        LinearLayout chips = new LinearLayout(a);
        chips.setOrientation(LinearLayout.VERTICAL);
        chips.setPadding(dp(18), 0, dp(18), 0);
        LinearLayout r1 = new LinearLayout(a), r2 = new LinearLayout(a);
        for (int i = 0; i < MODE_LAPS.length; i++) {
            final int laps = MODE_LAPS[i];
            boolean picked = a.mrLaps() == laps;
            TextView chip = text((laps < 0 ? "⏱ " : "") + modeName(laps), 14, picked ? INK : 0xFFCFCDD4, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(14), dp(10), dp(14), dp(10));
            chip.setBackground(ripple(round(picked ? ORANGE : CARD, 20, 0)));
            chip.setOnClickListener(v -> { a.setMode(laps); render(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = i % 2 == 0 ? dp(8) : 0;
            (i < 2 ? r1 : r2).addView(chip, lp);
        }
        chips.addView(r1);
        chips.addView(r2, margins(0, 8, 0, 0));
        body.addView(chips);
        TextView ml = text(modeLine(a.mrLaps()), 12, MUTED, false);
        ml.setPadding(dp(20), dp(8), dp(20), 0);
        body.addView(ml);

        section(T.s("This course", "이 코스"));
        String n = a.mrCourse();
        boolean has = on && n != null;
        LinearLayout tiles = new LinearLayout(a);
        tiles.setPadding(dp(18), 0, dp(18), 0);
        tile(tiles, "✎", has && CourseLoader.isMine(n) ? T.s("Edit", "편집") : T.s("Edit copy", "복사 편집"), has, () -> { dlg.dismiss(); a.editCourse(n); });
        tile(tiles, "🏆", T.s("Records", "기록"), has, () -> a.showBoard(n, a.records(n)));
        tile(tiles, "📡", T.s("Send", "보내기"), has && CourseLoader.isMine(n), () -> a.sendCourse(n));
        tile(tiles, "📥", T.s("Receive", "받기"), true, () -> a.receiveCourses(this::render));
        tile(tiles, "🖨", T.s("Print", "인쇄"), has, () -> printMenu(n));
        body.addView(tiles);
        if (has && !CourseLoader.isMine(n)) hint(T.s("Built-in courses are on every phone: only your own ★ courses need sending.",
                "기본 코스는 모든 폰에 있어서, 보내기는 내가 만든 ★ 코스만 돼요."));

        section(T.s("Settings", "설정"));
        LinearLayout list = list();
        switchRow(list, "🎵", T.s("Music", "배경 음악"), T.s("Chiptune, faster on the final lap", "8비트 BGM, 마지막 랩엔 빨라져요"),
                a.prefs().getBoolean("mrMusic", true), v -> a.prefs().edit().putBoolean("mrMusic", v).apply());
        switchRow(list, "🔔", T.s("Sound effects", "효과음"), T.s("Countdown, gates, coins, fanfares", "카운트다운·게이트·코인·팡파레"),
                a.prefs().getBoolean("mrEffects", true), v -> a.prefs().edit().putBoolean("mrEffects", v).apply());
        switchRow(list, "📶", T.s("Race together on Wi-Fi", "와이파이 같이 레이스"),
                T.s("Same Wi-Fi or hotspot, same course and mode", "같은 와이파이·핫스팟, 같은 코스·모드끼리"),
                a.prefs().getBoolean("mrMulti", false), v -> a.prefs().edit().putBoolean("mrMulti", v).apply());
        navRow(list, "🪪", T.s("Pilot name", "파일럿 이름"), a.pilotName(), () -> a.askPilotName(null, this::render));
        navRow(list, "📻", T.s("My VTX channel", "내 VTX 채널"), channelLine(), () -> channelPicker(null));
        navRow(list, "🔭", T.s("Lens", "렌즈"), lensLine(), this::lensSetup);
        navRow(list, "🗺", T.s("Marker map", "마커 맵"), mapLine(), this::mapSetup);
        body.addView(list, margins(18, 0, 18, 0));
        hint(T.s("Lens calibration and the marker map are done while sending: open this screen then.",
                "렌즈 보정과 마커 맵 측정은 송출 중에 해요. 그때 이 화면을 열어 주세요."));
    }

    // ---- while sending

    private void renderLive(MrSession ms) {
        LinearLayout h = new LinearLayout(a);
        h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(dp(16), dp(14), dp(16), dp(16));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF1D2B22, 0xFF13201A});
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), 0xFF2F5C45);
        h.setBackground(bg);
        TextView lt = text("●  " + T.s("LIVE IN THE GOGGLES", "고글에 송출 중"), 12, GREEN, true);
        lt.setLetterSpacing(0.1f);
        h.addView(lt);
        Course c = ms.game.course();
        h.addView(text(c.title + " · " + modeName(a.mrLaps()), 18, TEXT, true), margins(0, 6, 0, 0));
        liveStatus = text("", 13, 0xFF9FB8A9, false);
        h.addView(liveStatus, margins(0, 2, 0, 0));
        LinearLayout btns = new LinearLayout(a);
        if (mapping) {
            bigButton(btns, T.s("✓ Finish map", "✓ 측정 완료"), true, () -> { ms.finishMapping(); render(); });
            bigButton(btns, T.s("Cancel", "취소"), false, () -> { ms.cancelMapping(); a.tell("Marker map cancelled.", "마커 맵 측정을 취소했어요."); render(); });
        } else if (calibrating) {
            bigButton(btns, T.s("Stop calibration", "보정 중단"), false, () -> { ms.cancelCalibration(); render(); });
        } else {
            bigButton(btns, "↻ " + (a.mrLaps() > 0 ? T.s("Restart race", "레이스 재시작") : T.s("Restart", "다시 시작")), true, () -> {
                ms.restart();
                a.tell("Restarted.", "다시 시작했어요.");
            });
            bigButton(btns, "🗺 " + T.s("Map", "맵 측정"), false, () -> {
                ms.startMapping();
                a.tell("Marker map: walk the room slowly with two or more markers in view at a time.",
                        "마커 맵 측정: 마커가 2개 이상 같이 보이게 방을 천천히 돌아 주세요.");
                render();
            });
            bigButton(btns, "🔭 " + T.s("Lens", "렌즈"), false, () -> {
                ms.startCalibration();
                a.tell("Lens calibration: show the printed ChArUco board from many angles (15 views).",
                        "렌즈 보정: 인쇄한 ChArUco 보드를 여러 각도에서 보여 주세요(15장면).");
                render();
            });
        }
        h.addView(btns, margins(0, 12, 0, 0));
        if (mapping || calibrating) {
            TextView w = text(mapping ? T.s("Walk slowly so two or more markers are in view together. It saves itself once every marker is joined.",
                    "마커가 2개 이상 같이 보이게 천천히 움직이세요. 모든 마커가 연결되면 자동 저장돼요.")
                    : T.s("Show the board near and far, centre and edges. The goggles count the views.",
                    "보드를 가까이·멀리, 가운데·가장자리로 보여 주세요. 고글에 장면 수가 나와요."), 12, 0xFF9FB8A9, false);
            w.setPadding(0, dp(10), 0, 0);
            h.addView(w);
        }
        body.addView(h, margins(18, 6, 18, 0));
        updateLive();

        placeSection(ms);

        section(T.s("Wi-Fi race", "와이파이 레이스"));
        LinearLayout list = list();
        Lobby lobby = ms.lobby();
        switchRow(list, "📶", T.s("Race together", "같이 레이스"), lobby == null ? T.s("Off", "꺼짐")
                        : T.f("%d pilots on this course", "이 코스에 %d명", lobby.rivals(now()).size() + 1),
                lobby != null, v -> { if (v) a.joinMulti(ms); else a.leaveMulti(ms); render(); });
        navRow(list, "🪪", T.s("Pilot name", "파일럿 이름"), a.pilotName(), () -> a.askPilotName(ms, this::render));
        navRow(list, "📻", T.s("My VTX channel", "내 VTX 채널"), channelLine(), () -> channelPicker(ms));
        channelAdvice(ms);
        pilotList = list;
        if (pilotListPending != null) {
            View div = new View(a);
            div.setBackgroundColor(LINE);
            list.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            list.addView(pilotListPending);
            pilotListPending = null;
        }
        pilotFixed = list.getChildCount();
        body.addView(list, margins(18, 0, 18, 0));
        updatePilots(ms);

        section(T.s("Sound", "사운드"));
        LinearLayout snd = list();
        switchRow(snd, "🎵", T.s("Music", "배경 음악"), null, ms.sfx.musicOn, v -> {
            ms.sfx.musicOn = v;
            a.prefs().edit().putBoolean("mrMusic", v).apply();
        });
        switchRow(snd, "🔔", T.s("Sound effects", "효과음"), null, ms.sfx.effectsOn, v -> {
            ms.sfx.effectsOn = v;
            a.prefs().edit().putBoolean("mrEffects", v).apply();
        });
        body.addView(snd, margins(18, 0, 18, 0));

        section(T.s("This course", "이 코스"));
        String n = a.mrCourse();
        LinearLayout tiles = new LinearLayout(a);
        tiles.setPadding(dp(18), 0, dp(18), 0);
        tile(tiles, "🏆", T.s("Records", "기록"), true, () -> a.showBoard(n, ms.game.records()));
        tile(tiles, "🗺", T.s("Forget map", "맵 지우기"), a.mapped(n) > 0, () -> a.forgetMap(ms, this::render));
        tile(tiles, "🔭", T.s("Forget lens", "렌즈 초기화"), a.lensCalibrated(), () -> a.forgetLens(this::render));
        tile(tiles, "🖨", T.s("Print", "인쇄"), true, () -> printMenu(n));
        body.addView(tiles);
        hint(T.s("Course and mode change after stopping the goggles.", "코스와 모드는 고글 송출을 멈춘 뒤에 바꿀 수 있어요."));
    }

    private void updateLive() {
        MrSession ms = a.session();
        if (liveStatus == null || ms == null || !a.isLive()) return;
        double t = now();
        Game.Snapshot s = ms.game.snapshot(t);
        List<String> p = new ArrayList<>();
        if (mapping) p.add(T.s("Measuring the marker map…", "마커 맵 측정 중…"));
        else if (calibrating) p.add(T.s("Calibrating the lens…", "렌즈 보정 중…"));
        else {
            p.add(s.pose == null ? T.s("Markers not in view", "마커 안 보임") : T.s("Tracking", "추적 중"));
            if (s.arcade) p.add(Double.isNaN(s.timeLeft) ? T.s("fly through the start", "출발 게이트 통과") : T.f("%.0f s left", "%.0f초 남음", s.timeLeft));
            else if (s.raceLaps > 0) p.add(s.phase == Game.Phase.RACING ? T.f("Lap %d/%d", "%d/%d랩", Math.max(1, s.lap), s.raceLaps)
                    : s.phase == Game.Phase.FINISHED ? T.s("Finished", "완주") : T.s("Waiting at the start", "출발 대기"));
            else if (s.started) p.add(T.f("Lap %d", "%d랩", s.lap));
            if (!Double.isNaN(s.best)) p.add(T.f("best %.2f", "베스트 %.2f", s.best));
            Lobby l = ms.lobby();
            int place = l == null ? 0 : l.place(t);
            if (place > 0 && s.phase == Game.Phase.RACING) p.add(T.f("%s of %d", "%2$d명 중 %1$s", ordinal(place), l.rivals(t).size() + 1));
            if (s.gyro) p.add("GYRO");
            if (s.score > 0) p.add(T.f("%,d pts", "%,d점", s.score));
        }
        liveStatus.setText(TextUtils.join(" · ", p));
        updatePilots(ms);
    }

    private void updatePilots(MrSession ms) {
        if (pilotList == null) return;
        while (pilotList.getChildCount() > pilotFixed) pilotList.removeViewAt(pilotFixed);
        Lobby l = ms.lobby();
        if (l == null) return;
        double t = now();
        List<Lobby.Pilot> st = l.standings(t);
        if (st.size() < 2) {
            TextView w = text(T.s("Waiting for other pilots… (same Wi-Fi, same course and mode)", "다른 파일럿을 기다리는 중… (같은 와이파이·코스·모드)"),
                    13, MUTED, false);
            w.setPadding(dp(14), dp(12), dp(14), dp(12));
            pilotList.addView(w);
            return;
        }
        for (int i = 0; i < st.size(); i++) {
            Lobby.Pilot p = st.get(i);
            LinearLayout r = new LinearLayout(a);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(14), dp(11), dp(14), dp(11));
            View dot = new View(a);
            dot.setBackground(round(Lobby.COLOURS[p.colour], 10, 0));
            r.addView(dot, new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView nm = text(p == l.me ? p.name + T.s(" (you)", " (나)") : p.name, 15, TEXT, p == l.me);
            nm.setPadding(dp(12), 0, 0, 0);
            r.addView(nm, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            String tail = p.finished() ? String.format(Locale.US, "%.2f", p.total) : p.ready ? T.s("ready", "준비") : p.racing() ? T.f("lap %d", "%d랩", Math.max(1, p.lap)) : "";
            boolean clash = p != l.me && Vtx.clash(p.channel, l.me.channel);
            TextView ch = text("📻 " + Vtx.name(p.channel) + "  ", 13, clash ? RED : MUTED, clash);
            r.addView(ch);
            r.addView(text((i + 1) + ". " + tail, 13, MUTED, false));
            pilotList.addView(r);
        }
    }

    private String pilotsKey(MrSession ms) {
        Lobby l = ms == null ? null : ms.lobby();
        if (l == null) return "-";
        StringBuilder b = new StringBuilder();
        for (Lobby.Pilot p : l.heard(now())) b.append(p.id).append(':').append(p.channel).append(',');
        b.append(l.me.channel);
        return b.toString();
    }

    // ---- campaign

    /** Ten room levels on the same four markers: stars, targets, locks. */
    private void campaign(boolean on) {
        String[] lv = com.devilcg.goggles2bridge.mr.Stars.CAMPAIGN;
        int[] stars = new int[lv.length];
        Course[] cs = new Course[lv.length];
        int total = 0;
        for (int i = 0; i < lv.length; i++) {
            cs[i] = load(lv[i]);
            if (cs[i] == null) continue;
            stars[i] = com.devilcg.goggles2bridge.mr.Stars.count(cs[i], a.records(lv[i]).bestLap());
            total += stars[i];
        }
        LinearLayout box = list();
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(14), dp(12), dp(14), dp(10));
        head.addView(text(T.f("Room campaign  ·  ⭐ %d / %d", "방 캠페인  ·  ⭐ %d / %d", total, lv.length * 3), 16, TEXT, true));
        TextView h = text(T.s("All levels use the same four 20 cm markers (print them once). One star for a lap, two and three for the target times. "
                        + "A level opens with a star on the one before.",
                "모든 레벨이 같은 20cm 마커 4장을 써요(한 번만 인쇄). 한 바퀴 돌면 별 1개, 목표 시간 안이면 2·3개. 앞 레벨에서 별을 따면 다음 레벨이 열려요."),
                12, MUTED, false);
        h.setLineSpacing(dp(2), 1f);
        h.setPadding(0, dp(4), 0, 0);
        head.addView(h);
        box.addView(head);
        for (int i = 0; i < lv.length; i++) {
            if (cs[i] == null) continue;
            final String name = lv[i];
            final Course c = cs[i];
            boolean open = com.devilcg.goggles2bridge.mr.Stars.open(i, stars), picked = on && name.equals(a.mrCourse());
            View div = new View(a);
            div.setBackgroundColor(LINE);
            box.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
            LinearLayout r = new LinearLayout(a);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(12), dp(10), dp(14), dp(10));
            if (picked) r.setBackgroundColor(0xFF221A14);
            TextView num = text(open ? String.valueOf(i + 1) : "🔒", 14, picked ? INK : open ? TEXT : MUTED, true);
            num.setGravity(Gravity.CENTER);
            num.setBackground(round(picked ? ORANGE : CARD2, 50, 0));
            r.addView(num, new LinearLayout.LayoutParams(dp(32), dp(32)));
            CourseThumb th = new CourseThumb(a);
            th.setCourse(c);
            th.setAlpha(open ? 1f : 0.35f);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(dp(64), dp(42));
            tl.leftMargin = dp(10);
            r.addView(th, tl);
            LinearLayout tx = new LinearLayout(a);
            tx.setOrientation(LinearLayout.VERTICAL);
            tx.setPadding(dp(12), 0, dp(6), 0);
            String obs = c.obstacles().isEmpty() ? "" : "  ⚠" + c.obstacles().size();
            tx.addView(text(c.title + obs, 14, open ? TEXT : MUTED, true));
            double[] g = com.devilcg.goggles2bridge.mr.Stars.goals(c);
            tx.addView(text(open ? T.f("★★ %.1f s  ·  ★★★ %.1f s", "★★ %.1f초  ·  ★★★ %.1f초", g[1], g[0])
                    : T.f("Earn ★ on level %d to open", "%d레벨에서 별을 따면 열려요", i), 11, MUTED, false));
            r.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            r.addView(text(com.devilcg.goggles2bridge.mr.Stars.text(stars[i]), 16, stars[i] > 0 ? 0xFFFFD166 : 0xFF4A4A52, true));
            if (open) {
                r.setBackground(ripple(picked ? new android.graphics.drawable.ColorDrawable(0xFF221A14) : null));
                r.setOnClickListener(v -> { a.pickCourse(name); render(); });
            } else {
                r.setOnClickListener(v -> a.tell("Earn a star on the level before to open this one.", "앞 레벨에서 별을 1개 따면 열려요."));
            }
            box.addView(r);
        }
        body.addView(box, margins(18, 0, 18, 0));
    }

    // ---- placing gates by hovering

    private String placeType = "ring";

    /** Gates and obstacles dropped where the drone hovers: the pilot keeps both hands on the sticks. */
    private void placeSection(MrSession ms) {
        String on = ms.game.placingType();
        section(T.s("Place gates by hovering", "호버링으로 게이트 놓기"));
        LinearLayout box = box();
        TextView hint = text(on == null
                ? T.s("Pick a gate or an obstacle, tap Start, then fly: hover still for 2 s and it drops right there, facing where the drone faces, at its height.",
                "게이트나 장애물을 고르고 시작을 누른 뒤 날아요. 2초 동안 가만히 떠 있으면 그 자리에, 드론이 보는 방향과 높이로 놓여요.")
                : T.f("Placing: %s · %d placed. Hover still 2 s to drop the next one (move 60 cm away first).",
                "놓는 중: %s · %d개. 다음 것은 60cm 이상 옮긴 뒤 2초 호버링.", MainActivity.typeLabel(on), ms.game.snapshot(now()).placed),
                13, on == null ? MUTED : GREEN, on != null);
        hint.setLineSpacing(dp(2), 1f);
        box.addView(hint);
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(a);
        chips.setPadding(0, dp(10), 0, dp(4));
        List<String> types = new ArrayList<>(java.util.Arrays.asList(com.devilcg.goggles2bridge.mr.CourseDraft.TYPES));
        types.addAll(java.util.Arrays.asList(com.devilcg.goggles2bridge.mr.Obstacle.TYPES));
        String cur = on != null ? on : placeType;
        for (String t : types) {
            boolean sel = t.equals(cur), obs = com.devilcg.goggles2bridge.mr.CourseDraft.isObstacle(t);
            TextView c = text((obs ? "⚠ " : "") + MainActivity.typeLabel(t), 13, sel ? INK : TEXT, true);
            c.setPadding(dp(12), dp(8), dp(12), dp(8));
            c.setBackground(ripple(round(sel ? (obs ? RED : ORANGE) : CARD2, 16, 0)));
            c.setOnClickListener(v -> {
                placeType = t;
                if (ms.game.placingType() != null) ms.game.placing(t);
                render();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            chips.addView(c, lp);
        }
        hs.addView(chips);
        box.addView(hs);
        LinearLayout b1 = new LinearLayout(a);
        bigButton(b1, on == null ? T.s("📍 Start", "📍 시작") : T.s("■ Stop", "■ 멈춤"), on == null, () -> {
            ms.game.placing(ms.game.placingType() == null ? placeType : null);
            render();
        });
        bigButton(b1, T.s("↶ Undo", "↶ 되돌리기"), false, () -> {
            if (!ms.game.undoPlaced()) a.tell("Nothing placed to take back.", "되돌릴 게 없어요.");
            render();
        });
        bigButton(b1, T.s("💾 Save", "💾 저장"), false, () -> a.savePlaced(ms, this::render));
        box.addView(b1, margins(0, 8, 0, 0));
        TextView clear = text(T.s("Start from scratch: clear every gate", "처음부터: 게이트 전부 지우기"), 13, RED, false);
        clear.setPadding(0, dp(12), 0, 0);
        clear.setOnClickListener(v -> new android.app.AlertDialog.Builder(a)
                .setTitle(T.s("Clear every gate?", "게이트를 전부 지울까요?"))
                .setMessage(T.s("The markers stay. The first gate you place next is the start / finish. Nothing is saved until you tap Save.",
                        "마커는 그대로예요. 다음에 놓는 첫 게이트가 출발·결승이 돼요. 저장을 누르기 전에는 파일이 바뀌지 않아요."))
                .setPositiveButton(T.s("Clear", "지우기"), (d, w) -> { ms.game.course().clearGates(); render(); })
                .setNegativeButton(T.s("Cancel", "취소"), null).show());
        box.addView(clear);
        body.addView(box, margins(18, 0, 18, 0));
    }

    // ---- printing

    /** Markers of the course at true size (with how many pages), or the lens board. */
    private void printMenu(String name) {
        Course c = name == null ? null : load(name);
        if (c == null) return;
        if (!MrSession.loadOpenCv()) { a.tell("Printing needs OpenCV, which this phone's CPU lacks.", "이 폰 CPU에서는 OpenCV가 없어 인쇄할 수 없어요."); return; }
        int n = c.markerList().size();
        int[] ids = new int[n];
        double[] sz = new double[n];
        java.util.TreeSet<Integer> cm = new java.util.TreeSet<>();
        for (int i = 0; i < n; i++) { ids[i] = c.markerList().get(i).id; sz[i] = c.markerList().get(i).size; cm.add((int) Math.round(sz[i] * 100)); }
        int pages = new com.devilcg.goggles2bridge.mr.PrintPlan(ids, sz, 210, 297).pages.size();
        StringBuilder sizes = new StringBuilder();
        for (int v : cm) sizes.append(sizes.length() == 0 ? "" : " / ").append(v).append(" cm");
        StringBuilder idList = new StringBuilder();
        for (int i = 0; i < n; i++) idList.append(i == 0 ? "#" : ", #").append(ids[i]);
        String msg = T.f("%d markers (%s) · black square %s · %d A4 pages.\n\n"
                        + "• Print at 100%% / actual size (not \"fit to page\"); each page has a 10 cm ruler to check.\n"
                        + "• Matte paper, laid flat (foam board is best). Keep the white edge.\n"
                        + "• Markers bigger than A4 come in pieces: cut on the dashed lines and tape in order.\n"
                        + "• Place them roughly as on the course map, then measure the marker map.",
                "마커 %d장 (%s) · 검은 사각형 %s · A4 %d쪽\n\n"
                        + "• 100%%(실제 크기)로 인쇄하세요. \"페이지에 맞춤\"은 끄기. 쪽마다 10cm 자가 있어요.\n"
                        + "• 무광 종이, 평평하게(폼보드가 제일 좋아요). 흰 테두리는 자르지 마세요.\n"
                        + "• A4보다 큰 마커는 조각으로 나와요. 점선대로 잘라 순서대로 붙이세요.\n"
                        + "• 코스 지도 보고 대충 놓은 뒤 마커 맵을 측정하면 돼요.",
                n, idList, sizes, pages);
        new android.app.AlertDialog.Builder(a)
                .setTitle(T.s("🖨 Print · ", "🖨 인쇄 · ") + c.title)
                .setMessage(msg)
                .setPositiveButton(T.s("Print markers", "마커 인쇄"), (d, w) -> com.devilcg.goggles2bridge.mr.MarkerPrint.markers(a, c))
                .setNeutralButton(T.s("Lens board", "렌즈 보정 보드"), (d, w) -> com.devilcg.goggles2bridge.mr.MarkerPrint.lensBoard(a))
                .setNegativeButton(T.s("Cancel", "취소"), null)
                .show();
    }

    // ---- video channels

    private String channelLine() {
        int c = Vtx.code(a.prefs().getString("vtx", ""));
        return c == 0 ? T.s("Not set · tell the others which channel you fly", "설정 안 함 · 다른 파일럿에게 내 채널 알리기")
                : Vtx.name(c) + " · " + Vtx.mhz(c) + " MHz";
    }

    /** The VTX channel grid (bands x 8) and the channel sets for 2 to 8 pilots. */
    private void channelPicker(MrSession ms) {
        LinearLayout v = new LinearLayout(a);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(16), dp(8), dp(16), dp(8));
        int cur = Vtx.code(a.prefs().getString("vtx", ""));
        final android.app.AlertDialog[] dlg = new android.app.AlertDialog[1];
        for (int b = 0; b < Vtx.BANDS.length; b++) {
            LinearLayout row = new LinearLayout(a);
            for (int ch = 1; ch <= 8; ch++) {
                final int code = Vtx.code(b, ch);
                TextView t = text(Vtx.name(code), 13, code == cur ? INK : TEXT, true);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, dp(9), 0, dp(9));
                t.setBackground(ripple(round(code == cur ? ORANGE : CARD2, 8, 0)));
                t.setOnClickListener(x -> { setChannel(code, ms); if (dlg[0] != null) dlg[0].dismiss(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.setMargins(dp(2), dp(2), dp(2), dp(2));
                row.addView(t, lp);
            }
            v.addView(row);
        }
        StringBuilder g = new StringBuilder(T.s("Good channel sets (low interference):\n", "간섭이 적은 채널 조합:\n"));
        for (int n = 2; n <= 8; n++) {
            g.append(T.f("%d pilots: ", "%d명: ", n));
            int[] set = Vtx.set(n);
            for (int i = 0; i < set.length; i++) g.append(i == 0 ? "" : " ").append(Vtx.name(set[i]));
            g.append('\n');
        }
        g.append(T.s("In a Wi-Fi race the app gives everyone a channel from these sets.", "와이파이 레이스에서는 앱이 이 조합으로 채널을 나눠 줘요."));
        TextView guide = text(g.toString(), 12, MUTED, false);
        guide.setLineSpacing(dp(2), 1f);
        guide.setPadding(dp(4), dp(12), dp(4), 0);
        v.addView(guide);
        ScrollView sv = new ScrollView(a);
        sv.addView(v);
        dlg[0] = new android.app.AlertDialog.Builder(a)
                .setTitle(T.s("📻 My VTX channel", "📻 내 VTX 채널"))
                .setView(sv)
                .setNeutralButton(T.s("Not set", "설정 안 함"), (d, w) -> setChannel(0, ms))
                .setNegativeButton(T.s("Cancel", "취소"), null)
                .show();
    }

    private void setChannel(int code, MrSession ms) {
        a.prefs().edit().putString("vtx", code == 0 ? "" : Vtx.name(code)).apply();
        if (ms != null) ms.setChannel(code);
        render();
    }

    /** In a Wi-Fi race: the channel the plan gives this pilot, and who would spoil whose picture. */
    private void channelAdvice(MrSession ms) {
        Lobby l = ms.lobby();
        if (l == null || l.heard(now()).isEmpty()) return;
        List<Lobby.Pilot> all = l.channelPlan(now(), new int[0]);
        int[] plan = new int[all.size()];
        l.channelPlan(now(), plan);
        int mine = plan[0];
        if (mine == 0 || Vtx.mhz(mine) == Vtx.mhz(l.me.channel)) {
            if (l.me.channel != 0 && l.clashes(now()).isEmpty()) {
                TextView ok = text(T.f("✓ Channels are clear: you fly %s.", "✓ 채널 겹침 없음: 나는 %s.", Vtx.name(l.me.channel)), 13, GREEN, true);
                ok.setPadding(dp(14), dp(10), dp(14), dp(10));
                pilotListPending = ok;
            }
            return;
        }
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        box.setBackgroundColor(0x33FF5C6C);
        StringBuilder who = new StringBuilder();
        for (int i = 1; i < all.size(); i++)
            who.append(i == 1 ? "" : ", ").append(all.get(i).name).append(' ').append(Vtx.name(plan[i]));
        box.addView(text(l.me.channel == 0
                ? T.f("📻 Fly on %s (set your VTX and receiver)", "📻 %s 채널로 날아요 (VTX와 수신기 맞추기)", Vtx.name(mine))
                : T.f("⚠ Change %s → %s: your channel is too close to another pilot", "⚠ %s → %s 로 바꾸세요: 다른 파일럿과 채널이 가까워요",
                        Vtx.name(l.me.channel), Vtx.name(mine)), 14, TEXT, true));
        TextView w = text(T.s("Plan: ", "배정: ") + who, 12, MUTED, false);
        w.setPadding(0, dp(4), 0, dp(8));
        box.addView(w);
        TextView b = text(T.f("I switched to %s", "%s 로 바꿨어요", Vtx.name(mine)), 14, INK, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        b.setBackground(ripple(round(ORANGE, 12, 0)));
        b.setOnClickListener(x -> setChannel(mine, ms));
        box.addView(b);
        pilotListPending = box;
    }

    private View pilotListPending;
    private int pilotFixed;

    // ---- setup rows

    private String lensLine() {
        return a.lensCalibrated() ? T.s("Calibrated for this video source", "이 영상 소스에 맞춰 보정됨")
                : T.s("Not calibrated: field of view ", "보정 안 됨 · 화각 ") + a.lensName();
    }

    private String mapLine() {
        String n = a.mrCourse();
        int m = n == null ? 0 : a.mapped(n);
        return m > 0 ? T.f("Measured · %d markers", "실측됨 · 마커 %d개", m) : T.s("Course plan (not measured)", "설계 위치 (실측 안 함)");
    }

    private void lensSetup() {
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(a)
                .setTitle(T.s("Lens", "렌즈"))
                .setMessage(T.s("Calibrating the lens makes the gates sit exactly on the markers, even with wide FPV lenses. Print docs/charuco-board.png, "
                        + "start sending, open MR gates and tap 🔭 Lens, then show the board from many angles.",
                        "렌즈를 보정하면 광각 FPV 렌즈에서도 게이트가 마커에 딱 맞아요. docs/charuco-board.png를 인쇄하고, 송출을 시작한 뒤 "
                        + "MR 게이트 화면에서 🔭 렌즈를 누르고 보드를 여러 각도로 보여 주세요."))
                .setPositiveButton("OK", null);
        if (a.lensCalibrated()) b.setNeutralButton(T.s("Forget calibration", "보정 지우기"), (d, w) -> a.forgetLens(this::render));
        b.show();
    }

    private void mapSetup() {
        String n = a.mrCourse();
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(a)
                .setTitle(T.s("Marker map", "마커 맵"))
                .setMessage(T.s("No tape measure needed: stick the markers down roughly, start sending, open MR gates and tap 🗺 Map, then walk the room "
                        + "with two or more markers in view. The gates then sit on the markers where they really are. Extra markers (other ids) widen the tracked area.",
                        "줄자는 필요 없어요. 마커를 대충 붙이고 송출을 시작한 뒤 MR 게이트 화면에서 🗺 맵 측정을 누르고, 마커가 2개 이상 보이게 "
                        + "방을 돌아 주세요. 게이트가 실제 마커 위치에 맞춰져요. 다른 번호의 마커를 더 붙이면 추적 범위가 넓어져요."))
                .setPositiveButton("OK", null);
        if (n != null && a.mapped(n) > 0) b.setNeutralButton(T.s("Forget the map", "맵 지우기"), (d, w) -> a.forgetMap(null, this::render));
        b.show();
    }

    // ---------------------------------------------------------------- pieces

    private View courseCard(String name, Course c, boolean picked) {
        LinearLayout v = new LinearLayout(a);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(dp(10), dp(10), dp(10), dp(12));
        v.setBackground(ripple(round(picked ? 0xFF221A14 : CARD, 18, picked ? ORANGE : 0)));
        CourseThumb th = new CourseThumb(a);
        th.setCourse(c);
        v.addView(th, new LinearLayout.LayoutParams(dp(136), dp(80)));
        TextView t = text((CourseLoader.isMine(name) ? "★ " : "") + c.title, 14, TEXT, true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, dp(8), 0, 0);
        v.addView(t, new LinearLayout.LayoutParams(dp(136), ViewGroup.LayoutParams.WRAP_CONTENT));
        String lvl = CourseLoader.isMine(name) ? T.s("Mine", "내 코스") : c.level;
        v.addView(text(lvl + " · " + T.f("%d gates", "게이트 %d", c.gates().size()), 11, picked ? ORANGE : MUTED, false));
        v.setOnClickListener(x -> { a.pickCourse(name); render(); });
        v.setOnLongClickListener(x -> { courseMenu(name, c); return true; });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(10);
        v.setLayoutParams(lp);
        return v;
    }

    private void courseMenu(String name, Course c) {
        boolean mine = CourseLoader.isMine(name);
        List<String> items = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        items.add(mine ? T.s("✎ Edit", "✎ 편집") : T.s("✎ Edit a copy", "✎ 복사해서 편집"));
        acts.add(() -> { dlg.dismiss(); a.editCourse(name); });
        items.add(T.s("🖨 Print markers", "🖨 마커 인쇄"));
        acts.add(() -> printMenu(name));
        items.add(T.s("🏆 Records", "🏆 기록"));
        acts.add(() -> a.showBoard(name, a.records(name)));
        if (mine) {
            items.add(T.s("📡 Send to phones nearby", "📡 근처 폰에 보내기"));
            acts.add(() -> a.sendCourse(name));
            items.add(T.s("🗑 Delete", "🗑 삭제"));
            acts.add(() -> a.deleteCourse(name, c.title, this::render));
        }
        new android.app.AlertDialog.Builder(a).setTitle(c.title)
                .setItems(items.toArray(new String[0]), (d, w) -> acts.get(w).run()).show();
    }

    private View newCard() {
        LinearLayout v = new LinearLayout(a);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(18));
        g.setStroke(dp(2), 0xFF3A3A42, dp(6), dp(5));
        v.setBackground(ripple(g));
        v.addView(text("＋", 32, ORANGE, false));
        v.addView(text(T.s("New course", "새 코스"), 14, ORANGE, true));
        v.setOnClickListener(x -> { dlg.dismiss(); a.newCourse(); });
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(150), dp(140)));
        return v;
    }

    private void section(String s) {
        TextView t = text(s.toUpperCase(Locale.ROOT), 12, MUTED, true);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(20), dp(22), dp(20), dp(10));
        body.addView(t);
    }

    private void hint(String s) {
        TextView t = text(s, 12, MUTED, false);
        t.setLineSpacing(dp(2), 1f);
        t.setPadding(dp(20), dp(10), dp(20), 0);
        body.addView(t);
    }

    private void tile(LinearLayout row, String icon, String label, boolean enabled, Runnable r) {
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(4), dp(12), dp(4), dp(12));
        t.setBackground(ripple(round(CARD, 16, 0)));
        t.addView(text(icon, 22, TEXT, false));
        TextView l = text(label, 12, 0xFFCFCDD4, false);
        l.setGravity(Gravity.CENTER);
        l.setPadding(0, dp(6), 0, 0);
        t.addView(l);
        t.setAlpha(enabled ? 1f : 0.35f);
        if (enabled) t.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) lp.leftMargin = dp(8);
        row.addView(t, lp);
    }

    private LinearLayout box() {
        LinearLayout b = new LinearLayout(a);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(16), dp(14), dp(16), dp(16));
        b.setBackground(round(CARD, 18, 0x553A2A1C));
        return b;
    }

    private LinearLayout list() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(CARD, 18, 0));
        l.setClipToOutline(true);
        return l;
    }

    private LinearLayout rowBase(LinearLayout list, String icon, String title, String sub) {
        if (list.getChildCount() > 0) {
            View div = new View(a);
            div.setBackgroundColor(LINE);
            list.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(12), dp(14), dp(12));
        r.setMinimumHeight(dp(60));
        TextView ic = text(icon, 16, TEXT, false);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(round(CARD2, 10, 0));
        r.addView(ic, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout tx = new LinearLayout(a);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(12), 0, dp(8), 0);
        tx.addView(text(title, 15, TEXT, false));
        if (sub != null) {
            TextView s = text(sub, 12, MUTED, false);
            s.setPadding(0, dp(2), 0, 0);
            tx.addView(s);
        }
        r.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        list.addView(r);
        return r;
    }

    interface Bool { void set(boolean v); }

    private void switchRow(LinearLayout list, String icon, String title, String sub, boolean on, Bool b) {
        LinearLayout r = rowBase(list, icon, title, sub);
        Switch s = toggle(on, b);
        r.addView(s);
        r.setOnClickListener(v -> s.toggle());
    }

    private void navRow(LinearLayout list, String icon, String title, String sub, Runnable click) {
        LinearLayout r = rowBase(list, icon, title, sub);
        r.addView(text("›", 22, MUTED, false));
        r.setBackground(ripple(null));
        r.setOnClickListener(v -> click.run());
    }

    private void bigButton(LinearLayout row, String label, boolean primary, Runnable r) {
        TextView b = text(label, 14, primary ? INK : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(6), dp(13), dp(6), dp(13));
        b.setMaxLines(2);
        b.setBackground(ripple(round(primary ? ORANGE : CARD2, 14, 0)));
        b.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) lp.leftMargin = dp(8);
        row.addView(b, lp);
    }

    private Switch toggle(boolean on, Bool b) {
        Switch s = new Switch(a);
        s.setChecked(on);
        s.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{Color.WHITE, 0xFFCFCDD4}));
        s.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{GREEN, 0xFF3A3A42}));
        s.setOnCheckedChangeListener((v, c) -> b.set(c));
        return s;
    }

    private void addPillRow(LinearLayout parent, String[] labels, int[] kinds) {
        LinearLayout row = null;
        int width = 0;
        for (int i = 0; i < labels.length; i++) {
            if (row == null || width > 18) {
                row = new LinearLayout(a);
                parent.addView(row);
                width = 0;
            }
            int k = kinds[i];
            TextView p = text(labels[i], 12, k == 1 ? ORANGE : k == 2 ? GREEN : MUTED, k != 0);
            if (k != 0) {
                p.setPadding(dp(9), dp(3), dp(9), dp(3));
                p.setBackground(round(k == 1 ? 0xFF2A1C10 : 0xFF173025, 10, 0));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(5);
            lp.rightMargin = dp(6);
            row.addView(p, lp);
            width += labels[i].length();
        }
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    private GradientDrawable round(int color, int r, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        if (stroke != 0) g.setStroke(dp(stroke == ORANGE ? 2 : 1), stroke);
        return g;
    }

    private RippleDrawable ripple(android.graphics.drawable.Drawable d) {
        return new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), d, d == null ? new android.graphics.drawable.ColorDrawable(Color.WHITE) : null);
    }

    private LinearLayout.LayoutParams margins(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(l), dp(t), dp(r), dp(b));
        return lp;
    }

    private Course load(String n) {
        try { return CourseLoader.load(a, n); } catch (Exception e) { return null; }
    }

    private static double now() { return SystemClock.elapsedRealtimeNanos() / 1e9; }

    static String ordinal(int n) {
        if (T.ko()) return n + "위";
        return n + (n % 100 >= 11 && n % 100 <= 13 ? "th" : n % 10 == 1 ? "st" : n % 10 == 2 ? "nd" : n % 10 == 3 ? "rd" : "th");
    }
}
