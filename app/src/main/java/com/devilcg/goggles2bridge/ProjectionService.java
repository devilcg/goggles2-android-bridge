// SPDX-License-Identifier: GPL-3.0-or-later
// A tiny foreground service of type mediaProjection. Android 14+ requires one to be running before the app may
// call MediaProjectionManager.getMediaProjection() and create a screen-capture VirtualDisplay. It does nothing but
// hold the foreground notification while the phone screen is mirrored to the goggles; MainActivity obtains and owns
// the projection once this is foreground (the onForeground runnable), and stops the service when the session ends.
package com.devilcg.goggles2bridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

public final class ProjectionService extends Service {
    private static final String CHANNEL = "screen_mirror";
    private static final int NOTE_ID = 42;
    /** Run on the main thread once the service is foreground: MainActivity gets the projection here (correct order). */
    static volatile Runnable onForeground;

    static void start(Context ctx, Runnable onForeground) {
        ProjectionService.onForeground = onForeground;
        Intent i = new Intent(ctx, ProjectionService.class);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    static void stop(Context ctx) {
        onForeground = null;
        ctx.stopService(new Intent(ctx, ProjectionService.class));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,
                    T.s("Screen mirror", "화면 미러링"), NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle("Goggles Bridge")
                .setContentText(T.s("Mirroring the screen to the goggles", "화면을 고글로 미러링 중"))
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else
            startForeground(NOTE_ID, n);
        Runnable r = onForeground;
        if (r != null) new Handler(Looper.getMainLooper()).post(r);
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
