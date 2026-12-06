// SPDX-License-Identifier: GPL-3.0-or-later
// Stars for a course and the campaign that strings ten room courses together (all on the same four printed 20 cm
// markers, so one print serves every level). One star for any lap, two under the silver time, three under the gold
// time; a level opens with one star on the level before. Times come from the course file ("goals") or from the length
// of its racing line and its obstacles. Pure Java (unit-tested).
package com.devilcg.goggles2bridge.mr;

public final class Stars {
    private Stars() {}

    public static final String[] CAMPAIGN = {"room", "room_oval", "room_slalom", "room_chicane", "room_gauntlet",
            "room_figure8", "room_climb", "room_hairpin", "room_laser_run", "room_dive"};

    /** {gold, silver} lap times in seconds. */
    public static double[] goals(Course c) {
        double gold = c.gold, silver = c.silver;
        if (Double.isNaN(gold) || Double.isNaN(silver)) {
            double len = new Track(c).length;
            int obs = c.obstacles().size();
            if (Double.isNaN(gold)) gold = half(len / 1.6 + 0.5 * obs);
            if (Double.isNaN(silver)) silver = half(len / 1.0 + 1.0 * obs);
        }
        return new double[]{gold, Math.max(silver, gold + 0.5)};
    }

    private static double half(double s) { return Math.max(1, Math.round(s * 2) / 2.0); }

    /** Stars for a best lap of {@code best} s (NaN: none flown). */
    public static int count(Course c, double best) {
        if (Double.isNaN(best)) return 0;
        double[] g = goals(c);
        return best <= g[0] ? 3 : best <= g[1] ? 2 : 1;
    }

    /** Index of a course in the campaign, -1 if not in it. */
    public static int level(String name) { return java.util.Arrays.asList(CAMPAIGN).indexOf(name); }

    /** Is level {@code i} open, given the stars of every level? */
    public static boolean open(int i, int[] stars) { return i <= 0 || (i - 1 < stars.length && stars[i - 1] >= 1); }

    public static String text(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 3; i++) b.append(i < n ? '★' : '☆');
        return b.toString();
    }
}
