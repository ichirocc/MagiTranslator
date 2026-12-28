package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Whether a text heard so far is a whole sentence already, so that the recording may be closed after a short silence
 * instead of the usual one (the user, 2026-12-25: start translating earlier). Japanese says "not", "please do not" and
 * "?" at the end: a sentence cut before it would be translated the other way round. So only the endings of the table
 * /jane/sentence_end.tsv count, and everything else, also what nobody can tell (飲んで, 痛いので, a name, a number, はい),
 * is "not over". A full stop written by the recognizer is not looked at: it writes one after half a sentence too.
 * Plain Java, no state; the table is read once.
 */
public final class SentenceEnd {
    private SentenceEnd() {}

    private static final class Table {
        final List<String> end = new ArrayList<>(), open = new ArrayList<>(), whole = new ArrayList<>();
        final List<String[]> pairs = new ArrayList<>();
    }

    private static final Map<String, Table> TABLES = read();

    /** marks and spaces that may stand at the end of a text and say nothing about it */
    private static final String MARKS = " 　、。，．,.！？!?।…・\"'」』)）";

    /** words before a final không / chưa that make it "not (yet)" and no question: vẫn chưa, cũng không */
    private static final String[] VI_DENIAL = {"không", "chưa", "vẫn", "cũng", "nhưng", "chẳng"};

    /** @param lang "ja", "ne" or "vi"; any other language: false */
    public static boolean complete(String text, String lang) {
        Table table = text == null || lang == null ? null : TABLES.get(lang);
        return table != null && MagiText.test("over", () -> completeJava(table, text, lang), text, lang);
    }

    private static boolean completeJava(Table table, String text, String lang) {
        String t = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        int n = t.length();
        while (n > 0 && MARKS.indexOf(t.charAt(n - 1)) >= 0) n--;
        t = t.substring(0, n).trim();
        t = lang.equals("ja") ? t.replaceAll("\\s", "") : t.replaceAll("\\s+", " ");
        if (t.isEmpty()) return false;
        if (table.whole.contains(t)) return true;
        if (table.open.contains(t)) return false;
        int end = longest(t, table.end, lang), open = longest(t, table.open, lang);
        if (open >= end && open > 0) return false;
        return end > 0 || question(t, table.pairs);
    }

    /** the length of the longest ending of {@code list} that {@code t} has with something said before it; 0: none */
    private static int longest(String t, List<String> list, String lang) {
        int best = 0;
        for (String e : list) {
            boolean partOfWord = lang.equals("ja") || e.startsWith("-");
            String x = e.startsWith("-") ? e.substring(1) : e;
            if (x.length() <= best || !t.endsWith(x) || t.length() == x.length()) continue;
            if (partOfWord || t.charAt(t.length() - x.length() - 1) == ' ') best = x.length();
        }
        return best;
    }

    /** Vietnamese "có … không", "đã … chưa": a question once its last word is said, unless that word denies */
    private static boolean question(String t, List<String[]> pairs) {
        for (String[] p : pairs) {
            if (!t.endsWith(" " + p[1])) continue;
            String before = " " + t.substring(0, t.length() - p[1].length());
            int at = before.lastIndexOf(" " + p[0] + " ");
            if (at < 0 || before.trim().endsWith(" " + p[0]) || before.trim().equals(p[0])) continue;
            boolean denied = false;
            for (String d : VI_DENIAL) if (before.contains(" " + d + " ")) denied = true;
            if (!denied) return true;
        }
        return false;
    }

    private static Map<String, Table> read() {
        Map<String, Table> out = new HashMap<>();
        try (InputStream in = SentenceEnd.class.getResourceAsStream("/jane/sentence_end.tsv")) {
            if (in == null) return out;   // never over: the app waits as long as before
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.split("\t");
                if (line.startsWith("#") || f.length != 3) continue;
                Table t = out.computeIfAbsent(f[0], k -> new Table());
                String x = Normalizer.normalize(f[2].trim(), Normalizer.Form.NFC);
                switch (f[1]) {
                    case "end": t.end.add(x); break;
                    case "open": t.open.add(x); break;
                    case "whole": t.whole.add(x); break;
                    case "pair": t.pairs.add(x.split(" … ")); break;
                    default: throw new IOException("unknown kind in sentence_end.tsv");
                }
            }
        } catch (IOException e) {
            return new HashMap<>();
        }
        return out;
    }
}
