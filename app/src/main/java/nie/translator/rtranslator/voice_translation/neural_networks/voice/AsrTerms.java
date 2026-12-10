package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.Collections;
import java.util.List;

/** magi.242: the dictionary terms (Japanese side) for the speech recognizer, set when the translator builds its
 *  glossary (built-in care terms and the user's dictionaries); before that, the care words AsrArbiter knows */
public final class AsrTerms {
    private AsrTerms() {}

    private static volatile List<String> terms = null;
    /** one list (ParakeetJa rebuilds its table only when it gets another) */
    private static final List<String> CARE = Collections.unmodifiableList(java.util.Arrays.asList(AsrArbiter.CARE_WORDS));

    public static void set(List<String> japanese) {
        terms = japanese == null ? null : Collections.unmodifiableList(new java.util.ArrayList<>(japanese));
    }

    static List<String> get() {
        List<String> t = terms;
        if (t != null && !t.isEmpty()) return t;
        return CARE;
    }
}
