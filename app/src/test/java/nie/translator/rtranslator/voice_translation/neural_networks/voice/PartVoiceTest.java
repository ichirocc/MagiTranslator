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
        }
        System.out.println("PartVoiceTest ok");
    }
}
