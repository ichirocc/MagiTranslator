package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** plain-Java test (CI: javac + java); with an argument (the native library is loaded) the model is run too */
public class PartVoiceTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] a) throws Exception {
        float[] x = new float[1025];
        for (int i = 0; i < x.length; i++) x[i] = i + 1;
        float[] f = PartVoice.frames(x);
        check(f.length == 3 * 576, "three frames for 1025 samples: " + f.length);
        check(f[0] == 0 && f[63] == 0 && f[64] == 1 && f[575] == 512, "silence before the first sample");
        check(f[576] == 449 && f[576 + 64] == 513 && f[2 * 576 - 1] == 1024, "the last 64 samples come again");
        check(f[2 * 576] == 961 && f[2 * 576 + 64] == 1025 && f[2 * 576 + 65] == 0 && f[3 * 576 - 1] == 0, "silence after the last sample");
        check(PartVoice.frames(new float[0]).length == 0 && PartVoice.frames(new float[512]).length == 576, "none and one");
        float[] soft = new float[20000], loud = new float[20000];
        for (int i = 12000; i < 18000; i++) { soft[i] = 0.002f * (float) Math.sin(i * 0.2); loud[i] = 0.1f * (float) Math.sin(i * 0.2); }
        check(PartVoice.forCheck(loud) == loud, "a loud part is heard as it is");
        float[] louder = PartVoice.forCheck(soft);
        check(louder != soft && Math.abs(louder[15000] - soft[15000] * PartVoice.SOFT_GAIN) < 1e-6 && soft[15000] == 0.002f * (float) Math.sin(15000 * 0.2), "a soft part: a louder copy, the part unchanged");
        check(PartVoice.forCheck(new float[0]).length == 0 && PartVoice.forCheck(new float[700]).length == 700, "none and a short one");
        if (a.length > 0) {
            //a voice-like sound (130 Hz with overtones, four beats a second) and silence; onnxruntime gives 0.93 and 0.01
            float[] v = new float[48000];
            double phase = 0;
            for (int i = 0; i < v.length; i++) {
                double t = i / 16000.0;
                phase += 2 * Math.PI * 130 * (1 + .05 * Math.sin(2 * Math.PI * 3 * t)) / 16000;
                for (int k = 1; k < 25; k++) v[i] += .1 * (.5 + .5 * Math.sin(8 * Math.PI * t)) * Math.sin(k * phase) / k * Math.exp(-Math.pow((k * 130 - 600) / 700.0, 2));
            }
            float voice = PartVoice.highest(v), silence = PartVoice.highest(new float[5000]);
            System.out.println("voice " + voice + ", silence " + silence);
            check(voice > 0.9f && silence < 0.05f, "the model tells them apart");
            check(PartVoice.highest(new float[0]) == 0, "no sound");
            float[] ended = java.util.Arrays.copyOf(v, 48000);
            java.util.Arrays.fill(ended, 24000, 48000, 0);
            check(PartVoice.goesOnAfter(v, 32000) && !PartVoice.goesOnAfter(ended, 32000), "after the sound heard ahead: the voice goes on, or has ended");
            float[] behind = v.clone();
            for (int i = 32000; i < 48000; i++) behind[i] *= 0.1f;
            check(!PartVoice.goesOnAfter(behind, 32000), "20 dB softer: somebody else, farther away");
            check(!PartVoice.goesOnAfter(v, 47000) && !PartVoice.goesOnAfter(v, 48000) && !PartVoice.goesOnAfter(v, 0), "too little after it");
            for (int i = 0; i < v.length; i++) v[i] *= 0.001f;
            float as = PartVoice.highest(v), raised = PartVoice.highest(PartVoice.forCheck(v));
            System.out.println("the same voice 60 dB softer " + as + ", as the check hears it " + raised);
            check(raised >= PartVoice.VOICE && raised > as, "a soft voice is a voice");
        }
        System.out.println("PartVoiceTest ok");
    }
}
