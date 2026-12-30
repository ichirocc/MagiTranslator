package nie.translator.rtranslator.bigtr;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/** Kept sentences on their way to a server and back, both times through the app's own rules: the rules are run once to
 *  see what they would ask of a model (that goes to the server), and once more with the server's answers in the
 *  model's place (that is shown). Plain Java, tested. */
public final class Ruled {
    private Ruled() {}

    /** a kept sentence and the translation it has now */
    public static final class Row {
        public final String id, src, tgt, source, shown;
        public Row(String id, String src, String tgt, String source, String shown) { this.id = id; this.src = src; this.tgt = tgt; this.source = source; this.shown = shown; }
    }

    public interface Rules {
        /** the sentence through the app; {@code model} answers what the rules ask, null: it has no answer. Null: no translation came out */
        String apply(Row row, UnaryOperator<String> model);
    }

    /** what the rules ask for this sentence, in order; {@code out[0]}: what came out, with today's translation as every answer */
    private static List<String> asked(Row r, Rules rules, String[] out) {
        Set<String> texts = new LinkedHashSet<>();
        out[0] = rules.apply(r, t -> { texts.add(t); return r.shown; });
        return new ArrayList<>(texts);
    }

    /** what goes to the server; a sentence the app answers without a model (set phrase, word table) goes into {@code ready} */
    public static List<KaggleBatch.Item> ask(List<Row> rows, Rules rules, Map<String, String> ready) {
        List<KaggleBatch.Item> items = new ArrayList<>();
        for (Row r : rows) {
            String[] out = new String[1];
            List<String> texts = asked(r, rules, out);
            for (int i = 0; i < texts.size(); i++) items.add(new KaggleBatch.Item(r.id + "-" + i, r.src, r.tgt, texts.get(i)));
            if (texts.isEmpty() && out[0] != null) ready.put(r.id, out[0]);
        }
        return items;
    }

    /** the server's answers through the rules; @return the translations of the sentences that have one. A sentence with
     *  an answer missing, or one the checks threw away, is left out and keeps the translation it has */
    public static Map<String, String> take(List<Row> rows, Rules rules, Map<String, String> answers) {
        Map<String, String> done = new LinkedHashMap<>();
        for (Row r : rows) {
            if (!answers.containsKey(r.id + "-0")) continue;
            List<String> texts = asked(r, rules, new String[1]);
            Map<String, String> by = new LinkedHashMap<>();
            for (int i = 0; i < texts.size(); i++) by.put(texts.get(i), answers.get(r.id + "-" + i));
            String t = rules.apply(r, by::get);
            if (t != null && !t.trim().isEmpty()) done.put(r.id, t.trim());
        }
        return done;
    }
}
