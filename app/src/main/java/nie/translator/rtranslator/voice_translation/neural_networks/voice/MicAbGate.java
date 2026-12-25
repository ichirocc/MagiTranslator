package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.util.Log;

/**
 * magi.322, setting abCompareMic (A/B evaluation of the microphone processing, off by default): the same block levels
 * the live noise gate (A) sees also go to a shadow gate (B) whose threshold is capped at {@link #B_MAX_THRESHOLD}, for
 * the log only: what is recorded and recognised does not change. Device magi.320 16:32:30-16:33:00: next to a TV the
 * background rose to ~1500 and the threshold to 2007-2144 while the speaker's peaks were 1120-1955, so every
 * utterance was dropped as silence. Every {@link #REPORT_MS} with reads: one line "mic_ab gate ..." with the reads
 * the VAD heard as voice, how many of them A and B let through, and both thresholds; when B would have taken more,
 * the cap helps; when B also takes many reads without voice, it lets the room in.
 * magi.378 (desk check of the A/B): the line also says what A was. A_cap: the live gate's own cap in the window
 * (SceneControl's "voices" scene, magi.372, caps it at 1200 too: A and B are then the same gate, and no difference is
 * the cap's doing). levels: "denoised" when the gates read the level with the room's steady noise taken out
 * (gateDenoised, magi.375), "raw" when not, "mixed" when it changed; B's 1200 was chosen on raw levels.
 */
public final class MicAbGate {
    public static final String KEY = "abCompareMic";
    /** variant B: the threshold never over this (16-bit RMS); the quiet speakers of the device log peaked at 1100-2000 */
    static final double B_MAX_THRESHOLD = 1200;
    static final long REPORT_MS = 10000;

    private final NoiseGate b;
    private int voiceReads, aVoice, bVoice, quietReads, aQuiet, bQuiet, denoisedReads;
    private double aThrMax, bThrMax, aCapMin = Double.POSITIVE_INFINITY;
    /** BUG-27: a longer time between two reads is a pause (no recording), not listening */
    static final long MAX_READ_GAP_MS = 1000;
    private long lastRead = 0, activeMs = 0;

    private MicAbGate(double ratio) { b = new NoiseGate(ratio, B_MAX_THRESHOLD); }

    /** null when the setting is off */
    public static MicAbGate create(Context c, double ratio) {
        boolean on = c != null && androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, false);
        return on ? new MicAbGate(ratio) : null;
    }

    /**
     * One block, before the live gate observes it. {@code voiceHeard} = the VAD heard speech; {@code aNear} = the live
     * gate's verdict; {@code observeVoice} = the live gate is told about the voice (manual mode), so B is told the same;
     * {@code denoised} = the level is the denoised one (gateDenoised).
     */
    public void read(double level, boolean voiceHeard, boolean aNear, NoiseGate a, boolean observeVoice, boolean denoised) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastRead != 0 && now - lastRead <= MAX_READ_GAP_MS) activeMs += now - lastRead;
        lastRead = now;
        boolean bNear = b.isNear(level);
        if (voiceHeard) { voiceReads++; if (aNear) aVoice++; if (bNear) bVoice++; }
        else { quietReads++; if (aNear) aQuiet++; if (bNear) bQuiet++; }
        aThrMax = Math.max(aThrMax, a.threshold());
        bThrMax = Math.max(bThrMax, b.threshold());
        aCapMin = Math.min(aCapMin, a.maxThreshold());
        if (denoised) denoisedReads++;
        if (observeVoice) b.observe(level, voiceHeard); else b.observe(level);
        if (activeMs >= REPORT_MS) report();
    }

    private void report() {
        if (voiceReads > 0 || aQuiet > 0 || bQuiet > 0)
            Log.i("mic_ab", "gate voice_reads=" + voiceReads + " A=" + aVoice + " B=" + bVoice
                    + " quiet_reads=" + quietReads + " A_near=" + aQuiet + " B_near=" + bQuiet
                    + " A_thr_max=" + Math.round(aThrMax) + " B_thr_max=" + Math.round(bThrMax)
                    + " background=" + Math.round(b.background())
                    + " A_cap=" + (Double.isInfinite(aCapMin) ? "none" : String.valueOf(Math.round(aCapMin)))
                    + " levels=" + (denoisedReads == 0 ? "raw" : denoisedReads == voiceReads + quietReads ? "denoised" : "mixed")
                    + " ms=" + activeMs);
        clearCounts();
    }

    private void clearCounts() {
        voiceReads = aVoice = bVoice = quietReads = aQuiet = bQuiet = denoisedReads = 0;
        aThrMax = bThrMax = 0;
        aCapMin = Double.POSITIVE_INFINITY;
        activeMs = 0;
    }

    public void reset() { b.reset(); lastRead = 0; clearCounts(); }
}
