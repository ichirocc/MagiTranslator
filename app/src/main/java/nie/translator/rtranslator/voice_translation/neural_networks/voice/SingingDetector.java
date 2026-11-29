package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Tells singing from speech in a recording, so that a song (someone singing nearby, a radio, a recreation
 * session in a care home) is not translated.
 * <p>
 * Speech moves its pitch all the time: within a syllable it rises or falls by a few semitones, and voiced
 * stretches are short, broken by consonants and pauses. Singing holds each note: the pitch stays within about
 * a semitone (vibrato included) for {@link #NOTE_MS} ms or more, note after note, at different pitches (a
 * melody). A recording is singing when it is at least {@link #MIN_SECONDS} s long, mostly voiced, and at least
 * {@link #MIN_NOTE_SHARE} of its voiced time is in held notes, of which there are at least {@link #MIN_NOTES}
 * moving in steps of a melody. One drawn-out word (「はーい」) is a single held note and is not enough.
 * <p>
 * The pitch of each frame comes from the normalised autocorrelation of the audio downsampled to 8 kHz.
 * Plain Java (no Android), stateless.
 */
public final class SingingDetector {
    /** a held note lasts at least this long */
    static final int NOTE_MS = 300;
    /** a note's frames stay within this many semitones of its mean (vibrato is about +-0.5) */
    static final double NOTE_SPREAD_SEMITONES = 0.8;
    /** a note's vibrato-free pitch stays within this many semitones of its level (speech glides further) */
    static final double NOTE_LEVEL_SEMITONES = 0.35;
    /** frames averaged to remove vibrato: 9 x 20 ms, about one vibrato period */
    static final int SMOOTH_FRAMES = 9;
    /** recordings shorter than this are never judged singing (a short reply can sound sung) */
    static final double MIN_SECONDS = 2.5;
    /** share of the voiced frames that must lie in held notes (high: a song missed is translated, which is the
     *  lesser harm than speech dropped) */
    static final double MIN_NOTE_SHARE = 0.7;
    /** share of the frames with sound that must be voiced */
    static final double MIN_VOICED_SHARE = 0.55;
    /** a held note this many semitones from the one before is a step of a melody */
    static final double STEP_SEMITONES = 0.8;
    /** share of the changes from one held note to the next that must be steps */
    static final double MIN_STEP_SHARE = 0.5;
    /** held notes needed */
    static final int MIN_NOTES = 3;

    private static final int RATE = 8000;              // after downsampling
    private static final int FRAME = 320;              // 40 ms
    private static final int HOP = 160;                // 20 ms
    private static final int MIN_LAG = RATE / 1000;    // 1000 Hz
    private static final int MAX_LAG = RATE / 70;      // 70 Hz
    private static final double VOICED_CORRELATION = 0.6;

    private SingingDetector() {}

    /** @param audio samples in [-1, 1] at {@code sampleRate} (16000 in the app) */
    public static boolean isSinging(float[] audio, int sampleRate) {
        if (audio == null || sampleRate <= 0 || audio.length < MIN_SECONDS * sampleRate) return false;
        double[] x = downsample(audio, sampleRate);
        int frames = (x.length - FRAME) / HOP + 1;
        if (frames <= 0) return false;
        double[] energy = new double[frames];
        double maxEnergy = 0;
        for (int f = 0; f < frames; f++) {
            double e = 0;
            for (int i = 0; i < FRAME; i++) { double v = x[f * HOP + i]; e += v * v; }
            energy[f] = e / FRAME;
            maxEnergy = Math.max(maxEnergy, energy[f]);
        }
        if (maxEnergy <= 1e-8) return false;
        // pitch in semitones per frame, NaN where unvoiced or silent
        double[] pitch = new double[frames];
        int sounding = 0, voiced = 0;
        for (int f = 0; f < frames; f++) {
            pitch[f] = Double.NaN;
            if (energy[f] < maxEnergy * 0.01 || energy[f] < 1e-7) continue;   // 20 dB below the loudest frame: a pause
            sounding++;
            double hz = pitchHz(x, f * HOP);
            if (hz > 0) { pitch[f] = 12 * Math.log(hz / 440.0) / Math.log(2); voiced++; }
        }
        if (sounding == 0 || voiced < MIN_VOICED_SHARE * sounding) return false;
        // vibrato (about 5.5 Hz) averaged out: the mean pitch over about one vibrato period around each frame
        double[] smooth = new double[frames];
        int half = SMOOTH_FRAMES / 2;
        for (int k = 0; k < frames; k++) {
            smooth[k] = Double.NaN;
            if (Double.isNaN(pitch[k])) continue;
            double sum = 0;
            int c = 0;
            for (int j = Math.max(0, k - half); j <= Math.min(frames - 1, k + half); j++) {
                if (!Double.isNaN(pitch[j])) { sum += pitch[j]; c++; }
            }
            smooth[k] = sum / c;
        }
        // held notes: runs of voiced frames whose smoothed pitch stays level, and whose raw pitch stays within
        // the vibrato's spread of it
        int minFrames = NOTE_MS / (1000 * HOP / RATE);
        int inNotes = 0, notes = 0, steps = 0;
        double lastNote = Double.NaN;
        int f = 0;
        while (f < frames) {
            if (Double.isNaN(pitch[f])) { f++; continue; }
            double sum = pitch[f];
            int end = f + 1;
            double level = smooth[f];
            while (end < frames && !Double.isNaN(pitch[end])
                    && Math.abs(smooth[end] - level) <= NOTE_LEVEL_SEMITONES
                    && Math.abs(pitch[end] - sum / (end - f)) <= NOTE_SPREAD_SEMITONES) {
                sum += pitch[end];
                level = (level * (end - f) + smooth[end]) / (end - f + 1);
                end++;
            }
            int len = end - f;
            if (len >= minFrames) {
                inNotes += len;
                notes++;
                double mean = sum / len;
                if (!Double.isNaN(lastNote) && Math.abs(mean - lastNote) >= STEP_SEMITONES) steps++;
                lastNote = mean;
            }
            f = end;
        }
        // a melody moves from note to note in steps of the scale; level speech drifts by less
        return notes >= MIN_NOTES && steps >= MIN_STEP_SHARE * (notes - 1) && inNotes >= MIN_NOTE_SHARE * voiced;
    }

    private static double[] downsample(float[] audio, int sampleRate) {
        double step = (double) sampleRate / RATE;
        int n = (int) (audio.length / step);
        double[] out = new double[n];
        int width = Math.max(1, (int) Math.round(step));
        for (int i = 0; i < n; i++) {
            int start = (int) (i * step);
            double s = 0;
            int c = 0;
            for (int k = 0; k < width && start + k < audio.length; k++, c++) s += audio[start + k];   // box filter
            out[i] = c == 0 ? 0 : s / c;
        }
        return out;
    }

    /** the frame's fundamental frequency, or 0 when it is not clearly periodic */
    private static double pitchHz(double[] x, int start) {
        int maxLag = Math.min(MAX_LAG, FRAME - 1);
        double[] r = new double[maxLag + 2];
        double best = 0;
        for (int lag = MIN_LAG; lag <= maxLag + 1 && lag < FRAME; lag++) {
            double xy = 0, xx = 0, yy = 0;
            for (int i = 0; i + lag < FRAME; i++) {
                double a = x[start + i], b = x[start + i + lag];
                xy += a * b; xx += a * a; yy += b * b;
            }
            r[lag] = xx > 0 && yy > 0 ? xy / Math.sqrt(xx * yy) : 0;
            if (lag <= maxLag) best = Math.max(best, r[lag]);
        }
        if (best < VOICED_CORRELATION) return 0;
        // the first peak near the best one (a multiple of the period scores about as well: avoid octave errors)
        for (int lag = MIN_LAG + 1; lag < maxLag; lag++) {
            if (r[lag] >= 0.9 * best && r[lag] >= r[lag - 1] && r[lag] >= r[lag + 1]) {
                double den = r[lag - 1] - 2 * r[lag] + r[lag + 1];
                double shift = den != 0 ? 0.5 * (r[lag - 1] - r[lag + 1]) / den : 0;   // parabolic interpolation
                if (shift > 0.5 || shift < -0.5) shift = 0;
                return RATE / (lag + shift);
            }
        }
        return 0;
    }
}
