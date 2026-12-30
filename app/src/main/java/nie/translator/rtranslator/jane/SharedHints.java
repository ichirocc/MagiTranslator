package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** High-accuracy mode: which of a sentence's hints go with it to the larger model outside the phone. Only those of the word
 *  lists and rules the app is installed with. A word of the user's own (their word table, an imported dictionary, a registered
 *  name, a row they added or changed in a shipped list) stays on the phone, and so does the shipped word it stands in for.
 *  Names of people are left out altogether: the lists they come from can be edited. Plain Java. */
public final class SharedHints {
    private static final int MOST = 200;   //the lists are only looked into; the hints in use are far fewer

    private final Glossary shipped = Glossary.withDefaults();
    private final List<String[]> jaVi = new ArrayList<>();

    /** the four lists as they are in the installed app, without the user's changes (DictOverlay) */
    public SharedHints(Reader jaNe, Reader neJa, Reader extraNeJa, Reader jaViRows) throws IOException {
        UserDictionary.apply(UserDictionary.parse(jaNe), shipped, null);
        UserDictionary.apply(UserDictionary.parse(neJa), shipped, null);
        for (UserDictionary.Entry e : UserDictionary.parse(extraNeJa).entries) shipped.putUserReverseIfAbsent(e.source, e.target);
        BufferedReader r = new BufferedReader(jaViRows);
        for (String line; (line = r.readLine()) != null; ) {
            String[] f = line.split("\t");
            if (!line.startsWith("#") && f.length >= 2 && !f[0].trim().isEmpty() && !f[1].trim().isEmpty()) jaVi.add(new String[]{f[0].trim(), f[1].trim()});
        }
    }

    /** {source, target} rows. {@code read}: the sentence as the model reads it; {@code used}: the hints the phone's own model is given for it */
    public List<String[]> of(String src, String tgt, String read, List<Glossary.Term> used) {
        List<String[]> out = new ArrayList<>();
        if (read == null || used == null || used.isEmpty()) return out;
        List<Glossary.Term> known = FixedTerms.own(src, tgt, read);
        if ("ja".equals(src)) known.addAll("vi".equals(tgt) ? Glossary.longestHints(read, jaVi) : shipped.termsJaNe(read, null, MOST));
        else if ("ne".equals(src)) known.addAll(shipped.termsNeJa(read, MOST));
        Set<String> pairs = new HashSet<>();
        for (Glossary.Term t : known) pairs.add(t.source + '\t' + t.target);
        for (Glossary.Term t : used)
            if (pairs.contains(t.source + '\t' + t.target) || HintWords.isShipped(src, tgt, read, t)) out.add(new String[]{t.source, t.target});
        return out;
    }
}
