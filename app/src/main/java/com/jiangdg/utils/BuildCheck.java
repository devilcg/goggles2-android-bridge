package com.jiangdg.utils;

import android.os.Build;

/**
 * Restores a class that is REFERENCED by com.jiangdg.usb.USBMonitor but is MISSING from the
 * bundled libs/libuvc-3.2.9.aar (see HandlerThreadHandler for context / crash.log).
 *
 * API matched exactly to what USBMonitor's bytecode invokes (verified with javap):
 *   isAndroid5:()Z   isLollipop:()Z   isMarshmallow:()Z
 * Semantics mirror jiangdg AndroidUSBCamera / serenegiant (Apache-2.0): a plain SDK_INT check
 * against the matching API level. Only the used surface is reconstructed.
 */
public final class BuildCheck {

    private BuildCheck() {}

    private static boolean check(final int apiLevel) {
        return Build.VERSION.SDK_INT >= apiLevel;
    }

    public static boolean isLollipop() {     // Android 5.0, API 21
        return check(Build.VERSION_CODES.LOLLIPOP);
    }

    public static boolean isAndroid5() {     // alias used by USBMonitor
        return isLollipop();
    }

    public static boolean isMarshmallow() {  // Android 6.0, API 23
        return check(Build.VERSION_CODES.M);
    }
}
