// SPDX-License-Identifier: GPL-3.0-or-later
// The game's music and sound effects, synthesised like an 8-bit console (square, triangle and noise voices) so the
// app carries no sound files. The tune is an original one. Pure Java: 16-bit mono PCM out, played by Sfx.
package com.devilcg.goggles2bridge.mr;

public final class Chiptune {
    public static final int RATE = 22050;

    private Chiptune() {}

    static double hz(int midi) { return 440 * Math.pow(2, (midi - 69) / 12.0); }

    /** Adds a note: wave 0 square 50%, 1 square 25%, 2 triangle, 3 noise; with a short attack and a decay. */
    static void note(float[] out, int at, int len, double freq, int wave, double vol, double decay) {
        double ph = 0, step = freq / RATE;
        int noise = 0x7A3B;
        float nv = 0;
        for (int i = 0; i < len && at + i < out.length; i++) {
            if (at + i < 0) continue;
            double t = (double) i / RATE;
            double env = Math.min(1, i / (0.004 * RATE)) * Math.exp(-t * decay) * Math.min(1, (len - i) / (0.008 * RATE));
            double v;
            switch (wave) {
                case 0: v = ph < 0.5 ? 1 : -1; break;
                case 1: v = ph < 0.25 ? 1 : -1; break;
                case 2: v = 4 * Math.abs(ph - 0.5) - 1; break;
                default:
                    if ((int) (ph * 8) != (int) ((ph - step) * 8) || i == 0) {   // new noise value ~8x per period
                        noise = noise * 1103515245 + 12345;
                        nv = ((noise >>> 16) & 0x7FFF) / 16384f - 1;
                    }
                    v = nv;
            }
            out[at + i] += (float) (v * vol * env);
            ph += step;
            if (ph >= 1) ph -= 1;
        }
    }

    static short[] pcm(float[] f) {
        short[] s = new short[f.length];
        for (int i = 0; i < f.length; i++) s[i] = (short) Math.round(Math.max(-1, Math.min(1, f[i])) * 32000);
        return s;
    }

    static int ms(double sec) { return (int) Math.round(sec * RATE); }

    // ---------------------------------------------------------------- music

    // Original 8-bar loop in C major (C, Am, F, G), one token per sixteenth: note name with octave, '-' holds, '.' rest.
    static final String LEAD =
            "C5 - E5 G5 . G5 A5 G5 E5 - C5 - D5 - E5 - "
          + "A4 - C5 E5 . E5 G5 E5 C5 - A4 - B4 - C5 - "
          + "F5 - A5 - G5 F5 E5 - D5 - C5 - A4 - C5 - "
          + "D5 - . D5 E5 - D5 C5 B4 - G4 - B4 - D5 - "
          + "C5 - E5 G5 . G5 C6 - B5 - A5 G5 E5 - G5 - "
          + "A5 - G5 E5 . C5 E5 - A4 - C5 - E5 - A5 - "
          + "F5 - A5 C6 . A5 F5 - G5 - A5 G5 F5 E5 D5 - "
          + "G5 - . G5 A5 B5 - G5 C6 - . . G5 - . . ";
    static final String BASS =
            "C3 . C4 . G3 . C4 . C3 . C4 . G3 . E3 . "
          + "A2 . A3 . E3 . A3 . A2 . A3 . E3 . C3 . "
          + "F2 . F3 . C3 . F3 . F2 . F3 . A2 . C3 . "
          + "G2 . G3 . D3 . G3 . G2 . B2 . D3 . G3 . "
          + "C3 . C4 . G3 . C4 . C3 . C4 . G3 . E3 . "
          + "A2 . A3 . E3 . A3 . A2 . A3 . C3 . E3 . "
          + "F2 . F3 . C3 . F3 . G2 . G3 . D3 . B2 . "
          + "G2 . G3 . G2 . G3 . G2 - - - . . G2 . ";

    static int midi(String n) {
        int base = "C D EF G A B".indexOf(n.charAt(0));
        int i = 1, acc = 0;
        if (n.charAt(i) == '#') { acc = 1; i++; }
        return 12 * (Integer.parseInt(n.substring(i)) + 1) + base + acc;
    }

    /** The loop at {@code bpm}: lead on a 25% square, bass on a triangle, hi-hat on noise. */
    public static short[] music(double bpm) {
        String[] lead = LEAD.trim().split("\\s+"), bass = BASS.trim().split("\\s+");
        int steps = lead.length;
        double st = 60.0 / bpm / 4;
        int stepLen = ms(st);
        float[] out = new float[stepLen * steps];
        voice(out, lead, stepLen, 1, 0.16, 3);
        voice(out, bass, stepLen, 2, 0.30, 1.5);
        for (int k = 0; k < steps; k += 2)                  // hi-hat on every eighth, accent on the off-beat
            note(out, k * stepLen, ms(0.03), 7000, 3, k % 4 == 2 ? 0.07 : 0.035, 60);
        for (int k = 0; k < steps; k += 8) note(out, k * stepLen, ms(0.09), 110, 3, 0.09, 30);   // kick-ish thump
        return pcm(out);
    }

    private static void voice(float[] out, String[] tok, int stepLen, int wave, double vol, double decay) {
        for (int k = 0; k < tok.length; k++) {
            if (tok[k].equals("-") || tok[k].equals(".")) continue;
            int len = 1;
            while (k + len < tok.length && tok[k + len].equals("-")) len++;
            note(out, k * stepLen, len * stepLen - ms(0.012), hz(midi(tok[k])), wave, vol, decay);
        }
    }

    // ---------------------------------------------------------------- effects

