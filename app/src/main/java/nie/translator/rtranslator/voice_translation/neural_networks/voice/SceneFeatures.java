package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Arrays;

/**
 * magi.362 (phase 1 of the acoustic scene work, measurement only): cheap features of the background sound of one
 * recorded part, and a rule-based guess of the scene (quiet / vehicle / voices / noisy), written to the log with setting
 * "sceneLog" (off by default) next to the part's result. Nothing here changes what is recorded or recognised: the
 * device logs are read against the misrecognitions first, and only settings that a scene is shown to need are tried.
 * <p>
 * The part is cut in 20 ms frames. The quietest 30 % stand for the background (the part keeps some silence before
 * and after the speech): its level, how much of its energy is below about 300 Hz (engine and road rumble), how often
 * it crosses zero, and whether it is periodic (a TV, radio or people talking behind the speaker). The loudest 10 %
 * stand for the speech; their difference with the background is an SNR estimate. Plain Java: unit-tested.
 */
public final class SceneFeatures {
    public final double backgroundDb, speechDb, snrDb, lowRatio, zeroCrossRate, backgroundVoicing;
    public final String scene;

    private SceneFeatures(double backgroundDb, double speechDb, double lowRatio, double zeroCrossRate, double backgroundVoicing) {
        this.backgroundDb = backgroundDb;
        this.speechDb = speechDb;
        this.snrDb = speechDb - backgroundDb;
        this.lowRatio = lowRatio;
        this.zeroCrossRate = zeroCrossRate;
        this.backgroundVoicing = backgroundVoicing;
        this.scene = guess(backgroundDb, lowRatio, backgroundVoicing);
    }

    // first guesses, to be set from the device logs (dBFS of the 20 ms frames; full scale sine = -3 dB)
    static final double QUIET_DB = -55, LOW_RATIO_VEHICLE = 0.8;

    static String guess(double backgroundDb, double lowRatio, double backgroundVoicing) {
        if (backgroundDb < QUIET_DB) return "quiet";
        // before the voices: deep rumble also reads as periodic (a car in the test: voicing 0.78), while a voice keeps
        // most of its energy above 300 Hz
        if (lowRatio >= LOW_RATIO_VEHICLE) return "vehicle";
        if (backgroundVoicing >= Voicing.VOICED) return "voices";
        return "noisy";
    }

    /** null for a part shorter than 0.3 s */
    public static SceneFeatures of(float[] audio, int sampleRate) {
        if (audio == null || sampleRate <= 0) return null;
        int frame = sampleRate / 50, n = audio.length / frame;
        if (n < 15) return null;
        // one-pole low-pass at about 300 Hz, over the whole part (no restart at frame edges)
        double a = Math.exp(-2 * Math.PI * 300.0 / sampleRate), y = 0;
        double[] energy = new double[n], low = new double[n];
        int[] crossings = new int[n];
        for (int f = 0; f < n; f++) {
            double e = 0, l = 0;
            int z = 0;
            for (int i = f * frame; i < (f + 1) * frame; i++) {
                double x = audio[i];
                y = (1 - a) * x + a * y;
                e += x * x;
                l += y * y;
                if (i > 0 && (audio[i] >= 0) != (audio[i - 1] >= 0)) z++;
            }
            energy[f] = e / frame;
            low[f] = l / frame;
            crossings[f] = z;
        }
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, (p, q) -> Double.compare(energy[p], energy[q]));
        int quiet = Math.max(1, n * 3 / 10), loud = Math.max(1, n / 10);
        double bgE = 0, bgLow = 0, bgZ = 0, spE = 0;
        boolean[] isBg = new boolean[n];
        for (int k = 0; k < quiet; k++) { int f = order[k]; bgE += energy[f]; bgLow += low[f]; bgZ += crossings[f]; isBg[f] = true; }
        for (int k = n - loud; k < n; k++) spE += energy[order[k]];
        // the background frames in time order, joined: periodic if a voice runs behind the speaker
        float[] bg = new float[quiet * frame];
        int at = 0;
        for (int f = 0; f < n; f++) if (isBg[f]) { System.arraycopy(audio, f * frame, bg, at, frame); at += frame; }
        return new SceneFeatures(db(bgE / quiet), db(spE / loud), bgE <= 0 ? 0 : Math.min(1, bgLow / bgE),
                bgZ / quiet / frame * sampleRate, Voicing.periodicity(bg, sampleRate));
    }

    static double db(double meanSquare) { return meanSquare <= 1e-12 ? -120 : 10 * Math.log10(meanSquare); }

    /** the log line ("scene" tag): numbers only, no audio and no text */
    public String line(long ms) {
        return String.format(java.util.Locale.ROOT, "scene=%s bg=%.1fdB speech=%.1fdB snr=%.1fdB low=%.2f zcr=%.0f/s bgVoicing=%.2f (%d ms)",
                scene, backgroundDb, speechDb, snrDb, lowRatio, zeroCrossRate, backgroundVoicing, ms);
    }
}
