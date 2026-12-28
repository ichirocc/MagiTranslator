package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** {@link MagiText} for the rules that add hints for the model: FixedTerms (HintSkip, PersonNames, HintWords) and the surnames. */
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
        if (m == MagiText.COMPARE) {
            StringBuilder b = new StringBuilder();
            if (j != null) for (Glossary.Term t : j) b.append(t.source).append('\t').append(t.target).append('\t').append(t.required ? "1" : "").append('\n');
            java.util.function.BiConsumer<String, String> d = MagiText.onDiff;
            if (!b.toString().equals(r) && d != null) d.accept(kind, fields[fields.length - 1]);
        }
        return j;
    }

    private static final java.util.concurrent.atomic.AtomicLong STAMPS = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.Map<String, Object> GIVEN = new java.util.HashMap<>();   // list id -> the stamp of the one Rust has

    /** a term list in one state: made anew by its owner when the list changes, so that no text is read with another's terms */
    static final class Stamp {
        private final String name = String.valueOf(STAMPS.incrementAndGet());
    }

    /** as {@link #pick} for the terms of {@code text} in the list {@code id}, whose {@code rows} (source, target, required) are given once */
    static List<Glossary.Term> find(String id, Stamp stamp, java.util.function.Supplier<List<Glossary.Term>> rows, Rule jv, String text, int max) {
        if (MagiText.mode() == MagiText.OFF) return jv.run();
        give(id, stamp, rows);
        return pick("terms", jv, null, id, stamp.name, String.valueOf(max), text);
    }

    private static synchronized void give(String id, Stamp stamp, java.util.function.Supplier<List<Glossary.Term>> rows) {
        if (GIVEN.get(id) == stamp) return;
        StringBuilder b = new StringBuilder(stamp.name);
        for (Glossary.Term t : rows.get()) b.append('\n').append(t.source).append('\t').append(t.target).append('\t').append(t.required ? "1" : "");
        try {
            if (MagiText.nativeTable(id, b.toString())) GIVEN.put(id, stamp);
        } catch (Throwable e) {
            GIVEN.remove(id);   // no list in Rust: `jv` is used
        }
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
