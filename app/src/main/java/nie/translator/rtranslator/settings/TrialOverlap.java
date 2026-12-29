package nie.translator.rtranslator.settings;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Trial switches that are on and do nothing, because of how another one stands: said under the row and in the log, so that
 * a trial is not judged by a log it had no part in. Nothing is switched here: the user's choices stay as they are.
 * Plain Java (tested without Android); {@code on} tells whether a switch is on.
 */
public final class TrialOverlap {
    private TrialOverlap() {}

    private static final String BESIDE = "beside", WITHOUT = "without";

    /** {switch, BESIDE: does nothing while the other is on / WITHOUT: does nothing while the other is off, the other};
     *  all are rows of preferences_trials.xml, the first line that holds is the reason given */
    static final String[][] RULES = {
            {"rustMic", BESIDE, "micBeamform"},            // Recorder: two microphones are read by AudioRecord
            {"rustMic", BESIDE, "tvSkip"},
            {"rustMicUnprocessed", WITHOUT, "rustMic"},    // RustMic.open reads it
            {"rustMicUnprocessed", BESIDE, "micBeamform"},
            {"rustMicUnprocessed", BESIDE, "tvSkip"},
            {"ctcDigitFill", WITHOUT, "parakeetCtcCheck"}, // Recognizer: no CTC text without it
            {"ctcOneCharTail", WITHOUT, "parakeetCtcCheck"},
            {"ctcEndTrim", WITHOUT, "parakeetCtcCheck"},
            {"capWholeNow", WITHOUT, "capPartJoin"},       // WalkieTalkieService: only asked about a part held by it
            {"endAtSentence", WITHOUT, "speculateAsr"},
    };

    /** the other switch that keeps {@code key} from doing anything; null: it is off, or it works */
    public static String blockedBy(String key, Predicate<String> on) {
        if (!on.test(key)) return null;
        for (String[] r : RULES) if (r[0].equals(key) && on.test(r[2]) == BESIDE.equals(r[1])) return r[2];
        return null;
    }

    /** whether {@link #blockedBy} of {@code key} is a switch that is on (else one that is off) */
    public static boolean blockedByOn(String key, Predicate<String> on) {
        String by = blockedBy(key, on);
        return by != null && on.test(by);
    }

    /** the switches the rules speak of, each once */
    public static List<String> keys() {
        List<String> out = new ArrayList<>();
        for (String[] r : RULES) if (!out.contains(r[0])) out.add(r[0]);
        return out;
    }

    /** whether a change of {@code key} can change an answer of {@link #blockedBy} */
    public static boolean about(String key) {
        for (String[] r : RULES) if (r[0].equals(key) || r[2].equals(key)) return true;
        return false;
    }

    /** the switches that are on and do nothing, for the log: "rustMic(micBeamform on) ..."; null when there is none */
    public static String line(Predicate<String> on) {
        StringBuilder b = new StringBuilder();
        for (String k : keys()) {
            String by = blockedBy(k, on);
            if (by != null) b.append(b.length() == 0 ? "" : " ").append(k).append('(').append(by).append(on.test(by) ? " on)" : " off)");
        }
        return b.length() == 0 ? null : b.toString();
    }

    /** whether Gemini can be asked for Japanese speech at all: Recognizer gives Japanese to Parakeet alone, unless the
     *  comparison is on. False: its recogniser is not loaded at start */
    public static boolean geminiHearsJapanese(Predicate<String> on) {
        return on.test("geminiJaAsr") && (!on.test("parakeetJa") || on.test("asrCompareJa"));
    }
}
