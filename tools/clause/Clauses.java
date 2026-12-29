import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import nie.translator.rtranslator.jane.*;
import nie.translator.rtranslator.plamo.PlamoEngine;

/**
 * Translation clause by clause (issue 445): each sentence whole, and its two parts one after the other as the app would
 * translate them (the second with the first as its conversation), by the app's PlamoTranslator (ja-ne) or its prompt
 * (ja-vi), and all of it back into Japanese for a reader who knows neither language.
 * Usage: java -Djava.library.path=rtranslator-native/target/release -cp ... Clauses model.gguf sentences.txt ne|vi [threads]
 */
public class Clauses {
    public static void main(String[] a) throws Exception {
        String tgt = a[2];
        PlamoEngine e = PlamoEngine.open(new File(a[0]), a.length > 3 ? Integer.parseInt(a[3]) : 4, 1024);
        int n = 0, off = 0;
        for (String line : Files.readAllLines(Paths.get(a[1]), StandardCharsets.UTF_8)) {
            if (line.startsWith("#") || line.isEmpty()) continue;
            String[] p = line.split("\\|");
            String whole = p[0] + p[1];
            if (ClauseEnd.lastCut(whole) != p[0].length()) { off++; System.out.println("!! ClauseEnd cuts at " + ClauseEnd.lastCut(whole)); }
            String w = translate(e, tgt, whole, null, null), one = translate(e, tgt, p[0], null, null), two = translate(e, tgt, p[1], p[0], one);
            System.out.println(++n + "\t" + line + "\n  whole\t" + w + "\t" + back(e, tgt, w) + "\n  1\t" + one + "\t" + back(e, tgt, one) + "\n  2\t" + two + "\t" + back(e, tgt, two));
        }
        e.close();
        System.out.println(n + " sentences, " + off + " not cut at the mark");
    }

    static String translate(PlamoEngine e, String tgt, String text, String before, String beforeOut) throws Exception {
        if (tgt.equals("ne")) {
            PlamoTranslator t = new PlamoTranslator(e, Glossary.withDefaults());
            if (before != null) t.addTurnJaNe(before, beforeOut);
            return t.translate(text, "ja", "ne").text;
        }
        List<PlamoPrompt.Turn> h = before == null ? null : List.of(new PlamoPrompt.Turn(before, beforeOut));
        return e.complete(2, PlamoPrompt.build("ja", tgt, text, h, null, false), 96, PlamoPrompt.STOPS).trim();
    }

    static String back(PlamoEngine e, String tgt, String text) throws Exception {
        return e.complete(2, PlamoPrompt.build(tgt, "ja", text, null, null, false), 96, PlamoPrompt.STOPS).trim();
    }
}
