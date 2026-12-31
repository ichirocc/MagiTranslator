package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * The lines of the built-in phrase book whose translation is still a draft (falls, restraint and rights, end of life: no native
 * speaker has read them): the screen says so under the translation (the user's choice, 2026-12-31). They stand between the
 * comments {@link #FROM} and {@link #TO}, which every other reader of the table passes over. Pure Java.
 */
public final class DraftPhrases {
    public static final String FROM = "#[draft", TO = "#draft]";
    private static volatile Set<String> drafts = Collections.emptySet();

    private DraftPhrases() {}

    public static void load(Reader table) throws IOException {
        Set<String> found = new HashSet<>();
        BufferedReader r = new BufferedReader(table);
        boolean in = false;
        for (String l; (l = r.readLine()) != null; ) {
            if (l.startsWith(FROM)) in = true;
            else if (l.startsWith(TO)) in = false;
            else if (in && !l.startsWith("#")) {
                String[] f = l.split("\t");
                if (f.length > 1 && !key(f[1]).isEmpty()) found.add(key(f[1]));
            }
        }
        drafts = found;
    }

    /** Whether a translation as it is shown is one of them, or several sentences with one of them. */
    public static boolean isDraft(String shown) {
        Set<String> d = drafts;
        if (d.isEmpty() || shown == null) return false;
        if (d.contains(key(shown))) return true;
        for (String s : shown.split("[।?!\\n]")) if (d.contains(key(s))) return true;
        return false;
    }

    private static String key(String ne) {
        StringBuilder b = new StringBuilder();
        for (char c : ne.toCharArray()) {
            if (Character.isWhitespace(c) || "।.?!|".indexOf(c) >= 0) continue;
            b.append(c >= '०' && c <= '९' ? (char) (c - '०' + '0') : c);
        }
        return b.toString();
    }
}
