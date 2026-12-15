package com.jiangdg.utils;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

/**
 * Restores a class that is REFERENCED by com.jiangdg.usb.USBMonitor but is MISSING from the
 * bundled libs/libuvc-3.2.9.aar (that AAR was copied without com/jiangdg/utils/HandlerThreadHandler
 * or BuildCheck, so USBMonitor.<init> hit NoClassDefFoundError at runtime — see crash.log).
 *
 * API matched exactly to what USBMonitor's bytecode invokes (verified with javap):
 *   com/jiangdg/utils/HandlerThreadHandler.createHandler:(Ljava/lang/String;)Lcom/jiangdg/utils/HandlerThreadHandler;
 * Behaviour mirrors jiangdg AndroidUSBCamera / serenegiant UVCCamera (Apache-2.0): a Handler
 * backed by its own HandlerThread looper. Only the used surface is reconstructed.
 */
public final class HandlerThreadHandler extends Handler {

    public static HandlerThreadHandler createHandler(final String name) {
        final HandlerThread thread = new HandlerThread(name);
        thread.start();
        return new HandlerThreadHandler(thread.getLooper());
    }

    public static HandlerThreadHandler createHandler() {
        return createHandler(HandlerThreadHandler.class.getSimpleName());
    }

    private HandlerThreadHandler(final Looper looper) {
        super(looper);
    }
}
