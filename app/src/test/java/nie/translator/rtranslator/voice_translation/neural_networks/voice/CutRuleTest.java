package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Random;

/** CutRule, and with the path of the native library as the argument: the same answers as flow::cut::choose in Rust. */
public class CutRuleTest {
    private static int bad;
    private static void is(int want, int got, String what) {
        if (want != got) { bad++; System.out.println("FAIL " + what + ": " + got + ", not " + want); } else System.out.println("ok   " + what);
    }

    static CutRule.State state() {
        CutRule.State s = new CutRule.State();
        s.flags = CutRule.MANUAL | CutRule.SPLITTING | CutRule.KEEP_LISTENING | CutRule.END_AT_SENTENCE;
        s.samples = 6 * 16000; s.sampleRate = 16000; s.now = 100_000; s.voiceStart = 94_000; s.speechTimeout = 1300;
        s.lastSpeech = 99_900; s.lastCut = 90_000; s.lastRecognised = 90_000; s.sessionStart = 1; s.partSpeechStart = 94_500;
        return s;
    }

    /** a state near the borders of the rule */
    static CutRule.State random(Random r) {
        CutRule.State s = new CutRule.State();
        s.flags = r.nextInt(32);
        s.sampleRate = r.nextInt(20) == 0 ? 0 : 16000;
        s.now = 1_000_000 + r.nextInt(100_000);
        s.samples = near(r, 16, 4000, 5000, 10_000, 15_000, 29_000);
        s.voiceStart = s.now - near(r, 1, 1000, 29_000);
        s.preRoll = r.nextInt(3) * 500;
        s.speechTimeout = 1000 + r.nextInt(4) * 300;
        s.lastSpeech = r.nextInt(6) == 0 ? 0 : s.now - near(r, 1, 300, 1000, 1500, 2000);
        s.lastCut = r.nextInt(6) == 0 ? 0 : s.now - near(r, 1, 1000, 1500, 6000);
        s.lastRecognised = r.nextInt(4) == 0 ? 0 : s.now - near(r, 1, 5000, 600_000);
        s.sessionStart = s.now - near(r, 1, 5000, 600_000);
        s.aheadAt = r.nextInt(3) == 0 ? 0 : s.lastSpeech + r.nextInt(3) * 300 - 300;
        s.sentenceFor = r.nextBoolean() ? s.aheadAt : 0;
        s.partSpeechStart = r.nextInt(5) == 0 ? 0 : s.now - near(r, 1, 4000);
        return s;
    }

    private static int near(Random r, int scale, int... at) {
        int v = at[r.nextInt(at.length)];
        return Math.max(0, (r.nextInt(3) == 0 ? r.nextInt(2 * v) : v + r.nextInt(5) - 2) * scale + (scale > 1 ? r.nextInt(3) - 1 : 0));
    }

    public static void main(String[] a) {
        CutRule.State s = state();
        is(CutRule.GO_ON, CutRule.choose(s), "somebody speaks");
        s.lastSpeech = 98_900; is(CutRule.PAUSE, CutRule.choose(s), "a pause after a long enough part");
        s.partSpeechStart = 97_000; is(CutRule.GO_ON, CutRule.choose(s), "a pause after a short part");
        s = state(); s.lastSpeech = 98_400; is(CutRule.STOPPED, CutRule.choose(s), "the speaker stopped");
        s.flags = CutRule.MANUAL; is(CutRule.QUIET_END, CutRule.choose(s), "one utterance: it ends");
        s = state(); s.lastSpeech = 99_600; s.aheadAt = s.sentenceFor = 99_900; is(CutRule.SENTENCE, CutRule.choose(s), "a whole sentence heard ahead");
        s = state(); s.samples = 15 * 16000 + 1; is(CutRule.PART_CAP, CutRule.choose(s), "the length cap");
        s.samples = 30 * 16000; is(CutRule.CAP, CutRule.choose(s), "the recording's cap while somebody speaks");
        s.lastSpeech = 80_000; is(CutRule.SKIP_ALL, CutRule.choose(s), "the recording's cap, nobody spoke since the cut");
        s = state(); s.lastSpeech = 80_000; is(CutRule.SKIP_SILENCE, CutRule.choose(s), "silence is not kept");
        s = state(); s.flags = CutRule.LATENCY_GUARDS; s.samples = 11 * 16000; is(CutRule.AUTO_CAP, CutRule.choose(s), "automatic recording at its cap");
        if (a.length > 0) {
            System.load(a[0]);
            Random r = new Random(7);
            long[] seen = new long[12];
            int different = 0;
            for (int i = 0; i < 3_000_000; i++) {
                CutRule.State t = random(r);
                int java = CutRule.choose(t);
                seen[java]++;
                if (java != CutRule.nativeChoose(t.flags, t.samples, t.sampleRate, t.now, t.voiceStart, t.preRoll, t.speechTimeout, t.lastSpeech, t.lastCut,
                        t.lastRecognised, t.sessionStart, t.aheadAt, t.sentenceFor, t.partSpeechStart)) different++;
            }
            System.out.println("each answer: " + java.util.Arrays.toString(seen));
            is(0, different, "the answers of Rust that differ");
        }
        System.out.println(bad == 0 ? "ALL PASSED" : bad + " FAILED");
        if (bad > 0) System.exit(1);
    }
}
