package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Random;

/** a voice reaching the right microphone 5 samples before the left, independent noise on each */
public class BeamformerTest {
    static int failures = 0;
    static void yes(boolean c, String what) { if (c) System.out.println("ok   " + what); else { failures++; System.out.println("FAIL " + what); } }

    public static void main(String[] a) {
        Random rnd = new Random(3);
        int n = 16384, read = 1024, delay = 5;
        float[] voice = new float[n + 32];
        double ph = 0;
        for (int i = 0; i < voice.length; i++) { ph += 2 * Math.PI * (150 + 50 * Math.sin(i / 800.0)) / 16000; voice[i] = (float) (0.3 * Math.sin(ph) + 0.15 * Math.sin(3 * ph) + 0.05 * rnd.nextGaussian()); }
        float[] stereo = new float[2 * n], nl = new float[n];
        for (int i = 0; i < n; i++) {
            nl[i] = (float) (0.1 * rnd.nextGaussian());
            stereo[2 * i] = voice[i + 16] + nl[i];                       // left hears it later
            stereo[2 * i + 1] = voice[i + 16 + delay] + (float) (0.1 * rnd.nextGaussian());
        }
        Beamformer b = new Beamformer();
        float[] out = new float[n];
        float[] chunk = new float[2 * read];
        for (int s = 0; s < n; s += read) { System.arraycopy(stereo, 2 * s, chunk, 0, 2 * read); b.process(chunk, read, out, s); }
        yes(b.lag() == -delay || b.lag() == delay, "steered at the voice's delay (" + b.lag() + ")");
        // SNR of the output vs the left channel alone (second half, steady state)
        double sv = 0, sn = 0, ov = 0, on = 0;
        for (int i = n / 2; i < n; i++) {
            double v = voice[i + 16 - Beamformer.MAX_LAG];
            double o = out[i];
            ov += v * v; on += (o - v) * (o - v);
            sv += voice[i + 16] * voice[i + 16]; sn += nl[i] * nl[i];
        }
        double gain = 10 * Math.log10(ov / on) - 10 * Math.log10(sv / sn);
        System.out.printf("SNR gain %.1f dB%n", gain);
        yes(gain > 2.0, "about 3 dB better than one microphone");
        // pure noise: no steering
        Beamformer q = new Beamformer();
        for (int s = 0; s < n; s += read) { for (int i = 0; i < 2 * read; i++) chunk[i] = (float) rnd.nextGaussian(); q.process(chunk, read, out, 0); }
        yes(q.lag() == 0, "uncorrelated noise does not steer");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
