// SPDX-License-Identifier: GPL-3.0-or-later
// Plays the game's music and effects on the phone (speaker or earphones: the goggles get video only). Everything is
// synthesised once by Chiptune on a background thread; each sound then is a static AudioTrack replayed at once.
package com.devilcg.goggles2bridge.mr;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public final class Sfx {
    private final Map<Game.Sound, AudioTrack> fx = new EnumMap<>(Game.Sound.class);
    private AudioTrack music, fast;
    private volatile boolean ready, released;
    private Game.Music playing = Game.Music.OFF;
    public volatile boolean musicOn = true, effectsOn = true;

    public Sfx() {
        Thread t = new Thread(() -> {
            try {
                for (Game.Sound s : Game.Sound.values()) fx.put(s, track(Chiptune.effect(s), false, 1f));
                music = track(Chiptune.music(150), true, 0.55f);
                fast = track(Chiptune.music(185), true, 0.55f);
                ready = true;
                if (released) free();
            } catch (RuntimeException ignored) {
                // no audio on this phone: the game goes on silent
            }
        }, "chiptune");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static AudioTrack track(short[] pcm, boolean loop, float vol) {
        AudioTrack a = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(Chiptune.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.length * 2)
                .build();
        a.write(pcm, 0, pcm.length);
        if (loop) a.setLoopPoints(0, pcm.length, -1);
        a.setVolume(vol);
        return a;
    }

    /** Effects asked for by the game, and the music it wants now; on the drawing thread, every frame. */
    public synchronized void update(List<Game.Sound> sounds, Game.Music want) {
        if (!ready || released) return;
        if (effectsOn)
            for (Game.Sound s : sounds) {
                AudioTrack a = fx.get(s);
                if (a == null) continue;
                a.pause();
                a.setPlaybackHeadPosition(0);
                a.play();
            }
        if (!musicOn) want = Game.Music.OFF;
        if (want == playing) return;
        stop(playing == Game.Music.FAST ? fast : music);
        AudioTrack m = want == Game.Music.FAST ? fast : want == Game.Music.ON ? music : null;
        if (m != null) {
            m.setPlaybackHeadPosition(0);
            m.play();
        }
        playing = want;
    }

    private static void stop(AudioTrack a) {
        if (a != null && a.getPlayState() != AudioTrack.PLAYSTATE_STOPPED) {
            a.pause();
            a.flush();
        }
    }

    public synchronized void release() {
        released = true;
        if (ready) free();
    }

    private synchronized void free() {
        for (AudioTrack a : fx.values()) a.release();
        fx.clear();
        if (music != null) music.release();
        if (fast != null) fast.release();
        music = fast = null;
        ready = false;
    }
}
