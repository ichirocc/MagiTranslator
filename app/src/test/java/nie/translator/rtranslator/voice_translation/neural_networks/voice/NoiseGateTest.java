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

    /** share of 100 blocks of the room alone judged near */
    static double room10(NoiseGate g, double roomRms) {
        int near = 0;
        for (int i = 0; i < 100; i++) { double l = level(roomRms); if (g.isNear(l)) near++; g.observe(l); }
        return near / 100.0;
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
        yes(talk(g, 250, 600, 60) < 0.05, "a voice across the room (250) is lost in the fan, not taken as speech");
        yes(talk(g, 900, 600, 60) > 0.9, "steady fan: a speaker only a little louder than it (900 over 600) is heard");
        yes(room10(g, 600) < 0.02, "steady fan alone: hardly any block near");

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

        // a crowd: 12 people talking 2-5 m away, each on and off (the VAD hears speech all the time), then a
        // speaker at the phone says a few sentences. The recorder's rule: start after START_BLOCKS near blocks,
        // stop after 1.3 s (40 blocks) without one.
        NoiseGate c = new NoiseGate();
        Random crowd = new Random(11);
        double[] talker = new double[12];
        for (int i = 0; i < talker.length; i++) talker[i] = 120 + crowd.nextDouble() * 220;   // each voice, far away
        int falseStarts = 0, warmupStarts = 0, starts = 0, sentenceBlocks = 0, heardBlocks = 0;
        boolean recording = false;
        int sinceNear = 0;
        int minute = 1875;   // 60 s of 32 ms blocks
        for (int t = 0; t < minute + 8 * 125; t++) {
            double sum = 0;
            for (double v : talker) if (crowd.nextDouble() < 0.6) sum += v * v;   // who is talking in this block
            double crowdRms = Math.sqrt(sum) + 80;
            boolean speakerTalks = t >= minute && (t - minute) % 125 < 80 && (t % 4 != 3);   // 2.5 s sentences, 1.5 s apart
            double l = level(speakerTalks ? Math.hypot(2500, crowdRms) : crowdRms);
            boolean nearSpeech = c.isNear(l);   // the VAD hears speech in every block here
            c.observe(l);
            boolean confirmed = c.startConfirmed(nearSpeech);
            boolean voice = recording ? nearSpeech : confirmed;
            if (voice) {
                if (!recording) { recording = true; if (t < 62) warmupStarts++; else if (t < minute) falseStarts++; else starts++; }
                sinceNear = 0;
            } else if (recording && ++sinceNear > 40) recording = false;
            if (speakerTalks) { sentenceBlocks++; if (recording) heardBlocks++; }
        }
        yes(falseStarts == 0, "a minute of a crowd: no recording started after the first 2 s (" + falseStarts + "), background " + Math.round(c.background()));
        yes(warmupStarts <= 1, "while the gate learns the room (first 2 s) at most one start: " + warmupStarts);
        yes(starts >= 1 && heardBlocks > 0.9 * sentenceBlocks, "the speaker at the phone is heard in the crowd: " + heardBlocks + "/" + sentenceBlocks + " syllable blocks, " + starts + " start(s)");

        // without the start confirmation the same crowd would start recordings (the reason for it)
        NoiseGate c2 = new NoiseGate();
        Random crowd2 = new Random(11);
        int peaks = 0;
        for (int t = 0; t < minute; t++) {
            double sum = 0;
            for (double v : talker) if (crowd2.nextDouble() < 0.6) sum += v * v;
            double l = level(Math.sqrt(sum) + 80);
            if (t > 300 && c2.isNear(l)) peaks++;
            c2.observe(l);
        }
        System.out.println("     (single crowd blocks over the gate after it settled: " + peaks + ")");

        // n to n: a speaker 2 m from the phone in a quiet room (voice 300 over 150: 1800 at 30 cm falls to about 270 at 2 m): the group gate hears them,
        // the 1 to 1 gate does not (in 1 to 1 that is someone else's conversation)
        NoiseGate one = new NoiseGate(NoiseGate.NEAR_SPEECH_RATIO), group = new NoiseGate(NoiseGate.GROUP_SPEECH_RATIO);
        room(one, 150, 200);
        room(group, 150, 200);
        yes(talk(group, 300, 150, 120) > 0.9, "n to n: a speaker 2 m away is heard");
        yes(talk(one, 300, 150, 120) < 0.1, "1 to 1: the same speaker 2 m away is ignored");
        yes(talk(group, 150, 150, 120) < 0.1, "n to n: the room itself (a faint far voice) is still not speech");
        yes(talk(group, 1200, 150, 300) > 0.95, "n to n: one person speaking to the room for 10 s is heard throughout");

        // magi.292: a speaker just under the gate next to a TV: their voice-heard blocks no longer lift the background
        double[] heard = new double[2];
        for (int fix = 0; fix < 2; fix++) {
            NoiseGate tvg = new NoiseGate();
            Random tvr = new Random(1);
            int h = 0, n = 0;
            for (int t = 0; t < 3000; t++) {
                double tv = Math.max(50, 450 + 120 * tvr.nextGaussian());
                boolean talking = (t / 40) % 2 == 1 && t > 500;
                double sp = talking ? 600 * (1 + 0.2 * tvr.nextGaussian()) : 0;
                double l = Math.sqrt(tv * tv + sp * sp);
                if (talking) { n++; if (tvg.isNear(l)) h++; }
                if (fix == 1) tvg.observe(l, talking); else tvg.observe(l);
            }
            heard[fix] = (double) h / n;
        }
        System.out.println("     (TV 450 + speaker 600: heard " + Math.round(heard[0] * 100) + "% -> " + Math.round(heard[1] * 100) + "%)");
        yes(heard[1] > 0.5 && heard[1] > heard[0] + 0.3, "next to a TV a speaker just over it is no longer locked out");
        NoiseGate rg = new NoiseGate();
        room(rg, 1500, 300);
        rg.reset();
        yes(rg.background() < 200, "reset forgets a loud room: " + Math.round(rg.background()));

        short[] ring = {0, 0, 3, 4, 0, 0};
        yes(Math.abs(NoiseGate.rms(ring, 2, 4) - Math.sqrt(12.5)) < 1e-9, "rms of a range");
        short[] wrap = {4, 0, 0, 0, 3};
        yes(Math.abs(NoiseGate.rms(wrap, 4, 1) - Math.sqrt(12.5)) < 1e-9, "rms of a wrapped range");
        yes(NoiseGate.rms(ring, 0, ring.length) > 0, "a range up to the length ends");

        { //magi.322: device magi.320 next to a TV: background ~1500, speaker peaks 1100-2000; B caps the threshold at 1200
            NoiseGate a = new NoiseGate(NoiseGate.NEAR_SPEECH_RATIO), b = new NoiseGate(NoiseGate.NEAR_SPEECH_RATIO, 1200);
            for (int i = 0; i < 300; i++) { double l = level(1500); a.observe(l); b.observe(l); }
            yes(a.threshold() > 1900, "TV room: live gate threshold over 1900 (" + Math.round(a.threshold()) + ")");
            yes(b.threshold() <= 1200, "TV room: capped gate threshold at most 1200 (" + Math.round(b.threshold()) + ")");
            yes(!a.isNear(1500) && b.isNear(1500), "TV room: a 1500 voice heard only with the cap");
            NoiseGate q = new NoiseGate(NoiseGate.NEAR_SPEECH_RATIO, 1200);
            for (int i = 0; i < 300; i++) q.observe(level(100));
            yes(q.threshold() < 400, "quiet room: the cap changes nothing (" + Math.round(q.threshold()) + ")");
        }
        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        if (failures != 0) System.exit(1);
    }
}
