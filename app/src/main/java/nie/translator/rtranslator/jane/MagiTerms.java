package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * {@link MagiText} for the rules that add hints for the model (FixedTerms: HintSkip, PersonNames, HintWords; the surnames)
 * and for the lists and books the app puts together (Glossary, PhraseBook, ViPhrases).
 */
final class MagiTerms {
    private MagiTerms() {}

    interface Rule { List<Glossary.Term> run(); }

    /**
     * {@link MagiText#pick} for a rule that adds hints to `terms`: they follow `fields`, three fields each, and come back a line
     * each, both as source, target and "1" for a required one.
     */
    static List<Glossary.Term> pick(String kind, Rule jv, List<Glossary.Term> terms, String... fields) {
        int m = MagiText.mode();
        if (m == MagiText.OFF) return jv.run();
        List<String> a = new ArrayList<>(Arrays.asList(fields));
        if (terms != null) for (Glossary.Term t : terms) Collections.addAll(a, t.source, t.target, t.required ? "1" : "");
        String r = MagiText.rust(kind, a.toArray(new String[0]));
        if (m == MagiText.ON && r != null) return read(r);
        List<Glossary.Term> j = jv.run();
        if (m != MagiText.ON) {
            StringBuilder b = new StringBuilder();
            if (j != null) for (Glossary.Term t : j) b.append(t.source).append('\t').append(t.target).append('\t').append(t.required ? "1" : "").append('\n');
            MagiText.compared(kind, b.toString(), r, fields[fields.length - 1]);
        }
        return MagiText.usesRust(m, r) ? read(r) : j;
    }

    private static final java.util.concurrent.atomic.AtomicLong STAMPS = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.Map<String, Object> GIVEN = new java.util.HashMap<>();   // list id -> the stamp of the one Rust has

    /** a list or book in one state: made anew by its owner when it changes, so that no text is read with another's */
    static final class Stamp {
        private final String name = String.valueOf(STAMPS.incrementAndGet());
    }

    /** as {@link #pick} for the terms of {@code text} in the list {@code id}, whose {@code rows} (source, target, required) are given once */
    static List<Glossary.Term> find(String id, Stamp stamp, java.util.function.Supplier<List<Glossary.Term>> rows, Rule jv, String text, int max) {
        if (MagiText.mode() == MagiText.OFF) return jv.run();
        giveRows(id, stamp, rows);
        return pick("terms", jv, null, id, stamp.name, String.valueOf(max), text);
    }

    static String giveRows(String id, Stamp stamp, java.util.function.Supplier<List<Glossary.Term>> rows) {
        return give(id, stamp, () -> {
            StringBuilder b = new StringBuilder();
            for (Glossary.Term t : rows.get()) b.append('\n').append(t.source).append('\t').append(t.target).append('\t').append(t.required ? "1" : "");
            return b.toString();
        });
    }

    /** as {@link MagiText#pickOrNull} for {@code text} in the book {@code id}, whose {@code lines} are given once */
    static String phrase(String kind, String id, Stamp stamp, java.util.function.Supplier<String> lines, MagiText.Rule jv, String text, String... fields) {
        if (MagiText.mode() == MagiText.OFF) return jv.run();
        give(id, stamp, lines);
        List<String> a = new ArrayList<>(Arrays.asList(text, stamp.name));
        Collections.addAll(a, fields);
        return MagiText.pickOrNull(kind, jv, a.toArray(new String[0]));
    }

    /** {@code lines}: a line break before each. @return the name of the stamp */
    static synchronized String give(String id, Stamp stamp, java.util.function.Supplier<String> lines) {
        if (GIVEN.get(id) == stamp) return stamp.name;
        try {
            if (MagiText.nativeTable(id, stamp.name + lines.get())) GIVEN.put(id, stamp);
        } catch (Throwable e) {
            GIVEN.remove(id);   // no list in Rust: `jv` is used
        }
        return stamp.name;
    }

    private static List<Glossary.Term> read(String lines) {
        List<Glossary.Term> out = new ArrayList<>();
        for (String l : lines.split("\n")) {
            String[] f = l.split("\t", -1);
            if (f.length == 3) out.add(new Glossary.Term(f[0], f[1], f[2].equals("1")));
        }
        return out;
    }
}