    public static short[] effect(Game.Sound s) {
        float[] o;
        switch (s) {
            case COUNT:                                         // low beep (3, 2, 1)
                o = new float[ms(0.4)];
                note(o, 0, ms(0.32), hz(69), 0, 0.42, 3);
                break;
            case GO:                                            // high, long
                o = new float[ms(0.9)];
                note(o, 0, ms(0.8), hz(81), 0, 0.45, 1.5);
                note(o, 0, ms(0.8), hz(69), 1, 0.18, 1.5);
                break;
            case GATE:                                          // bright two-step ping
                o = new float[ms(0.32)];
                note(o, 0, ms(0.06), hz(84), 1, 0.3, 4);
                note(o, ms(0.06), ms(0.24), hz(91), 1, 0.3, 9);
                break;
            case LAP:                                           // quick rising run
                o = new float[ms(0.6)];
                arp(o, new int[]{72, 76, 79, 84}, 0.07, 0.3);
                break;
            case BEST:
                o = new float[ms(1.0)];
                arp(o, new int[]{72, 76, 79, 84, 88, 91}, 0.07, 0.3);
                note(o, ms(0.42), ms(0.5), hz(96), 0, 0.22, 3);
                break;
            case RECORD:                                        // fanfare
                o = new float[ms(1.6)];
                int[] f = {67, 72, 76, 79, 76, 79, 84};
                double[] d = {0.1, 0.1, 0.1, 0.22, 0.1, 0.1, 0.7};
                double t = 0;
                for (int i = 0; i < f.length; i++) {
                    note(o, ms(t), ms(d[i] - 0.01), hz(f[i]), 0, 0.28, 2);
                    note(o, ms(t), ms(d[i] - 0.01), hz(f[i] - 12), 2, 0.3, 2);
                    t += d[i];
                }
                break;
            case FINAL:                                         // urgent repeated alarm
                o = new float[ms(1.0)];
                for (int i = 0; i < 4; i++) {
                    note(o, ms(i * 0.22), ms(0.09), hz(88), 1, 0.28, 4);
                    note(o, ms(i * 0.22 + 0.1), ms(0.09), hz(84), 1, 0.28, 4);
                }
                break;
            case FINISH:
                o = new float[ms(2.4)];
                int[] g = {64, 67, 72, 71, 67, 69, 74, 72};
                double[] e = {0.14, 0.14, 0.28, 0.14, 0.14, 0.28, 0.28, 0.9};
                double u = 0;
                for (int i = 0; i < g.length; i++) {
                    note(o, ms(u), ms(e[i] - 0.015), hz(g[i] + 7), 0, 0.26, 1.5);
                    note(o, ms(u), ms(e[i] - 0.015), hz(g[i] - 12), 2, 0.32, 1.5);
                    u += e[i];
                }
                break;
            case COIN:                                          // tiny sparkly triple blip
                o = new float[ms(0.22)];
                note(o, 0, ms(0.035), hz(91), 1, 0.2, 6);
                note(o, ms(0.035), ms(0.035), hz(96), 1, 0.2, 6);
                note(o, ms(0.07), ms(0.14), hz(100), 1, 0.2, 14);
                break;
            case PERFECT:                                       // a bright upward sweep with a sparkle on top
                o = new float[ms(0.55)];
                for (int i = 0; i < 8; i++) note(o, ms(i * 0.025), ms(0.05), hz(76 + i * 2), 0, 0.16, 6);
                note(o, ms(0.2), ms(0.32), hz(98), 1, 0.2, 7);
                note(o, ms(0.2), ms(0.32), hz(91), 1, 0.12, 7);
                break;
            case TICK:                                          // last seconds of the arcade clock
                o = new float[ms(0.12)];
                note(o, 0, ms(0.05), hz(93), 0, 0.3, 20);
                note(o, 0, ms(0.03), 6000, 3, 0.08, 60);
                break;
            case TIMEUP:                                        // falling "game over"
                o = new float[ms(1.6)];
                int[] fall = {72, 71, 70, 69, 68, 67, 66, 65};
                for (int i = 0; i < fall.length; i++) note(o, ms(i * 0.09), ms(0.09), hz(fall[i]), 0, 0.24, 2);
                note(o, ms(0.78), ms(0.7), hz(53), 0, 0.3, 2);
                note(o, ms(0.78), ms(0.7), hz(41), 2, 0.35, 2);
                break;
            case HIT:                                           // a crunchy thud
                o = new float[ms(0.45)];
                note(o, 0, ms(0.25), 9000, 3, 0.35, 14);
                note(o, 0, ms(0.3), hz(36), 0, 0.4, 8);
                note(o, ms(0.05), ms(0.3), hz(31), 2, 0.4, 6);
                break;
            case STAR:                                          // sparkling rise for a new star
                o = new float[ms(1.1)];
                for (int i = 0; i < 6; i++) note(o, ms(i * 0.06), ms(0.1), hz(84 + i * 3), 1, 0.2, 6);
                note(o, ms(0.38), ms(0.6), hz(103), 0, 0.18, 3);
                note(o, ms(0.38), ms(0.6), hz(96), 1, 0.14, 3);
                break;
            default:                                            // FALSE_START: low buzz
                o = new float[ms(0.7)];
                note(o, 0, ms(0.6), hz(40), 0, 0.35, 1);
                note(o, 0, ms(0.6), hz(41), 0, 0.25, 1);
                break;
        }
        return pcm(o);
    }

    private static void arp(float[] o, int[] notes, double each, double vol) {
        for (int i = 0; i < notes.length; i++)
            note(o, ms(i * each), ms(i == notes.length - 1 ? 0.3 : each), hz(notes[i]), 1, vol, i == notes.length - 1 ? 5 : 2);
    }
}
