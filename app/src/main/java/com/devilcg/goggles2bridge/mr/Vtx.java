// SPDX-License-Identifier: GPL-3.0-or-later
// Analog 5.8 GHz video channels and who flies on which in a Wi-Fi race: every pilot's channel is shared with the
// others, and every phone works out the same plan from the same rule, so two pilots never end up on one channel.
// Sets for 2 to 6 pilots keep their spacing and intermodulation (IMD) low (Oscar Liang's group sets; IMD6C);
// 7 and 8 pilots use the whole Raceband. Pure Java (unit-tested).
package com.devilcg.goggles2bridge.mr;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class Vtx {
    public static final String[] BANDS = {"R", "F", "E", "A", "B"};
    static final int[][] MHZ = {
            {5658, 5695, 5732, 5769, 5806, 5843, 5880, 5917},     // R  Raceband
            {5740, 5760, 5780, 5800, 5820, 5840, 5860, 5880},     // F  Fatshark / NexWave
            {5705, 5685, 5665, 5645, 5885, 5905, 5925, 5945},     // E  Boscam E
            {5865, 5845, 5825, 5805, 5785, 5765, 5745, 5725},     // A  Boscam A
            {5733, 5752, 5771, 5790, 5809, 5828, 5847, 5866}};    // B  Boscam B

    /** Channel code: band * 8 + channel - 1 + 1 (0 = not set). */
    public static int code(int band, int ch) { return band * 8 + ch; }

    public static int code(String name) {
        if (name == null || name.length() < 2) return 0;
        int b = java.util.Arrays.asList(BANDS).indexOf(name.substring(0, 1).toUpperCase(java.util.Locale.ROOT));
        try {
            int ch = Integer.parseInt(name.substring(1));
            return b < 0 || ch < 1 || ch > 8 ? 0 : code(b, ch);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static String name(int code) { return code <= 0 || code > 40 ? "–" : BANDS[(code - 1) / 8] + ((code - 1) % 8 + 1); }

    public static int mhz(int code) { return code <= 0 || code > 40 ? 0 : MHZ[(code - 1) / 8][(code - 1) % 8]; }

    /** Every channel in band order (R1 … B8). */
    public static List<Integer> all() {
        List<Integer> l = new ArrayList<>();
        for (int c = 1; c <= 40; c++) l.add(c);
        return l;
    }

    static final String[][] SETS = {
            {"R1"},
            {"R1", "R8"},
            {"R1", "R4", "R8"},
            {"R1", "R3", "R6", "R8"},
            {"R1", "R2", "F2", "F4", "E5"},
            {"R1", "R2", "F2", "F4", "F8", "R8"},                 // IMD6C
            {"R1", "R2", "R3", "R4", "R5", "R6", "R7"},
            {"R1", "R2", "R3", "R4", "R5", "R6", "R7", "R8"}};

    /** The channels for {@code n} pilots. */
    public static int[] set(int n) {
        String[] s = SETS[Math.max(0, Math.min(SETS.length, n) - 1)];
        int[] c = new int[s.length];
        for (int i = 0; i < s.length; i++) c[i] = code(s[i]);
        return c;
    }

    /** A channel for each pilot ({@code ids} in any order, {@code current} their channels, 0 = unknown): pilots already
     *  on a channel of the set keep it, the others take the free ones by id. Same answer on every phone. */
    public static int[] plan(int[] ids, int[] current) {
        int n = ids.length;
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Integer.compare(ids[a], ids[b]));
        int[] set = set(n), out = new int[n];
        Set<Integer> taken = new HashSet<>();
        for (int i : order) {                                   // keep: same channel (or same frequency) in the set
            for (int c : set)
                if (!taken.contains(c) && current[i] > 0 && mhz(c) == mhz(current[i])) { out[i] = c; taken.add(c); break; }
        }
        for (int i : order) {
            if (out[i] != 0) continue;
            for (int c : set) if (!taken.contains(c)) { out[i] = c; taken.add(c); break; }
            if (out[i] == 0) out[i] = current[i];               // more pilots than channels: nothing better to give
        }
        return out;
    }

    /** Two channels that would spoil each other's picture (closer than 25 MHz). */
    public static boolean clash(int a, int b) { return a > 0 && b > 0 && Math.abs(mhz(a) - mhz(b)) < 25; }
}
