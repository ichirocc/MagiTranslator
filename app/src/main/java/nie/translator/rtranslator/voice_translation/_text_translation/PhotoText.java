package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a line read from a photo becomes before the model gets it, and what its translation gets back (no Android class:
 * tested on the desk). The model took "2圓ml" for two yen, lost 「」 and arrows, and rewrote staff numbers with their
 * names. The same rules as amount.rs, paste.rs and page.rs of MPtranslation, measured there.
 */
final class PhotoText {
    private PhotoText() {}

    // ----- amounts whose digits were not read for certain -----

    static final String UNKNOWN = "（量は不明）";
    /** money is written 円 today: these are zeros */
    private static final String SURE = "圓囗";
    /** a zero only beside a digit and before a unit (2口 is two sips) */
    private static final String PERHAPS = "口ロ〇○OQD";

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean has(String all, char c) {
        return all.indexOf(c) >= 0;
    }

    /** where the unit that begins at {@code i} ends, spaces before and inside it left out, and its right form; null: none */
    private static Object[] unit(String s, int i) {
        int a = i;
        while (a < s.length() && s.charAt(a) == ' ') a++;
        if (a >= s.length()) return null;
        int b = a + 1;
        while (b < s.length() && s.charAt(b) == ' ') b++;
        char one = s.charAt(a), two = b < s.length() && b - a <= 2 ? s.charAt(b) : 0;
        String name = one == 'm' && two != 0 && has("lLレしリ|」1I", two) ? "ml" : one == 'c' && two == 'c' ? "cc" : one == 'm' && two == 'g' ? "mg" : null;
        int end = b + 1;
        if (name == null) {
            end = a + 1;
            //the ml of a pixel font read as one kanji (125引を); 引く and 引き are words
            if (one == '引' && !(end < s.length() && has("くきいっかけこ", s.charAt(end))) || one == '㎖') name = "ml";
            else if (one == '㏄') name = "cc";
            else return null;
        }
        if (end < s.length() && s.charAt(end) < 128 && Character.isLetterOrDigit(s.charAt(end))) return null;
        return new Object[]{name, end};
    }

    /** what stands before a number says that it is an amount: 飲み物：, 水分量： */
    private static boolean named(String before) {
        String t = before.stripTrailing(), name = t.replaceAll("[:：.]+$", "");
        return name.length() < t.length() && name.stripTrailing().matches("(?s).*[量物分食汁]");
    }

