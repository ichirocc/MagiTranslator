package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * Setting "tvSkip" (trial, off): the path of a TV between the phone's two microphones, learnt while only the TV
 * sounds, and the parts in which nothing but that TV sounds.
 *
 * A TV 2 m or more away reaches the microphones mostly as the room's echo, so aiming by direction lowers it by about
 * 1 dB only (desk simulation 12-28). Its whole path (direct sound and echo, 512 ms frames) is the same from read to
 * read while the TV and the phone stay put, though: the right channel predicted from the left with that path leaves
 * little of the TV and most of a person who speaks from anywhere else. Every 100 ms the share of the right channel
 * that the path does not explain is measured; a part whose frames are mostly "only the TV" is not recognised. The
 * audio itself is never changed, so every person's voice reaches the recognizer as before.
 *
 * Desk simulation (3 people at 0.6-1.6 m, a TV at 2.3-3.3 m, echo 0.3-0.5 s, microphones 7 or 14 cm apart):
 * 1 of 549 person turns dropped, 279 of 303 TV-only stretches dropped. Learnt without being told when the TV is
 * alone it takes a person who talks on and on for the TV, hence the learning window right after the switch is
 * turned on. Plain Java; one learnt path per process (held while the app runs, never stored).
 */
public final class TvPath {
    /** frame length (samples, 16 kHz): long enough to hold most of a living room's echo */
    static final int FRAME = 8192;
    /** one frame every read of this many samples (100 ms) */
    static final int HOP = 1600;
    /** frames learnt after the switch is turned on (10 s of the TV alone) */
    static final int LEARN_FRAMES = 100;
    /** a frame is "only the TV" when the path leaves less than this much of the right channel */
    static final double TV_ONLY_DB = -8.0;
    /** a part is dropped when at least this share of its frames is "only the TV" */
    public static final double DROP_SHARE = 0.8;
    /** a part shorter than this many frames is never dropped */
    static final int MIN_FRAMES = 10;

    private static final int BINS = FRAME / 2 + 1;
    private static volatile double[] pathRe, pathIm;   //null: nothing learnt yet
    private static volatile boolean forget = false;

    private final float[] left = new float[FRAME], right = new float[FRAME];
    private final double[] window = new double[FRAME];
    private final double[] lr = new double[FRAME], li = new double[FRAME], rr = new double[FRAME], ri = new double[FRAME];
    private final double[] numRe = new double[BINS], numIm = new double[BINS], den = new double[BINS];
    private int head = 0, filled = 0, sinceFrame = 0, learnLeft = 0;
    private int partFrames = 0, partTv = 0;
    private double lastDb = 0;

    public TvPath() {
        for (int i = 0; i < FRAME; i++) window[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / FRAME);
    }

    /** the switch was changed: the next recording with it on learns the TV again */
    public static void forget() { forget = true; pathRe = null; pathIm = null; }

    public static boolean learnt() { return pathRe != null; }

    /** a recording starts with the switch on: learn now when nothing is learnt yet */
    public void start() {
        if (forget || pathRe == null) {
            forget = false; pathRe = null; pathIm = null;
            java.util.Arrays.fill(numRe, 0); java.util.Arrays.fill(numIm, 0); java.util.Arrays.fill(den, 0);
            learnLeft = LEARN_FRAMES;
        }
        head = 0; filled = 0; sinceFrame = 0; resetPart();
    }

    public boolean learning() { return learnLeft > 0; }

    /** stereo[0..2*frames) interleaved L,R */
    public void feed(float[] stereo, int frames) {
        for (int i = 0; i < frames; i++) {
            left[head] = stereo[2 * i]; right[head] = stereo[2 * i + 1];
            head = (head + 1) % FRAME;
            if (filled < FRAME) filled++;
            if (filled == FRAME && ++sinceFrame >= HOP) { sinceFrame = 0; frame(); }
        }
    }

    private void frame() {
        for (int i = 0; i < FRAME; i++) {
            int k = (head + i) % FRAME;   //oldest first
            lr[i] = left[k] * window[i]; li[i] = 0; rr[i] = right[k] * window[i]; ri[i] = 0;
        }
        SpectralLevel.fft(lr, li); SpectralLevel.fft(rr, ri);
        if (learnLeft > 0) {
            for (int b = 0; b < BINS; b++) {
                numRe[b] += rr[b] * lr[b] + ri[b] * li[b];
                numIm[b] += ri[b] * lr[b] - rr[b] * li[b];
                den[b] += lr[b] * lr[b] + li[b] * li[b];
            }
            if (--learnLeft == 0) {
                double[] re = new double[BINS], im = new double[BINS];
                for (int b = 0; b < BINS; b++) { double d = den[b] + 1e-12; re[b] = numRe[b] / d; im[b] = numIm[b] / d; }
                pathIm = im; pathRe = re;
            }
            return;
        }
        double[] hr = pathRe, hi = pathIm;
        if (hr == null || hi == null) return;
        double left2 = 0, all = 0;
        for (int b = 0; b < BINS; b++) {
            double pr = hr[b] * lr[b] - hi[b] * li[b], pi = hr[b] * li[b] + hi[b] * lr[b];
            double er = rr[b] - pr, ei = ri[b] - pi;
            left2 += er * er + ei * ei; all += rr[b] * rr[b] + ri[b] * ri[b];
        }
        lastDb = 10 * Math.log10((left2 + 1e-12) / (all + 1e-12));
        partFrames++;
        if (lastDb < TV_ONLY_DB) partTv++;
    }

    /** the part handed on next starts here */
    public void resetPart() { partFrames = 0; partTv = 0; }

    /** share of the part's frames that were only the TV (0 when nothing is learnt or the part is short) */
    public double partShare() { return partFrames < MIN_FRAMES ? 0 : (double) partTv / partFrames; }

    public boolean dropPart() { return learnt() && partShare() >= DROP_SHARE; }

    public int partFrames() { return partFrames; }

    public double lastDb() { return lastDb; }
}
