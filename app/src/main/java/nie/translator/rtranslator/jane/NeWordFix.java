package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.283: whole-word replacements in a Nepali translation (Hindi words the models slip in: हाँ, आईना, अब से).
 * The words are data (resources jane/ne_word_fix.tsv: wrong TAB right), not code.
 */
public final class NeWordFix {
    private static final List<Pattern> WRONG = new ArrayList<>();
    private static final List<String> RIGHT = new ArrayList<>();

    static {
        try (InputStream in = NeWordFix.class.getResourceAsStream("/jane/ne_word_fix.tsv")) {
            if (in != null) {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                for (String line; (line = r.readLine()) != null; ) {
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] f = line.split("\t", -1);
                    if (f.length < 2 || f[0].isEmpty()) continue;
                    WRONG.add(Pattern.compile("(?<![\\u0900-\\u0963\\u0966-\\u097F])" + Pattern.quote(f[0]) + "(?![\\u0900-\\u0963\\u0966-\\u097F])"));
                    RIGHT.add(Matcher.quoteReplacement(f[1]));
                }
            }
        } catch (java.io.IOException ignored) { }
    }

    private NeWordFix() {}

    public static String fix(String ne) {
        if (ne == null || ne.isEmpty()) return ne;
        String t = ne;
        for (int i = 0; i < WRONG.size(); i++) t = WRONG.get(i).matcher(t).replaceAll(RIGHT.get(i));
        return t;
    }

    public static int size() { return WRONG.size(); }
}
