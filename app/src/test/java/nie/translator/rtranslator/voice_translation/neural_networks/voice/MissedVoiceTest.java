package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** plain-Java test (CI: javac + java) */
public class MissedVoiceTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static int looks(MissedVoice m, int reads, int samples, int loudEvery) {
        int n = 0;
        for (int i = 0; i < reads; i++) if (m.read(samples, loudEvery > 0 && i % loudEvery == 0)) n++;
        return n;
    }

    public static void main(String[] a) {
        MissedVoice m = new MissedVoice();
        check(looks(m, 400, 1024, 0) == 0, "nothing over the gate: never heard again");
        check(looks(m, 400, 1024, 8) == 0, "4 loud reads in 2 s are too few");
        m.reset();
        int n = looks(m, 80, 1024, 1);
        check(n >= 9 && n <= 10, "loud without a voice: twice a second (" + n + " in 5 s)");
        m.reset();
        n = looks(m, 40, 2048, 1);
        check(n >= 9 && n <= 10, "the same with reads of 2048 samples (" + n + ")");
        m.reset();
        check(!m.read(1024, true), "from nothing after a reset");

        for (int i = 0; i < 5; i++) m.loud(1024, true);
        check(!m.likely(), "5 loud reads: too few");
        m.loud(1024, true);
        m.reset();
        check(m.likely(), "6 in the last second, also while the search is kept back");
        for (int i = 0; i < 10; i++) m.loud(1024, false);
        check(m.likely(), "still within the second");
        m.loud(1024, false);
        check(!m.likely(), "a second later the sound is gone");

        float[] v = {0.1f, 0.5f, 0.6f, 0.9f, 0.2f};
        check(MissedVoice.frames(v) == 2 && MissedVoice.first(v) == 2 && MissedVoice.first(new float[3]) == -1, "frames over 0.5");

        short[] w = new short[1100];
        w[3] = -1000; w[600] = 500;
        short[][] l = MissedVoice.louder(w, 512);
        check(l.length == 2 && l[0][3] == -8000 && l[1][88] == 4000, "8 times at most, whole frames only");
        w[3] = -4000;
        check(MissedVoice.louder(w, 512)[0][3] == -16000, "the peak at 16000");
        w[3] = Short.MIN_VALUE;
        check(MissedVoice.louder(w, 512)[0][3] == Short.MIN_VALUE, "a loud sound as it is");
        System.out.println("MissedVoiceTest ok");
    }
}
