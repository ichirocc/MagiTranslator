package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/**
 * magi.372 (setting sceneControl, off by default, pending measurement): the microphone set by the background sound.
 * SceneFeatures guesses the scene of each recognised part (magi.362); a scene is taken only when ENTER_PARTS parts in a
 * row agree, and left only after LEAVE_PARTS parts that disagree. The filter changed by a scene changes the features the
 * next guess reads (a higher high-pass leaves less rumble: "vehicle" would read as "noisy" and switch back), so leaving
 * needs more evidence than entering: no flapping between parts.
 * <ul>
 * <li>vehicle (engine and road rumble): high-pass at VEHICLE_HIGH_PASS_HZ instead of 80 Hz. Speech keeps its
 *     intelligibility above it; the rumble no longer raises the noise gate over a near voice nor goes into the model.</li>
 * <li>voices (a TV, people talking behind): the noise gate's threshold capped at VOICES_GATE_CAP (magi.322 variant B:
 *     a TV raised the threshold over the speaker's own peaks and every utterance was dropped as silence).</li>
 * <li>quiet, noisy: the defaults (the device's noise suppression and the beamformer need the recording reopened: not
 *     switched per scene).</li>
 * </ul>
 * Plain Java: unit-tested (SceneControlTest).
 */
public final class SceneControl {
    public static final String KEY = "sceneControl";
    static final int ENTER_PARTS = 2, LEAVE_PARTS = 3;
    public static final double DEFAULT_HIGH_PASS_HZ = 80, VEHICLE_HIGH_PASS_HZ = 150;
    public static final double VOICES_GATE_CAP = 1200;

    private String active = "default";
    private String candidate = null;
    private int candidateRun = 0, againstRun = 0;
    private int version = 0;

    private static final SceneControl INSTANCE = new SceneControl();
    public static SceneControl get() { return INSTANCE; }

    /** the scene guessed for one part; true when the active scene changed */
    public synchronized boolean update(String scene) {
        if (scene == null) return false;
        String s = "vehicle".equals(scene) || "voices".equals(scene) ? scene : "default";
        if (s.equals(active)) { againstRun = 0; candidate = null; candidateRun = 0; return false; }
        if (s.equals(candidate)) candidateRun++; else { candidate = s; candidateRun = 1; }
        againstRun++;
        String next = null;
        if ("default".equals(active)) { if (candidateRun >= ENTER_PARTS) next = s; }
        else if (againstRun >= LEAVE_PARTS) next = candidateRun >= ENTER_PARTS ? s : "default";
        if (next == null) return false;
        active = next;
        candidate = null;
        candidateRun = 0;
        againstRun = 0;
        version++;
        return true;
    }

    public synchronized String active() { return active; }
    public synchronized int version() { return version; }
    public synchronized double highPassHz() { return "vehicle".equals(active) ? VEHICLE_HIGH_PASS_HZ : DEFAULT_HIGH_PASS_HZ; }
    public synchronized double gateCap() { return "voices".equals(active) ? VOICES_GATE_CAP : Double.POSITIVE_INFINITY; }
    public synchronized void reset() { if (!"default".equals(active)) version++; active = "default"; candidate = null; candidateRun = 0; againstRun = 0; }
}
