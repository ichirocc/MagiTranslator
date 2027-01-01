package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;

/**
 * magi.207: whole-sentence Japanese -> Vietnamese phrases (assets/jane/phrases_ja_vi.tsv, Ken's 1000-phrase table).
 * A sentence that is one of them, under the ja-ne phrase book's key (final punctuation ignored, a question kept
 * apart), is answered at once instead of by Gemini Nano or HY-MT. Plain Java.
 */
public final class ViPhrases {
    private final Map<String, String> jaVi = new HashMap<>(), jaViUsual = new HashMap<>(), jaViNear = new HashMap<>();   // as written, in the usual spelling, by NearPhrase
    private int duplicates = 0;
    private final StringBuilder lines = new StringBuilder();   // as read, for the Rust (MagiTerms)
    private final MagiTerms.Stamp stamp = new MagiTerms.Stamp();

    /** lines "japanese TAB vietnamese"; # comments and blank lines skipped; the first of two equal keys is kept */
    public static ViPhrases load(Reader reader) throws IOException {
        ViPhrases p = new ViPhrases();
        BufferedReader r = new BufferedReader(reader);
        String line;
        while ((line = r.readLine()) != null) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            int tab = line.indexOf('\t');
            if (tab <= 0) continue;
            String ja = line.substring(0, tab).trim(), vi = line.substring(tab + 1).trim();
            int tab2 = vi.indexOf('\t');
            if (tab2 >= 0) vi = vi.substring(0, tab2).trim();
            if (ja.isEmpty() || vi.isEmpty()) continue;
            p.lines.append('\n').append(ja).append('\t').append(vi);
            String k = PhraseBook.keyJa(ja);
            if (p.jaVi.containsKey(k)) p.duplicates++;
            else p.jaVi.put(k, vi);
            p.jaViUsual.putIfAbsent(PhraseBook.phraseKey(ja), vi);
            p.jaViNear.putIfAbsent(NearPhrase.key(ja), vi);
        }
        return p;
    }

    /** the Vietnamese of a whole Japanese sentence, or null */
    public String lookupJaVi(String ja) {
        if (ja == null || ja.trim().isEmpty()) return null;
        String hit = MagiTerms.phrase("phrase_vi", "given_phrases_vi", stamp, lines::toString, () -> inBook(ja), ja);
        if (hit == null) hit = NamedPhrase.vi(ja.trim(), this::lookupJaVi);
        if (hit != null || !countingFix) return hit;
        //magi.405 (setting countingFix): counting aloud (八十三五, 九五) in digits, not by the model (835, 95)
        hit = PhraseBook.greeting(ja, this::lookupJaVi, ". ");
        return hit != null ? hit : CountingNumbers.toVi(ja);
    }

    /** without a called name before it (NamedPhrase): what the Rust answers */
    String inBook(String ja) {
        if (ja.trim().isEmpty()) return null;
        String hit = jaVi.get(PhraseBook.keyJa(ja));
        if (hit == null) hit = jaViUsual.get(PhraseBook.phraseKey(ja));
        if (hit == null) hit = PhraseBook.greeting(ja, this::inBook, ". ");
        String near = hit != null ? "" : NearPhrase.key(ja);
        if (!near.isEmpty()) hit = jaViNear.get(near);
        return hit != null ? hit : PhraseBook.sentences(ja, this::inBook, ".");
    }

    /** magi.405: setting countingFix (Translator sets it before each translation) */
    public static volatile boolean countingFix = false;

    public int size() { return jaVi.size(); }

    /** the Japanese of every line, as {@link PhraseBook#japanese} */
    public java.util.List<String> japanese() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String l : lines.toString().split("\n")) if (!l.isEmpty()) out.add(l.substring(0, l.indexOf('\t')));
        return out;
    }

    @Override
    public String toString() { return "ja-vi phrases accepted=" + jaVi.size() + " duplicates=" + duplicates; }
}
