package com.devilcg.goggles2bridge;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Last-resort crash logger. Installs a default uncaught-exception handler that writes the
 * stack trace (plus app/device info) to a file before the process dies, then chains the
 * previous handler so Android still shows and kills the app as usual.
 *
 * The file lives in the app's external files dir (no storage permission needed):
 *   /Android/data/com.devilcg.goggles2bridge/files/crash.log
 * Pull it with `adb pull`, or read it in-app: MainActivity surfaces it on the next launch.
 *
 * Why this exists: begin()/connect run guarded (try/catch), but an exception on a worker
 * thread (encoder, USB read, muxer) is not caught there and kills the app with no trace in
 * the UI. This captures exactly that.
 */
final class Crash {
    private Crash() {}

    private static final String FILE = "crash.log";

    private static File file(Context ctx) {
        File dir = ctx.getExternalFilesDir(null);
        return new File(dir != null ? dir : ctx.getFilesDir(), FILE);
    }

    /** Call once, as early as possible (first line of onCreate). */
    static void install(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        final File f = file(app);
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try (PrintWriter w = new PrintWriter(new FileWriter(f, false))) {
                w.println("time: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
                w.println("thread: " + t.getName());
                w.println("app: " + appVersion(app));
                w.println("device: " + Build.MANUFACTURER + " " + Build.MODEL
                        + " / Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")");
                w.println();
                e.printStackTrace(w);
            } catch (Throwable ignored) {
                // never let the crash handler itself throw
            }
            if (prev != null) prev.uncaughtException(t, e);   // keep the normal OS crash behaviour
        });
    }

    /** The saved crash text (first ~80 lines), or null if there is none. Does not delete it. */
    static String readLast(Context ctx) {
        File f = file(ctx.getApplicationContext());
        if (!f.isFile()) return null;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            StringBuilder b = new StringBuilder();
            String line;
            int n = 0;
            while ((line = r.readLine()) != null && n++ < 80) b.append(line).append('\n');
            String s = b.toString().trim();
            return s.isEmpty() ? null : s;
        } catch (Throwable e) {
            return null;
        }
    }

    /** Absolute path of the crash file, to show the user where to find it. */
    static String path(Context ctx) {
        return file(ctx.getApplicationContext()).getAbsolutePath();
    }

    /** Remove the saved crash (e.g. after the user has read it). */
    static void clear(Context ctx) {
        try { file(ctx.getApplicationContext()).delete(); } catch (Throwable ignored) { }
    }

    private static String appVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName + " (" + pi.versionCode + ")";
        } catch (Throwable e) {
            return "?";
        }
    }
}
