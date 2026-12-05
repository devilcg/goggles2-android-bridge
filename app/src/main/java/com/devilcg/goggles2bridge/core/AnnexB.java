// SPDX-License-Identifier: GPL-3.0-or-later
// Small helpers for H.264 Annex-B access units (start code 00 00 01 or 00 00 00 01).
package com.devilcg.goggles2bridge.core;

public final class AnnexB {
    private AnnexB() {}

    public static final int NAL_SLICE = 1, NAL_IDR = 5, NAL_SEI = 6, NAL_SPS = 7, NAL_PPS = 8, NAL_AUD = 9;

    /** True when the access unit holds an IDR slice (NAL type 5). */
    public static boolean isIdr(byte[] au) { return has(au, NAL_IDR); }

    public static boolean has(byte[] au, int type) {
        for (int i = 0; i + 3 < au.length; i++) {
            if (au[i] == 0 && au[i + 1] == 0 && au[i + 2] == 1 && (au[i + 3] & 0x1F) == type) return true;
        }
        return false;
    }

    /** A keyframe with the codec configuration (SPS + PPS) in front, as the goggles' decoder needs it; other
     *  access units, and keyframes that already carry an SPS, come back unchanged. */
    public static byte[] withConfig(byte[] au, byte[] config) {
        if (config == null || config.length == 0 || !isIdr(au) || has(au, NAL_SPS)) return au;
        byte[] out = new byte[config.length + au.length];
        System.arraycopy(config, 0, out, 0, config.length);
        System.arraycopy(au, 0, out, config.length, au.length);
        return out;
    }
}
