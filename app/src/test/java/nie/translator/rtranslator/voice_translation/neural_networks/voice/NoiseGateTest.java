package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Random;

/**
 * Simulated rooms (plain Java): speech is syllables of about 100 ms with gaps between them, over the room's
 * own sound; the recorder's rule is "the VAD hears speech and the block is near".
 */
public class NoiseGateTest {
    static int failures = 0;

    static void yes(boolean c, String what) {
        if (c) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    static final Random RND = new Random(7);
    static final int BLOCK = 512;   // about 32 ms at 16 kHz

    static double level(double rms) {
        short[] b = new short[BLOCK];
        for (int i = 0; i < BLOCK; i++) b[i] = (short) Math.max(-32768, Math.min(32767, Math.round(RND.nextGaussian() * rms)));
        return NoiseGate.rms(b, 0, b.length);
    }

    /** n blocks of the room alone */
    static void room(NoiseGate g, double roomRms, int n) {
        for (int i = 0; i < n; i++) g.observe(level(roomRms));
    }

    /** n blocks of someone talking at this level over the room (3 syllable blocks, 1 gap); returns the share of
     *  syllable blocks judged near speech */
    static double talk(NoiseGate g, double voiceRms, double roomRms, int n) {
        int syl = 0, near = 0;
        for (int i = 0; i < n; i++) {
            boolean syllable = i % 4 != 3;
            double l = level(syllable ? Math.hypot(voiceRms, roomRms) : roomRms);
            if (syllable) { syl++; if (g.isNear(l)) near++; }
            g.observe(l);
        }
        return syl == 0 ? 0 : (double) near / syl;
    }

    public static void main(String[] args) {
        NoiseGate g = new NoiseGate();
        room(g, 150, 200);
        yes(g.background() > 120 && g.background() < 180, "quiet room learnt: " + Math.round(g.background()));
        yes(talk(g, 1800, 150, 60) > 0.95, "a speaker at the phone (1800) is heard");
        yes(talk(g, 250, 150, 60) < 0.05, "a voice across the room (250) is ignored");
        yes(talk(g, 1500, 150, 300) > 0.95, "10 s of talking without a long pause: still heard (the gaps keep the background)");
        yes(g.background() < 200, "... and the background stayed the room's: " + Math.round(g.background()));

        // a fan is switched on: steady 600
        room(g, 600, 200);
        yes(g.background() > 500 && g.background() < 700, "the fan became the background: " + Math.round(g.background()));
        yes(talk(g, 2500, 600, 60) > 0.95, "a speaker at the phone is still heard over the fan");
        yes(talk(g, 700, 600, 60) < 0.05, "a voice across the room is lost in the fan, not taken as speech");

        // the fan is switched off: the background comes back down within a few seconds
        room(g, 150, 200);
        yes(g.background() < 200, "fan off: background back to the room: " + Math.round(g.background()));

        // a door bangs once
        double before = g.background();
        g.observe(level(8000));
        yes(g.background() < before * 1.1, "one bang does not move the background");

        // silence (digital zero) keeps a minimum: a faint sound is not speech
        NoiseGate z = new NoiseGate();
        room(z, 0, 100);
        yes(z.background() >= NoiseGate.MIN_BACKGROUND, "silence keeps the minimum background");
        yes(!z.isNear(level(100)), "a faint sound after silence is not speech");

        // the very first blocks after the mic opens: speech straight away is still heard
        NoiseGate f = new NoiseGate();
        yes(talk(f, 1800, 150, 30) > 0.9, "speech from the first block is heard");

        short[] ring = {0, 0, 3, 4, 0, 0};
        yes(Math.abs(NoiseGate.rms(ring, 2, 4) - Math.sqrt(12.5)) < 1e-9, "rms of a range");
        short[] wrap = {4, 0, 0, 0, 3};
        yes(Math.abs(NoiseGate.rms(wrap, 4, 1) - Math.sqrt(12.5)) < 1e-9, "rms of a wrapped range");
        yes(NoiseGate.rms(ring, 0, ring.length) > 0, "a range up to the length ends");

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        if (failures != 0) System.exit(1);
    }
}
