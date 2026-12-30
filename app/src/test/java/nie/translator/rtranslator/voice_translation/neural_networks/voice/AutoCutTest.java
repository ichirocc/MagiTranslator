package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** AutoCut (setting micSteadyCut): where an automatic recording begins and ends. Plain Java. */
public class AutoCutTest {
    static int failures = 0;

    static void yes(boolean c, String what) {
        if (c) System.out.println("ok   " + what);
        else { failures++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] args) {
        final int sr = 16000;
        final long none = Long.MAX_VALUE;
        // the end
        yes(AutoCut.waitMillis(7999, 1300) == 1300, "a recording under 8 s waits as the user set it");
        yes(AutoCut.waitMillis(8000, 1300) == 600, "a long one ends at 600 ms of quiet");
        yes(AutoCut.waitMillis(20000, 300) == 300, "never a longer wait than the user's");
        // the beginning
        int pre = 1300 * 16, run = 3 * 2048;
        yes(AutoCut.startSamples(pre, run, none, false, sr) == pre + run, "the pre-roll is counted from the first read of the speech");
        yes(AutoCut.startSamples(pre, run, 10L * sr, false, sr) == pre + run, "a recording that ended long ago changes nothing");
        yes(AutoCut.startSamples(pre, run, 16000, false, sr) == 16000, "what the last recording held is not taken again");
        yes(AutoCut.startSamples(pre, run, 47000, true, sr) == 47000, "after a cut at the short wait everything since it is taken");
        yes(AutoCut.startSamples(pre, run, 3L * sr, true, sr) == 3 * sr, "...up to 3 s");
        yes(AutoCut.startSamples(pre, run, 3L * sr + 1, true, sr) == pre + run, "...later speech is a recording of its own");
        yes(AutoCut.startSamples(pre, run, none, true, sr) == pre + run, "no recording before: no overflow");
        // no voice
        yes(!AutoCut.noVoice(3 * 2048, 0, sr), "three reads without a voiced one: kept (a quiet short reply)");
        yes(!AutoCut.noVoice(800 * 16 - 1, 0, sr), "just under 0.8 s: kept");
        yes(AutoCut.noVoice(800 * 16, 0, sr), "0.8 s of near sound without one voiced read: not recognised");
        yes(!AutoCut.noVoice(100000, 1, sr), "one voiced read: kept, however long");
        // the end is still a voice (device magi.652)
        float[] quietVoice = new float[3 * sr], ended = new float[3 * sr], softer = new float[3 * sr];
        for (int i = 0; i < 3 * sr; i++) {
            float v = (float) (0.02 * Math.sin(i * 0.05));
            quietVoice[i] = v;
            ended[i] = i < 2 * sr ? v : v / 50;
            softer[i] = i < 2 * sr ? v : v * 0.4f;
        }
        float[] voice = new float[47], none47 = new float[47], early = new float[47];
        java.util.Arrays.fill(voice, 0.9f);
        java.util.Arrays.fill(early, 0, 36, 0.9f);
        yes(AutoCut.goesOn(quietVoice, voice, sr), "a voice as loud as before up to the end: goes on");
        yes(!AutoCut.goesOn(quietVoice, none47, sr), "a sound that is no voice: ended");
        yes(!AutoCut.goesOn(quietVoice, early, sr), "no voice in the last 0.3 s: ended");
        yes(!AutoCut.goesOn(ended, voice, sr), "quiet: ended");
        yes(!AutoCut.goesOn(softer, voice, sr), "a voice less than half as loud (somebody farther away): ended");
        yes(!AutoCut.goesOn(new float[100], voice, sr) && !AutoCut.goesOn(quietVoice, new float[0], sr), "too short, not heard: ended");
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("all passed");
    }
}
