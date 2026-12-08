package com.mist.launcher.sidepanel;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;

import java.util.EnumMap;
import java.util.Map;

/**
 * Soft, tonal interface sounds in the manner of a handheld console's, synthesised on first use. Shared by the launcher and the
 * side panel, which runs inside SystemUI, so it needs no resources.
 */
public final class Cues {
    public enum Cue { MOVE, SELECT, BACK, OPEN, TAB }

    private static final int RATE = 44100;
    private static final Map<Cue, AudioTrack> TRACKS = new EnumMap<>(Cue.class);

    public static volatile boolean enabled = true;
    private static long lastMove;

    /** Builds the sounds ahead of the first press. */
    public static synchronized void prepare() {
        if (!TRACKS.isEmpty()) return;
        for (Cue cue : Cue.values()) TRACKS.put(cue, track(render(cue)));
    }

    public static synchronized void play(Cue cue) {
        if (!enabled) return;
        long now = SystemClock.uptimeMillis();
        if (cue == Cue.MOVE) {
            if (now - lastMove < 60) return;
            lastMove = now;
        } else {
            // Focus settles into whatever opened or closed; that should not add a second sound.
            lastMove = now + 350;
        }
        try {
            prepare();
            // A press that opens a menu makes one sound, the menu's.
            if (cue == Cue.OPEN) TRACKS.get(Cue.SELECT).stop();
            AudioTrack track = TRACKS.get(cue);
            track.stop();
            track.reloadStaticData();
            track.play();
        } catch (RuntimeException ignored) {
            // A sound is never worth failing over.
        }
    }

    /** One tick for a change of page, however many times focus moves while it happens. */
    public static synchronized void step() {
        play(Cue.TAB);
        lastMove = SystemClock.uptimeMillis() + 400;
    }

    private static AudioTrack track(short[] pcm) {
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.length * 2)
                .build();
        track.write(pcm, 0, pcm.length);
        return track;
    }

    /*
     * One family: every pitch comes from D major, the ambient's key; every tone is a sine with a
     * little octave; and loudness steps up from a move, to a tab, to a select, to a menu.
     */
    private static short[] render(Cue cue) {
        switch (cue) {
            case MOVE:
                return level(tick(), 0.10);
            case TAB:
                // A rising flick up to A.
                return level(mix(0.14, swish(0.09, 2000, 6000, 0.12), note(0.020, 1760, 0.022, 0.08)), 0.18);
            case SELECT:
                // D, then the A above.
                return level(mix(0.40, note(0, 1175, 0.045, 0.12), note(0.055, 1760, 0.070, 0.10)), 0.145);
            case OPEN:
                // A and E swelling as the menu arrives.
                return level(mix(0.50, bloom(0.11, 0.97, 220, 0.15), bloom(0.13, 0.97, 330, 0.09),
                        bloom(0.10, 0.97, 587, 0.03)), 0.19);
            default:
                // D and A, sinking as the menu leaves.
                return level(mix(0.50, bloom(0.11, 1.05, 147, 0.13), bloom(0.12, 1.05, 220, 0.11),
                        bloom(0.09, 1.05, 440, 0.025)), 0.17);
        }
    }

    /** Scales a sound so that its loudest sample is at {@code peak} of full volume. */
    private static short[] level(short[] pcm, double peak) {
        int loudest = 1;
        for (short v : pcm) loudest = Math.max(loudest, Math.abs(v));
        for (int i = 0; i < pcm.length; i++) pcm[i] = (short) (pcm[i] * peak * 32767 / loudest);
        return pcm;
    }

    /** A rounded tap: a quick but unclicking start and a natural fade. */
    private static double[] note(double at, double hz, double decay, double volume) {
        double[] out = new double[(int) ((at + decay * 5) * RATE)];
        for (int i = (int) (at * RATE); i < out.length; i++) {
            double t = i / (double) RATE - at;
            double env = (1 - Math.exp(-t / 0.003)) * Math.exp(-t / decay);
            out[i] = (Math.sin(2 * Math.PI * hz * t) + 0.08 * Math.sin(4 * Math.PI * hz * t)) * env * volume;
        }
        return out;
    }

    /** A short rush of air whose pitch glides from one frequency to the other. */
    private static double[] swish(double seconds, double from, double to, double volume) {
        double[] out = new double[(int) (seconds * RATE)];
        java.util.Random random = new java.util.Random(5);
        double low = 0, band = 0;
        for (int i = 0; i < out.length; i++) {
            double t = i / (double) out.length;
            double f = 2 * Math.sin(Math.PI * from * Math.pow(to / from, t) / RATE);
            low += f * band;
            double high = random.nextDouble() * 2 - 1 - low - 0.5 * band;
            band += f * high;
            double swell = Math.sin(Math.PI * Math.pow(t, 0.7));
            out[i] = band * swell * swell * volume;
        }
        return out;
    }

    /**
     * A tone that swells to its loudest after {@code rise} seconds and then dies away, its pitch
     * settling from {@code bend} times the note onto the note.
     */
    private static double[] bloom(double rise, double bend, double hz, double volume) {
        double[] out = new double[(int) (0.50 * RATE)];
        double phase = 0, other = 0;
        for (int i = 0; i < out.length; i++) {
            double t = i / (double) RATE;
            double pitch = hz * (1 + (bend - 1) * Math.exp(-t / 0.12));
            phase += 2 * Math.PI * pitch / RATE;
            other += 2 * Math.PI * pitch * 1.006 / RATE;
            double up = Math.min(1, t / rise);
            double env = up * up * (3 - 2 * up) * Math.exp(-Math.max(0, t - rise) / 0.10)
                    * Math.min(1, (0.50 - t) / 0.08);
            // Two copies a little apart give it width; a touch of octave lets small speakers carry it.
            out[i] = (Math.sin(phase) + 0.6 * Math.sin(other) + 0.12 * Math.sin(2 * phase))
                    * env * volume / 1.4;
        }
        return out;
    }

    /** The short, quiet tick between tiles. */
    private static short[] tick() {
        short[] out = new short[(int) (0.022 * RATE)];
        for (int i = 0; i < out.length; i++) {
            double env = Math.min(1, i / 160.0) * Math.exp(-4.0 * i / out.length);
            out[i] = (short) (Math.sin(2 * Math.PI * 1480 * i / RATE) * env * 0.18 * 32767);
        }
        return out;
    }

    private static short[] mix(double seconds, double[]... parts) {
        short[] out = new short[(int) (seconds * RATE)];
        for (int i = 0; i < out.length; i++) {
            double v = 0;
            for (double[] part : parts) if (i < part.length) v += part[i];
            out[i] = (short) (Math.max(-1, Math.min(1, v)) * 32767);
        }
        return out;
    }
}
