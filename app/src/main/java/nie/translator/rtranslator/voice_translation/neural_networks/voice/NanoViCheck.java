package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.163: the checks a Gemini Nano answer for Japanese <-> Vietnamese must pass (NanoJaVi). Plain Java, no Android,
 * so CI tests it with javac (NanoViCheckTest). A rejected answer sends the sentence to the usual path (HY-MT): a false
 * reject only costs speed, a false accept shows a wrong translation, so the checks lean to rejecting.
 */
public final class NanoViCheck {
    private NanoViCheck() {}

    private static final Pattern ASCII_WORD = Pattern.compile("[A-Za-z]+");
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    /** Japanese negation / prohibition; 少ない・危ない・違いない are not "not" */
    private static final Pattern JA_NEG = Pattern.compile("ない|ません|ないで|ぬ|ず[、。に]|ずに|禁止|だめ|ダメ|いけない");
    /** magi.291: words with ない that are not a negation (少ない), and forms negative in shape but affirmative in
     *  meaning (しかない, かもしれない, じゃないか); the list is data: resources/jane/ja_not_negation.txt */
    private static final Pattern JA_NOT_NEG = loadNotNeg();
    private static final Pattern GAP = Pattern.compile("[^\\p{L}\\p{M}\\p{N}]+");

    private static Pattern loadNotNeg() {
        StringBuilder alt = new StringBuilder();
        try (java.io.InputStream in = NanoViCheck.class.getResourceAsStream("/jane/ja_not_negation.txt")) {
            if (in != null) {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
                for (String line; (line = r.readLine()) != null; ) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    if (alt.length() > 0) alt.append('|');
                    alt.append(Pattern.quote(line));
                }
            }
        } catch (java.io.IOException ignored) {
        }
        return Pattern.compile(alt.length() > 0 ? alt.toString() : "(?!)");
    }
    /** bare "không" is not used for vi -> ja: it also ends a yes/no question (có ... không?) */
    //magi.197: no (?U) flag: Android's regex engine (ICU) does not support UNICODE_CHARACTER_CLASS, so the class failed
    //to initialise on the phone and every Nano ja->vi answer fell back to HY-MT (2.5-6.9 s); the desktop JDK of the
    //tests accepts it, so the tests passed. Word edges are Unicode letters / marks / digits written out, and the text
    //is lowercased (and NFC) before matching instead of (?i), which is ASCII-only on the JDK
    private static final String EDGE_L = "(?<![\\p{L}\\p{M}\\p{N}])", EDGE_R = "(?![\\p{L}\\p{M}\\p{N}])";
    private static final Pattern VI_NEG_ANY = Pattern.compile(EDGE_L + "(không|đừng|chưa|chẳng|cấm|chớ)" + EDGE_R);
    private static final Pattern VI_NEG_STRONG = Pattern.compile(EDGE_L + "(đừng|chưa|chẳng|cấm|chớ|không được|không nên|không phải)" + EDGE_R);

    /** không ... đâu: it is not so. Not "không sao đâu", "không có gì đâu", "không khó đâu": right without a negation (大丈夫です, 簡単です) */
    private static final Pattern VI_NEG_AT_ALL = Pattern.compile(EDGE_L + "không (?!sao" + EDGE_R + "|(?:có )?(?:gì|chi|vấn đề)" + EDGE_R + "|khó" + EDGE_R + "|(?:phải )?lo" + EDGE_R + ")(?:[\\p{L}\\p{M}\\p{N}]+ ){1,8}đâu" + EDGE_R + "(?! không" + EDGE_R + ")(?!\\s*\\?)");

    /** the Vietnamese text as the patterns above expect it: NFC, lowercase */
    private static String viKey(String vi) {
        return java.text.Normalizer.normalize(vi, java.text.Normalizer.Form.NFC).toLowerCase(java.util.Locale.ROOT);
    }

    /** first non-empty line, without a label or quotes the model may add */
    public static String clean(String out) {
        if (out == null) return "";
        String s = "";
        for (String line : out.trim().split("\\R")) { if (!line.trim().isEmpty()) { s = line.trim(); break; } }
        for (String p : new String[]{"Tiếng Việt:", "Vietnamese:", "ベトナム語:", "ベトナム語：", "日本語:", "日本語：", "Japanese:", "Tiếng Nhật:"}) {
            if (s.startsWith(p)) s = s.substring(p.length()).trim();
        }
        if (s.length() >= 2 && ((s.charAt(0) == '「' && s.charAt(s.length() - 1) == '」') || (s.charAt(0) == '"' && s.charAt(s.length() - 1) == '"'))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    private static boolean isJaLetter(int c) {
        //the long vowel mark ー (half width ｰ) and 〆 are letters of the script COMMON: シャワー, 〆切 (device 12-25: six of
        //seven answers refused were right Japanese with ー)
        if (c == 0x30FC || c == 0xFF70 || c == 0x3006) return true;
        Character.UnicodeScript s = Character.UnicodeScript.of(c);
        return s == Character.UnicodeScript.HAN || s == Character.UnicodeScript.HIRAGANA || s == Character.UnicodeScript.KATAKANA;
    }

    private static String halfDigits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); b.append(c >= '０' && c <= '９' ? (char) (c - '０' + '0') : c); }
        return b.toString();
    }

    /** 1 + a counter + ずつ (1文ずつ, 1つずつ, 1人ずつ): "one by one", written without the digit */
    static final java.util.regex.Pattern ONE_BY_ONE = java.util.regex.Pattern.compile("(?<![0-9.,])1(?=[^0-9\\s]{0,2}ずつ)");

    private static final Pattern GROUPED = Pattern.compile("(?<=[0-9])[.,](?=[0-9]{3}(?![0-9]))");

    /** 1500000 as Japanese writes it: 150万; the number itself when it is written another way */
    private static String inMan(String n) {
        return n.length() > 4 && n.length() < 9 && n.endsWith("0000") ? n.substring(0, n.length() - 4) + "万" : n;
    }

    /**
     * A Japanese 1 that Vietnamese says in words: {after the 1, what the answer then says}. Only with its own unit, so that a
     * lost 1 is still found, and not for the time of day (1時). Before, "mỗi phút" for 1分間に, "một ngày" for 1日3回 and
     * "một giọt" for 1滴 were thrown away and the slow HY-MT translated again (tools/golden, 12-29).
     */
    private static final Pattern[][] ONE_IN_WORDS = {
            one("日(?!目)", "ngày"), one("分間?(?!目)", "phút"), one("時間(?!目)", "(?:giờ|tiếng)"), one("週間?(?!目)", "tuần"), one("[かカヵヶケ箇]月(?!目)", "tháng"),
            one("滴", "giọt"), one("[錠粒](?!目)", "viên"), one("回(?!目)", "lần"), one("杯", "(?:ly|cốc|chén|bát|tách|thìa|muỗng)"), one("人(?!目)", "người")};

    private static Pattern[] one(String unit, String said) {
        return new Pattern[]{Pattern.compile(unit), Pattern.compile("(?<![\\p{L}\\p{M}])(?:một|mỗi|hàng|hằng) " + said + "(?![\\p{L}\\p{M}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)};
    }

    /** the 1 that ends at {@code at} in the source is in the answer as a word */
    private static boolean oneInWords(String src, int at, String out) {
        for (Pattern[] p : ONE_IN_WORDS) if (p[0].matcher(src).region(at, src.length()).lookingAt()) return p[1].matcher(out).find();
        return false;
    }

    /** every number written in digits in the source is in the answer */
    public static String numbers(String src, String out) {
        String o = halfDigits(out);
        //magi.438 (device 12-23 17:05): 「1文ずつ」 is "từng câu một" (one by one), not the number 1: both answers were
        //rejected and HY-MT took 278 s
        String read = ONE_BY_ONE.matcher(halfDigits(src)).replaceAll("");
        Matcher m = DIGITS.matcher(read);
        String joined = GROUPED.matcher(o).replaceAll("");   //32.500 yên, 1,000,000円
        while (m.find()) if (!o.contains(m.group()) && !joined.contains(m.group()) && !joined.contains(inMan(m.group()))
                && !(m.group().equals("1") && oneInWords(read, m.end(), o))) return "rejected (number " + m.group() + " lost)";
        return "ok";
    }

    /**
     * the most times one phrase of at least {@code min} letters is said in a row, spaces and punctuation between them
     * not counted (ズオンは良い、ズオンは良い、 = 2). Digits alone are no phrase: 1000000000
     */
    static int repeats(String text, int min) {
        String t = GAP.matcher(viKey(text)).replaceAll("");
        int best = 1;
        for (int len = min; len * 2 <= t.length(); len++) {
            for (int i = 0; i + 2 * len <= t.length(); i++) {
                int k = 1;
                while (t.regionMatches(i, t, i + k * len, len)) k++;
                if (k > best && t.substring(i, i + len).codePoints().anyMatch(Character::isLetter)) best = k;
            }
        }
        return best;
    }

    /** the answer says one phrase three times or more in a row, and more often than the source says one */
    private static String loop(String src, String out) {
        int n = repeats(out, 3);
        return n >= 3 && n > repeats(src, 1) ? "rejected (the same words " + n + " times)" : "ok";
    }

    /** "ok" when [vi] looks like a Vietnamese translation of [ja] */
    public static String checkJaToVi(String ja, String vi) {
        if (vi == null || vi.isEmpty()) return "rejected (empty)";
        if (vi.equals(ja)) return "rejected (copied)";
        int letters = 0, latin = 0, jaLetters = 0;
        for (int i = 0; i < vi.length(); ) {
            int c = vi.codePointAt(i); i += Character.charCount(c);
            if (!Character.isLetter(c)) continue;
            letters++;
            if (Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN) latin++;
            else if (isJaLetter(c)) jaLetters++;
        }
        if (letters == 0) return "rejected (no letter)";
        if (jaLetters > 0) return "rejected (Japanese left: " + jaLetters + ")";
        if (latin < letters) return "rejected (other script: " + (letters - latin) + " letters)";
        if (vi.length() > ja.length() * 8 + 40 || vi.length() * 3 < ja.length()) return "rejected (length " + ja.length() + " -> " + vi.length() + ")";
        if ((vi.contains("(") || vi.contains("（")) && !(ja.contains("(") || ja.contains("（"))) return "rejected (an explanation in brackets)";
        String n = numbers(ja, vi);
        if (!n.equals("ok")) return n;
        String l = loop(ja, vi);
        if (!l.equals("ok")) return l;
        if (JA_NEG.matcher(JA_NOT_NEG.matcher(ja).replaceAll("")).find() && !VI_NEG_ANY.matcher(viKey(vi)).find()) return "rejected (negation lost)";
        return "ok";
    }

    /** "ok" when [ja] looks like a Japanese translation of [vi] */
    public static String checkViToJa(String vi, String ja) {
        if (ja == null || ja.isEmpty()) return "rejected (empty)";
        if (ja.equals(vi)) return "rejected (copied)";
        int letters = 0, jaLetters = 0, other = 0;
        for (int i = 0; i < ja.length(); ) {
            int c = ja.codePointAt(i); i += Character.charCount(c);
            if (!Character.isLetter(c)) continue;
            if (c < 0x80) continue;   //ASCII words: checked below (a name or brand said as it is)
            letters++;
            if (isJaLetter(c)) jaLetters++;
            else other++;   //Vietnamese letters (ă, ư, ...) or another script
        }
        Matcher w = ASCII_WORD.matcher(ja);
        while (w.find()) if (!vi.toLowerCase(java.util.Locale.ROOT).contains(w.group().toLowerCase(java.util.Locale.ROOT))) return "rejected (Latin word not in the source: " + w.group() + ")";
        if (letters == 0 || jaLetters * 10 < letters * 8) return "rejected (not Japanese: " + jaLetters + "/" + letters + ")";
        if (other > 0) return "rejected (Vietnamese or other letters left: " + other + ")";
        if (ja.length() > vi.length() * 2 + 20 || ja.length() * 6 < vi.length()) return "rejected (length " + vi.length() + " -> " + ja.length() + ")";
        if ((ja.contains("(") || ja.contains("（")) && !(vi.contains("(") || vi.contains("（"))) return "rejected (an explanation in brackets)";
        String n = numbers(vi, ja);
        if (!n.equals("ok")) return n;
        String l = loop(vi, ja);
        if (!l.equals("ok")) return l;
        String key = viKey(vi);
        if ((VI_NEG_STRONG.matcher(key).find() || VI_NEG_AT_ALL.matcher(key).find()) && !JA_NEG.matcher(ja).find() && !ja.contains("まだ") && !ja.matches("(?s).*な[。！!]?$")) return "rejected (negation lost)";
        return "ok";
    }

    /** kanji and katakana: what a translation is about (kana endings and punctuation say little) */
    private static String contentLetters(String ja) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ja.length(); ) {
            int c = ja.codePointAt(i); i += Character.charCount(c);
            Character.UnicodeBlock u = Character.UnicodeBlock.of(c);
            if (c == 0x30FC || c == 0x30FB) continue;   //ー ・
            if (u == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS || u == Character.UnicodeBlock.KATAKANA) b.appendCodePoint(c);
        }
        return b.toString();
    }

    /**
     * Setting viBothDoubtful: Nano's vi->ja answer was rejected and PLaMo's answer of the same sentence shares not one
     * kanji or katakana letter with it, each having at least {@link #DOUBT_MIN_LETTERS}: the two models read two
     * different sentences, which happens when the recognised Vietnamese is broken. True: neither is shown as a translation.
     */
    public static boolean bothDoubtful(String nanoRejected, String plamo) {
        if (nanoRejected == null || plamo == null) return false;
        String a = contentLetters(nanoRejected), b = contentLetters(plamo);
        if (a.codePointCount(0, a.length()) < DOUBT_MIN_LETTERS || b.codePointCount(0, b.length()) < DOUBT_MIN_LETTERS) return false;
        for (int i = 0; i < a.length(); ) {
            int c = a.codePointAt(i); i += Character.charCount(c);
            if (b.indexOf(c) >= 0) return false;
        }
        return true;
    }

    /** fewer content letters than this on either side: too short to call two readings different */
    public static final int DOUBT_MIN_LETTERS = 3;
}
