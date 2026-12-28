package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** The cutting of a recording where another person speaks (plain Java, run by the release workflow). */
public class SpeakerPartsTest {
    static int fail = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) fail++;
    }

    public static void main(String[] args) {
        float[] pcm = new float[10 * SpeakerParts.FRAME + 7];
        for (int i = 0; i < pcm.length; i++) pcm[i] = i / 100_000f;

        check(SpeakerParts.split(pcm, new int[0])[0] == pcm && SpeakerParts.split(pcm, null)[0] == pcm, "one voice: the same array, so its counts are still found");
        float[][] p = SpeakerParts.split(pcm, new int[]{1000, 3000});
        check(p.length == 3 && p[0].length == 1000 && p[1].length == 2000 && p[2].length == pcm.length - 3000, "two cuts: three parts");
        check(p[1][0] == pcm[1000] && p[2][p[2].length - 1] == pcm[pcm.length - 1], "in order, nothing lost");
        for (int[] bad : new int[][]{{0}, {3000, 1000}, {pcm.length}, {pcm.length + 1}})
            check(SpeakerParts.split(pcm, bad)[0] == pcm, "cuts that cannot be (" + bad[0] + "): the whole recording");

        short[][] f = SpeakerParts.frames(pcm);
        check(f.length == 10 && f[0].length == SpeakerParts.FRAME, "whole frames only");
        float[] soft = new float[SpeakerParts.FRAME];
        soft[3] = -0.001f;
        check(SpeakerParts.frames(soft)[0][3] == -(Short.MAX_VALUE / 2), "soft sound is brought to half of full scale");
        check(SpeakerParts.frames(new float[SpeakerParts.FRAME])[0][3] == 0, "silence stays silence");

        boolean[] on = {false, true, false, true, true, false, false, false, false, false};
        float[] s = SpeakerParts.spoken(pcm, on, 100 * SpeakerParts.FRAME);
        check(s.length == 3 * SpeakerParts.FRAME && s[0] == pcm[SpeakerParts.FRAME] && s[SpeakerParts.FRAME] == pcm[3 * SpeakerParts.FRAME], "only the frames in which somebody speaks");
        check(SpeakerParts.spoken(pcm, on, 2 * SpeakerParts.FRAME).length == 2 * SpeakerParts.FRAME && SpeakerParts.spoken(pcm, new boolean[10], 9999).length == 0, "at most so much; none: nothing");

        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("SpeakerPartsTest: all passed");
    }
}
