package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Three Nepali sentences (FLEURS, CC BY 4.0) as the features an encoder takes, with the text the CPU's encoder gives:
 * the Nepali encoder on the TPU is judged by them when it is opened. By the parts heard it could not be: where nobody
 * speaks Nepali nearly every part is empty, which tells nothing, and what the model writes for Japanese or noise is
 * chance on either side (device magi.652: 17 of 19 parts empty, one such text counted against the TPU, two end it).
 * Resources tpu/ne_check.bin (frames x 80 values in steps of 1/25, one byte each) and tpu/ne_check.txt (frames, tab,
 * text). Plain Java, tested on a PC.
 */
final class TpuSample {
    private static final int MELS = 80;
    private static final float STEP = 1 / 25f;

    final int frames;
    final String text;
    /** [T][80] frame-major, and 1 where there is sound */
    final float[] features = new float[TpuWindows.T * MELS], mask = new float[TpuWindows.T];

    private TpuSample(int frames, String text, byte[] values, int from) {
        this.frames = frames;
        this.text = text;
        for (int i = 0; i < frames * MELS; i++) features[i] = values[from + i] * STEP;
        Arrays.fill(mask, 0, frames, 1f);
    }

    static List<TpuSample> of(byte[] values, byte[] texts) {
        List<TpuSample> all = new ArrayList<>();
        int at = 0;
        for (String line : new String(texts, StandardCharsets.UTF_8).trim().split("\n")) {
            String[] f = line.split("\t");
            TpuSample s = new TpuSample(Integer.parseInt(f[0]), f[1], values, at);
            at += s.frames * MELS;
            all.add(s);
        }
        if (at != values.length) throw new IllegalArgumentException(values.length + " values for " + at);
        return all;
    }

    static List<TpuSample> nepali() throws java.io.IOException {
        try (java.io.InputStream b = TpuSample.class.getResourceAsStream("/tpu/ne_check.bin"); java.io.InputStream t = TpuSample.class.getResourceAsStream("/tpu/ne_check.txt")) {
            if (b == null || t == null) throw new java.io.IOException("no samples");
            return of(b.readAllBytes(), t.readAllBytes());
        }
    }

    /** whether {@code heard} is this sentence but for one letter in ten; the CPU's own encoder, in 8 bits, writes it to the letter */
    boolean alike(String heard) { return ParakeetTextDistance.of(text, heard) <= text.replaceAll("\\s", "").length() / 10; }
}
