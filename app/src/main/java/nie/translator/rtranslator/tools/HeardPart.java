package nie.translator.rtranslator.tools;

/**
 * One part of speech handed to the recognizer and not recognised yet, with what is needed to recognise it. While several
 * parts wait it is kept as 16 bit (half the memory), scaled to its own loudest sample so that quiet speech keeps its
 * detail. Plain Java: unit-tested without Android.
 */
public final class HeardPart {
    /** the languages it is recognised in; second null: one language */
    public final String language1, language2;
    /** the recording it belongs to (Recognizer.recognize), 0: none */
    public final int contextKey;
    /** when it was handed on, wall clock */
    public final long time;
    public final int samples;
    /** its number in the trial rustFlowShadow (FlowShadow), 0 when off; a part read back from the screen-off store
     *  gets a new one there (not saved) */
    public volatile long flowPart;
    /** the number of its utterance (UtteranceTimeline), told with its answer; 0: none given */
    public volatile int utterance;
    private float[] raw;
    private short[] packed;
    private float scale;

    public HeardPart(float[] raw, String language1, String language2, int contextKey, long time) {
        this.raw = raw;
        this.samples = raw.length;
        this.language1 = language1;
        this.language2 = language2;
        this.contextKey = contextKey;
        this.time = time;
    }

    HeardPart(short[] packed, float scale, String language1, String language2, int contextKey, long time) {
        this.packed = packed;
        this.scale = scale;
        this.samples = packed.length;
        this.language1 = language1;
        this.language2 = language2;
        this.contextKey = contextKey;
        this.time = time;
    }

    /** the sound as it was handed on, null once packed */
    public synchronized float[] raw() { return raw; }

    public synchronized boolean isPacked() { return raw == null; }

    /** keeps only the 16-bit form from now on */
    public synchronized void pack() {
        if (raw == null) return;
        scale = scaleOf(raw);
        packed = toShorts(raw, scale);
        raw = null;
    }

    /** the 16-bit form; the sound itself stays as it is */
    synchronized short[] shorts() { return raw == null ? packed : toShorts(raw, scaleOf(raw)); }

    synchronized float scale() { return raw == null ? scale : scaleOf(raw); }

    /** the sound for the recognizer: the array handed on, or a new one from the 16-bit form */
    public synchronized float[] sound() {
        if (raw != null) return raw;
        float[] out = new float[packed.length];
        for (int i = 0; i < out.length; i++) out[i] = packed[i] * scale;
        return out;
    }

    private static float scaleOf(float[] x) {
        float peak = 0;
        for (float v : x) { float a = Math.abs(v); if (a > peak) peak = a; }
        return peak == 0 ? 1f : peak / 32767f;
    }

    private static short[] toShorts(float[] x, float scale) {
        short[] out = new short[x.length];
        for (int i = 0; i < x.length; i++) out[i] = (short) Math.max(-32767, Math.min(32767, Math.round(x[i] / scale)));
        return out;
    }
}
