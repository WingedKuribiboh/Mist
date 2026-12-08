package com.mist.launcher.sidepanel;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.util.Random;

/**
 * The launcher's background atmosphere: a slow pad, a little air and the odd distant note. It is
 * generated as it plays and repeats exactly every four minutes, with no seam, because everything
 * in it completes a whole number of cycles in that time. Only the launcher's own screen starts it.
 */
public final class Ambient {
    private static final int RATE = 22050;
    private static final int SECONDS = 240;
    private static final long LOOP = (long) RATE * SECONDS;
    private static final int BLOCK = 512;
    private static final float LOUDNESS = 2.4f;
    private static final float[] SINE = new float[8192];

    static {
        for (int i = 0; i < SINE.length; i++) SINE[i] = (float) Math.sin(2 * Math.PI * i / SINE.length);
    }

    // Pitch in Hz, how many times each voice swells per loop, and where it sits from left to right.
    private static final double[] PITCH = {73.42, 110.0, 146.83, 185.0, 220.0, 246.94, 329.63, 369.99};
    private static final int[] SWELLS = {3, 5, 7, 11, 13, 17, 19, 23};
    private static final float[] PAN = {0.5f, 0.35f, 0.65f, 0.2f, 0.8f, 0.3f, 0.75f, 0.45f};
    // Distant notes: when (seconds into the loop) and which pitch.
    private static final int[] NOTE_AT = {11, 29, 52, 66, 91, 118, 131, 157, 176, 203, 214, 231};
    private static final double[] NOTE = {587.33, 440.0, 739.99, 659.25, 493.88, 587.33, 880.0, 440.0, 659.25, 739.99, 493.88, 554.37};

    private static boolean wanted;
    private static boolean visible;
    private static volatile Thread player;
    private static long position;

    /** The setting. */
    public static synchronized void setWanted(boolean on) {
        wanted = on;
        update();
    }

    /** Whether the launcher itself is the app in front. */
    public static synchronized void setVisible(boolean on) {
        visible = on;
        update();
    }

    private static void update() {
        if (wanted && visible) {
            if (player == null) {
                player = new Thread(Ambient::run, "mist-ambient");
                player.start();
            }
        } else {
            player = null;
        }
    }

    private static void run() {
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(Math.max(BLOCK * 16, AudioTrack.getMinBufferSize(RATE,
                        AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)))
                .build();
        track.play();
        short[] out = new short[BLOCK * 2];
        float[] air = new float[2];
        float gain = 0;
        long at = position;
        Thread me = Thread.currentThread();
        // Fade in over three seconds; once told to stop, fade out quickly and then finish.
        while (player == me || gain > 0) {
            gain = player == me ? Math.min(1, gain + BLOCK / (3f * RATE))
                    : Math.max(0, gain - BLOCK / (0.25f * RATE));
            render(at, out, air, gain);
            at = (at + BLOCK) % LOOP;
            if (track.write(out, 0, out.length) < 0) break;
        }
        position = at;
        track.release();
    }

    private static float sine(long cycles, long n) {
        return SINE[(int) (cycles * n % LOOP * SINE.length / LOOP)];
    }

    private static void render(long start, short[] out, float[] air, float gain) {
        float[] left = new float[BLOCK];
        float[] right = new float[BLOCK];
        for (int v = 0; v < PITCH.length; v++) {
            long cycles = Math.round(PITCH[v] * SECONDS);
            // Each voice rises and sinks on its own slow cycle, so the chord keeps changing.
            float swell = 0.5f + 0.5f * sine(SWELLS[v], (start + v * LOOP / 7) % LOOP);
            float level = swell * swell * (v < 2 ? 0.030f : 0.018f);
            float l = level * (1 - PAN[v]);
            float r = level * PAN[v];
            for (int i = 0; i < BLOCK; i++) {
                long n = (start + i) % LOOP;
                // A second copy a fraction of a hertz away gives a slow shimmer.
                float s = sine(cycles, n) + 0.7f * sine(cycles + 37 + 11 * v, n);
                left[i] += s * l;
                right[i] += s * r;
            }
        }
        float breath = 0.35f + 0.25f * sine(9, start) + 0.15f * sine(31, start);
        Random random = new Random(start / BLOCK);
        for (int i = 0; i < BLOCK; i++) {
            air[0] += 0.012f * (random.nextFloat() - 0.5f - air[0]);
            air[1] += 0.012f * (random.nextFloat() - 0.5f - air[1]);
            left[i] += air[0] * breath * 0.018f;
            right[i] += air[1] * breath * 0.018f;
        }
        for (int k = 0; k < NOTE.length; k++) {
            long since = (start - (long) NOTE_AT[k] * RATE + LOOP) % LOOP;
            if (since >= 7L * RATE) continue;
            long cycles = Math.round(NOTE[k] * SECONDS);
            float pan = k % 2 == 0 ? 0.3f : 0.7f;
            for (int i = 0; i < BLOCK; i++) {
                float t = (since + i) / (float) RATE;
                float env = Math.min(1, t / 1.2f) * Math.max(0, 1 - t / 7) * Math.max(0, 1 - t / 7);
                float s = sine(cycles, (start + i) % LOOP) * env * 0.022f;
                left[i] += s * (1 - pan);
                right[i] += s * pan;
            }
        }
        for (int i = 0; i < BLOCK; i++) {
            out[2 * i] = (short) (Math.max(-1, Math.min(1, left[i] * gain * LOUDNESS)) * 32767);
            out[2 * i + 1] = (short) (Math.max(-1, Math.min(1, right[i] * gain * LOUDNESS)) * 32767);
        }
    }
}
