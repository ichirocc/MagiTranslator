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

    /** magi.410: how many terms at the head of the list are the user's priority words (#!jane asr-priority) */
    private static volatile int priority = 0;

    public static void set(List<String> japanese) {
        set(japanese, 0);
    }

    public static void set(List<String> japanese, int priorityCount) {
        terms = japanese == null ? null : Collections.unmodifiableList(new java.util.ArrayList<>(japanese));
        priority = japanese == null ? 0 : Math.max(0, Math.min(priorityCount, japanese.size()));
    }

    /** magi.410: the topic order (asrTopicTerms) after the priority words, which stay first */
    static List<String> topicOrdered(List<String> base, int head, long nowMillis) {
        if (head <= 0 || head > base.size()) return AsrTopicTerms.order(base, nowMillis);
        List<String> rest = AsrTopicTerms.order(base.subList(head, base.size()), nowMillis);
        List<String> out = new java.util.ArrayList<>(base.subList(0, head));
        out.addAll(rest);
        return out;
    }

    /** magi.338: the dictionary terms alone (no context words), for the context log */
    static List<String> dictionary() {
        List<String> t = terms;
        return t != null && !t.isEmpty() ? t : CARE;
    }

    static List<String> get() {
        List<String> t = terms;
        List<String> base = t != null && !t.isEmpty() ? t : CARE;
        //magi.369: the topic decides what fits the 800. magi.410: the user's priority words stay ahead of the topic
        base = t != null && !t.isEmpty() && AsrTopicTerms.enabled ? topicOrdered(base, priority, System.currentTimeMillis()) : AsrTopicTerms.order(base, System.currentTimeMillis());
        if (!AsrContextTerms.enabled) return base;
        //magi.332: the words of the last minutes first (the native table keeps at most ParakeetHotwords.MAX_TERMS)
        List<String> ctx = AsrContextTerms.get().terms(System.currentTimeMillis(), base);   //magi.338: dictionary terms heard
        if (ctx.isEmpty()) return base;
        java.util.LinkedHashSet<String> joined = new java.util.LinkedHashSet<>(ctx);
        joined.addAll(base);
        return new java.util.ArrayList<>(joined);
    }
}
