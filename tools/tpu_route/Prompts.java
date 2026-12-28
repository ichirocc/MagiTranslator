import nie.translator.rtranslator.jane.*;
import java.io.*; import java.nio.file.*; import java.util.*;
public class Prompts {
    static List<String[]> calls = new ArrayList<>();
    static class Rec implements TextCompletion {
        String out = "ठिक छ।";
        public String complete(String p, int m, String... s) { return complete(-1, p, m, s); }
        public String complete(int slot, String p, int m, String... s) { calls.add(new String[]{"" + slot, p, "" + m}); return out; }
    }
    static String esc(String s) { return s.replace("\n", "\\n").replace("\t", " "); }
    static UserDictionary.Parsed parse(String f) throws Exception {
        try (Reader r = Files.newBufferedReader(Paths.get(f))) { return UserDictionary.parse(r); }
    }
    public static void main(String[] a) throws Exception {
        PrintStream o = new PrintStream(new FileOutputStream(a[1]), true, "UTF-8");
        String d = a[0] + "/app/src/main/assets/";
        Glossary g = Glossary.withDefaults(); PhraseBook book = new PhraseBook();
        UserDictionary.Parsed ph = parse(d + "jane/phrases_builtin.tsv");
        UserDictionary.apply(ph, null, book);
        for (String f : new String[]{"terms_builtin_ja_ne.tsv", "terms_builtin_ne_ja.tsv"}) UserDictionary.apply(parse(d + "jane/" + f), g, null);
        System.err.println("examples " + ph.entries.size());
        List<String[]> turnsPool = new ArrayList<>();
        for (UserDictionary.Entry e : ph.entries) if (e.source.length() >= 8 && e.source.length() <= 40) turnsPool.add(new String[]{e.source, e.target});
        Random rnd = new Random(1);
        for (String l : Files.readAllLines(Paths.get(a[2]))) {
            if (l.startsWith("#") || !l.contains("\t")) continue;
            String[] c = l.split("\t"); String src = c[0].substring(0, 2);
            if (src.equals("vi")) continue;
            String tgt = src.equals("ja") ? "ne" : "ja";
            for (String mode : new String[]{"conversation", "busy"}) {
                Rec m = new Rec(); if (tgt.equals("ja")) m.out = "わかりました。";
                PlamoTranslator pt = new PlamoTranslator(m, g); pt.setPhraseBook(book);
                // both directions used, so that the warm-up reads both slots
                pt.translate("ありがとうございます、助かります", "ja", "ne"); pt.translate("म आज काममा जान्छु", "ne", "ja");
                pt.clearConversation();
                pt.translate("それは大丈夫ですよ、心配ないです", "ja", "ne"); pt.translate("म भोलि आउँछु है", "ne", "ja");
                for (int i = 0; i < 4; i++) { String[] t = turnsPool.get(rnd.nextInt(turnsPool.size())); pt.addTurnJaNe(t[0], t[1]); }
                calls.clear(); pt.warmUp();
                Map<String, String> warm = new HashMap<>(); for (String[] x : calls) warm.put(x[0], x[1]);
                calls.clear(); if (mode.equals("busy")) pt.noHistoryNext();
                pt.translate(c[1], src, tgt);
                if (calls.isEmpty()) { o.println(mode + "\t" + src + "\t" + c[1].length() + "\t-\t-"); continue; }
                String[] x = calls.get(0);
                String w = mode.equals("busy") ? "<|plamo:tag|>dataset<|plamo:msg|>translation<|plamo:tag|>input" : warm.getOrDefault(x[0], "");
                o.println(mode + "\t" + src + "\t" + c[1].length() + "\t" + esc(w) + "\t" + esc(x[1]));
            }
        }
    }
}
