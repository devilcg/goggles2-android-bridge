// SPDX-License-Identifier: GPL-3.0-or-later
// The phase 1 test picture: a moving bar, a frame counter and a millisecond clock (the same clock as the phone
// screen: photograph both to read the delay), drawn on the encoder's input surface.
package com.devilcg.goggles2bridge;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.Surface;
import java.util.Locale;

final class PatternSource implements VideoEncoder.Source {
    private volatile boolean running;
    private Thread drawer;

    @Override public void start(Surface target, int width, int height, int fps, VideoEncoder.Sink errors) {
        running = true;
        drawer = new Thread(() -> draw(target, width, height, fps), "pattern");
        drawer.start();
    }

    @Override public String describe() { return "test picture"; }

    @Override public void stop() {
        running = false;
        try { if (drawer != null) drawer.join(500); } catch (InterruptedException ignored) { }
    }

    private void draw(Surface surface, int w, int h, int fps) {
        Paint bg = new Paint(), bar = new Paint(), text = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(Color.rgb(16, 16, 16));
        bar.setColor(Color.rgb(240, 142, 69));
        text.setColor(Color.WHITE);
        text.setTextSize(150);
        text.setTextAlign(Paint.Align.CENTER);
        small.setColor(Color.rgb(255, 220, 80));
        small.setTextSize(56);
        small.setTextAlign(Paint.Align.CENTER);
        long clock0 = MainActivity.CLOCK_START, start = SystemClock.elapsedRealtime(), n = 0, period = 1000 / fps;
        while (running) {
            long t = SystemClock.elapsedRealtime();
            Canvas c;
            try { c = surface.lockHardwareCanvas(); } catch (RuntimeException e) { break; }
            c.drawRect(0, 0, w, h, bg);
            float x = (n * 16) % w;
            c.drawRect(x, 0, x + 60, h, bar);
            c.drawText(String.format(Locale.US, "%d.%03d s", (t - clock0) / 1000, (t - clock0) % 1000), w / 2f, h / 2f, text);
            c.drawText("frame " + n + "   goggles2-android-bridge test picture", w / 2f, h / 2f + 120, small);
            try { surface.unlockCanvasAndPost(c); } catch (RuntimeException e) { break; }
            n++;
            long sleep = start + n * period - SystemClock.elapsedRealtime();
            if (sleep > 0) SystemClock.sleep(sleep);
        }
    }
}
