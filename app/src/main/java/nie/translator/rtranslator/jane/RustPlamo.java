package nie.translator.rtranslator.jane;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * {@link PlamoTranslator}'s way of a sentence through the rules and the model, in Rust (magi-text src/plamo). The conversation
 * stays in PlamoTranslator: it goes in with each sentence and comes back with the answer.
 * Setting {@link #KEY} (a trial, off; with rustText only): the Rust's answer is used. With rustTextCompare the Java's is, and the
 * Rust then goes the same way beside it with what the model answered the Java ({@link Tape}), so the model does not run twice.
 */
final class RustPlamo {
    /** the setting: with rustText on, the whole way of a sentence in Rust and not only its rules */
    static final String KEY = "rustPlamo";
    static volatile boolean on = false;

    /** the sentences the Rust left to the Java */
    static final java.util.concurrent.atomic.AtomicLong LEFT = new java.util.concurrent.atomic.AtomicLong();

    private RustPlamo() {}

    /** what the Rust asks while it works: "=" and the answer, "-" none, "?" or "!" and the message when it failed ("?": an IOException) */
    interface Asked { String ask(String what, String[] args); }

    private static native String nativeRun(Asked asked, String[] fields);

    static final String FIELD = "\u001e", BETWEEN = "\u001f";

    /** the names and values of the conversation after it, then what came out; null: not by the Rust (the Java is used) */
    static Done run(Asked asked, List<String> fields) {
        String r;
        try {
            MagiText.giveTables();
            r = nativeRun(asked, fields.toArray(new String[0]));
        } catch (Exception | UnsatisfiedLinkError e) {
            r = null;
        }
        if (r == null) LEFT.incrementAndGet();
        return r == null ? null : new Done(r.split(FIELD, -1));
    }

    static final class Done {
        /** name, value, name ... as PlamoTranslator.conversationFields writes them */
        final List<String> conversation = new ArrayList<>();
        /** "=", or the failure as {@link Asked} writes it */
        final String how;
        private final String[] f;
        private final int at;

        private Done(String[] f) {
            this.f = f;
            int i = 0;
            for (; !f[i].isEmpty(); i += 2) Collections.addAll(conversation, f[i], f[i + 1]);
            how = f[i + 1];
            at = i + 2;
        }

        String text() { return f[at]; }

        JaNeTranslator.Result result() {
            if (f.length <= at + 1) return new JaNeTranslator.Result(f[at], Collections.emptyList());
            List<TranslationValidator.Issue> issues = new ArrayList<>();
            for (int i = at + 4; i < f.length; i++) {
                String[] p = f[i].split(BETWEEN, -1);
                issues.add(new TranslationValidator.Issue(TranslationValidator.Kind.valueOf(p[0]), p[1].equals("1"), p[2].isEmpty() ? null : p[2].substring(1)));
            }
            JaNeTranslator.Candidate c = new JaNeTranslator.Candidate(f[at + 1], f[at + 2], f[at + 3], null, Double.NaN, issues);
            return new JaNeTranslator.Result(f[at], Collections.singletonList(c), issues);
        }

        /** for the comparison: all that came out, the conversation after it included */
        @Override public String toString() { return describe(how, how.equals("=") ? result() : null, conversation); }
    }

    static String describe(String how, JaNeTranslator.Result r, List<String> conversation) {
        StringBuilder b = new StringBuilder(how);
        if (r != null) {
            b.append(r.text).append('\n');
            for (JaNeTranslator.Candidate c : r.candidates) b.append(c.label).append('\n').append(c.input).append('\n').append(c.output).append('\n');
            for (TranslationValidator.Issue i : r.issues) b.append(i).append(';');
        }
        return b.append('\n').append(String.join("|", conversation)).toString();
    }

    static String failed(Throwable e) { return (e instanceof IOException ? "?" : "!") + e.getMessage(); }

    /** What the Java's way asked and was answered, given again to the Rust, which must ask the same in the same order. */
    static final class Tape implements Asked {
        private final ArrayDeque<String> asked = new ArrayDeque<>(), answers = new ArrayDeque<>();
        /** what there was nobody to ask for: "far", "rescue", "backlog" */
        private final List<String> none;
        /** the first question that was another one: its name, no text */
        String other;

        Tape(List<String> none) { this.none = none; }

        void add(String answer, String what, String... args) {
            asked.add(key(what, args));
            answers.add(answer);
        }

        private static String key(String what, String[] args) { return what + FIELD + String.join(FIELD, args); }

        /** whether everything was asked again */
        boolean over() { return other == null && asked.isEmpty(); }

        @Override public String ask(String what, String[] args) {
            if (none.contains(what)) return "-";
            if (other == null && key(what, args).equals(asked.peek())) {
                asked.remove();
                return answers.remove();
            }
            if (other == null) other = what;
            return "!other";
        }
    }
}