    /** the numbers not read for certain: from, to (the unit left out) */
    static List<int[]> unsure(String s) {
        List<int[]> out = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            int start = i;
            while (i < s.length() && (digit(s.charAt(i)) || has(SURE, s.charAt(i)) || has(PERHAPS, s.charAt(i)) || s.charAt(i) == ' ')) i++;
            if (i == start) { i++; continue; }
            int from = start, to = i;
            while (from < to && s.charAt(from) == ' ') from++;
            while (to > from && s.charAt(to - 1) == ' ') to--;
            boolean digit = false, sure = false, odd = false, zero = true;
            for (char c : s.substring(from, to).toCharArray()) {
                digit |= digit(c);
                sure |= has(SURE, c);
                odd |= has(PERHAPS, c);
                zero &= c == '0' || c == ' ';
            }
            boolean perhaps = digit && odd;
            zero &= digit;   //nobody writes down that 0 ml were drunk: 100cc lost its first digits
            boolean part = from > 1 && has(".:/：．", s.charAt(from - 1));
            boolean ofTime = part && digit(s.charAt(from - 2));
            boolean share = part && s.charAt(from - 1) == '/' && perhaps;   //4/1ロ of a meal
            if (share || !ofTime && (sure || perhaps && named(s.substring(0, from)) || (perhaps || zero) && unit(s, to) != null)) out.add(new int[]{from, to});
        }
        return out;
    }

    /** The line as the model gets it: an amount not known for certain is said to be unknown, the digits and the unit of the others stand together (2 0 0 m l). */
    static String toTranslate(String s) {
        List<int[]> bad = unsure(s);
        StringBuilder out = new StringBuilder();
        int i = 0;
        next:
        while (i < s.length()) {
            for (int[] b : bad) if (b[0] == i) {
                out.append(UNKNOWN);
                Object[] u = unit(s, b[1]);
                i = u == null ? b[1] : (int) u[1];
                continue next;
            }
            if (!digit(s.charAt(i))) { out.append(s.charAt(i++)); continue; }
            int to = i;
            StringBuilder n = new StringBuilder();
            while (to < s.length()) {
                if (digit(s.charAt(to))) n.append(s.charAt(to));
                else if (s.charAt(to) != ' ' || to + 1 >= s.length() || !digit(s.charAt(to + 1))) break;
                to++;
            }
            Object[] u = unit(s, to);
            out.append(u != null || named(out.toString()) ? n : s.substring(i, to));
            if (u != null) {
                out.append((String) u[0]);
                to = (int) u[1];
            }
            i = to;
        }
        return out.toString();
    }

    // ----- times -----

    /** 08:圓 is 08:00 and nothing else; not where a word follows (10:圓形) */
    private static final Pattern SURE_TIME = Pattern.compile("(?<![0-9])([01]?[0-9]|2[0-4])([:：])[圓園囗](?![\\p{L}\\p{N}])");

    static String sureTimes(String s) {
        return SURE_TIME.matcher(s).replaceAll("$1$200");
    }

    /**
     * Words of a care record as they are read from small letters, where no such word exists (the same as the Windows
     * version's {@code lookalike::NO_WORDS}): 血庄 was translated as bleeding.
     */
    private static final String[][] NO_WORDS = {{"血庄", "血圧"}, {"幅吐", "嘔吐"}, {"誤燕", "誤嚥"}, {"再人居", "再入居"}, {"惠化", "悪化"},
            {"恵化", "悪化"}, {"移秉", "移乗"}, {"体干(?![しすさせそ])", "体幹"}};

    /** 飲まれす。 認めす、: a ず that lost its two dots, "not" gone with them. No verb ends so (です and ます do); the same as the Windows version's negation.rs */
    private static final Pattern LOST_DOTS = Pattern.compile("(?:(?<=[\\u4E00-\\u9FA5々][れめけせえげべねじきちにびみり])|(?<=[\\u4E00-\\u9FA5々][ぁ-ん][れめけせえげべねじきちにびみり])"
            + "|(?<=でき)|(?<=召し上がら)|(?<=[分わ]から))す(?=[ \\u3000]*(?:[。.、，,]|$))");
    private static final Pattern LOST_DOTS_NI = Pattern.compile("(?:(?<=[\\u4E00-\\u9FA5々]わ)|(?<=つかまら))(?<![合交]わ)すに(?![はも])");

    static String sureWords(String s) {
        for (String[] w : NO_WORDS) s = s.replaceAll(w[0], w[1]);
        s = LOST_DOTS.matcher(s).replaceAll("ず");
        return LOST_DOTS_NI.matcher(s).replaceAll("ずに");
    }

    // ----- the number of a member of staff with the name in kana -----

    private static final Pattern NUMBERED = Pattern.compile("([0-9]{4,8})[\\u30A1-\\u30FC\\uFF66-\\uFF9F]{2,20}");

    /** the number of "004417 ﾐﾎﾝ ﾋﾟﾉｷｵ", null: the line is something else */
    static String staffNumber(String line) {
        Matcher m = NUMBERED.matcher(line.replaceAll("[\\s　]+", ""));
        return m.matches() ? m.group(1) : null;
    }

    /** One number has one name: its lines get the reading most of them have (ヒ, ビ and ピ differ by a dot or two). */
    static void sameNames(List<String> lines) {
        Map<String, List<Integer>> by = new LinkedHashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            String number = staffNumber(lines.get(i));
            if (number != null) by.computeIfAbsent(number, k -> new ArrayList<>()).add(i);
        }
        for (List<Integer> own : by.values()) {
            String best = null;
            int most = 0;
            for (int i : own) {
                int votes = 0;
                for (int k : own) if (bare(lines.get(k)).equals(bare(lines.get(i)))) votes++;
                if (votes > most) { most = votes; best = lines.get(i); }
            }
            for (int i : own) lines.set(i, best);
        }
    }

    private static String bare(String s) {
        return s.replaceAll("[\\s　]+", "");
    }

    // ----- arrows -----

    /** A line cut at its arrows (とろみなし→【とろみA】に変更): the model left them out and made one thing of both sides. Not beside a number (36→37). */
    static List<String> atArrows(String line) {
        List<String> out = new ArrayList<>();
        int from = 0;
        for (int i = 0; i < line.length(); i++) {
            if (!has("→⇒➡", line.charAt(i))) continue;
            String before = line.substring(0, i).stripTrailing(), after = line.substring(i + 1).stripLeading();
            if (before.isEmpty() || after.isEmpty() || Character.isDigit(before.charAt(before.length() - 1)) || Character.isDigit(after.charAt(0))) continue;
            add(out, line.substring(from, i));
            out.add(String.valueOf(line.charAt(i)));
            from = i + 1;
        }
        add(out, line.substring(from));
        return out;
    }

    private static void add(List<String> out, String s) {
        if (!s.trim().isEmpty()) out.add(s.trim());
    }

    // ----- marks in pairs -----

    private static final String OPEN = "「『【＜〈《［〔“<", SHUT = "」』】＞〉》］〕”>";

    /** the marks around the whole of a text (「入浴」): the opening and the closing one, null: none, or more inside */
    static char[] around(String t) {
        int k = t.length() < 3 ? -1 : OPEN.indexOf(t.charAt(0));
        if (k < 0 || t.charAt(t.length() - 1) != SHUT.charAt(k)) return null;
        String in = t.substring(1, t.length() - 1);
        return in.trim().isEmpty() || has(in, OPEN.charAt(k)) || has(in, SHUT.charAt(k)) ? null : new char[]{OPEN.charAt(k), SHUT.charAt(k)};
    }

    /** a pair of marks in a text: where each stands, and whether it is a quotation mark or a bracket */
    private static final class Pair {
        final int a, aEnd, b, bEnd;
        final boolean quote;

        Pair(int a, int aEnd, int b, int bEnd, boolean quote) {
            this.a = a;
            this.aEnd = aEnd;
            this.b = b;
            this.bEnd = bEnd;
            this.quote = quote;
        }

        boolean holds(int i) { return i >= a && i < aEnd || i >= b && i < bEnd; }
    }

    private static List<Pair> ownMarks(String t) {
        List<Pair> out = new ArrayList<>();
        List<Integer> open = new ArrayList<>();
        for (int i = 0; i < t.length(); i++) {
            if (has(OPEN, t.charAt(i))) { open.add(i); continue; }
            int k = SHUT.indexOf(t.charAt(i));
            if (k < 0) continue;
            for (int o = open.size() - 1; o >= 0; o--) if (t.charAt(open.get(o)) == OPEN.charAt(k)) {
                int from = open.remove(o);
                out.add(new Pair(from, from + 1, i, i + 1, has("「『“", OPEN.charAt(k))));
                break;
            }
        }
        out.sort((x, y) -> x.a - y.a);
        return out;
    }

    private static final String[][] MODELS = {{"[[", "]]"}, {"[", "]"}, {"‘", "’"}, {"\"", "\""}, {"'", "'"}};

    private static boolean taken(List<Pair> out, int i) {
        for (Pair p : out) if (p.holds(i)) return true;
        return false;
    }

    /** the same in a translation, where the model writes 'x' and "x" for 「x」 and [x] for 【x】 */
    private static List<Pair> modelsMarks(String t) {
        List<Pair> out = ownMarks(t);
        for (int m = 0; m < MODELS.length; m++) {
            String open = MODELS[m][0], shut = MODELS[m][1];
            boolean quote = m >= 2;
            int from = 0;
            for (int a; (a = t.indexOf(open, from)) >= 0; ) {
                from = a + open.length();
                if (taken(out, a) || quote && a > 0 && inWord(t.charAt(a - 1))) continue;   //'x' begins a word: no apostrophe
                int b = t.indexOf(shut, from);
                if (b < 0) break;
                if (taken(out, b)) continue;
                out.add(new Pair(a, from, b, b + shut.length(), quote));
                from = b + shut.length();
            }
        }
        out.sort((x, y) -> x.a - y.a);
        return out;
    }

    /** a letter, a digit, or a vowel sign of Devanagari */
    private static boolean inWord(char c) {
        int type = Character.getType(c);
        return Character.isLetterOrDigit(c) || type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK;
    }

    /** The translation with the marks of its source (『とろみA』, not 'x A'): quotation marks and brackets each by themselves, only where the translation has as many of them or the source has one kind. */
    static String withMarks(String source, String translation) {
        List<Pair> own = ownMarks(source);
        if (own.isEmpty()) return translation;
        List<Pair> there = modelsMarks(translation);
        List<Object[]> put = new ArrayList<>();
        for (boolean quote : new boolean[]{true, false}) {
            List<Pair> a = new ArrayList<>(), b = new ArrayList<>();
            for (Pair p : own) if (p.quote == quote) a.add(p);
            for (Pair p : there) if (p.quote == quote) b.add(p);
            if (a.isEmpty()) continue;
            boolean one = true;
            for (Pair p : a) one &= source.charAt(p.a) == source.charAt(a.get(0).a);
            if (a.size() != b.size() && !one) continue;
            for (int i = 0; i < b.size(); i++) {
                Pair m = a.get(Math.min(i, a.size() - 1)), p = b.get(i);
                put.add(new Object[]{p.a, p.aEnd, source.substring(m.a, m.aEnd)});
                put.add(new Object[]{p.b, p.bEnd, source.substring(m.b, m.bEnd)});
            }
        }
        Collections.sort(put, (x, y) -> (int) y[0] - (int) x[0]);
        StringBuilder out = new StringBuilder(translation);
        for (Object[] p : put) out.replace((int) p[0], (int) p[1], (String) p[2]);
        return out.toString();
    }
}
