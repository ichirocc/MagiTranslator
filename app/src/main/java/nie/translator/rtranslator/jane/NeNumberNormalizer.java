package nie.translator.rtranslator.jane;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/**
 * ネパール語の数詞を数字に置き換える前処理（ne->ja 翻訳の直前。JaNeTranslator と PlamoTranslator の両方が {@link #forNeJa} を通す）。
 * - 11〜99 の数詞（不規則な単語・綴りの揺れ込み）を数字へ。例: सत्तरी मिनेट -> 70 मिनेट。सत्र（17）は「会期」とも読めるので、
 *   後ろに単位・数え方（मिनेट, दिन, जना, बजे ...）か सय/हजार/लाख/करोड があるときだけ
 * - 大きな数: दुई सय तीन हजार -> 203000、साढे तीन लाख -> 350000、डेढ सय -> 150（整数になるときだけ。ならない・並びがおかしい
 *   （दुई करोड करोड）ときは語のまま。数字と सय などが混ざった形は出さない）
 * - 時刻: सवा/साढे/पौने + 数 + बजे -> 2:15 / 2:30 / 1:45 बजे、डेढ बजे -> 1:30 बजे、अढाई बजे -> 2:30 बजे
 * - 4 分の 1 の半端（सवा・पौने・पौन）は、長さ・重さ・量・金額でも数字へ。モデルはほぼ全部まちがえる（सवा दुई किलो -> 82キロ、
 *   पौन घण्टा -> 56時間。54 文で 2 文しか合わず、数字にすると 54 文とも合う。2026-12-23 測定）:
 *   सवा दुई घण्टा -> 2 घण्टा 15 मिनेट、पौन घण्टा -> 45 मिनेट、सवा दुई किलो -> 2.25 किलो、सवा सय -> 125。日・週・月・年は語のまま
 * - 時刻でないほかの半端（साढे तीन घण्टा, डेढ घण्टा, अढाई किलो）は語のまま残す（モデルは正しく訳す。1.5 にすると「1時間半」と
 *   照合できず、検査が NUMBER_LOST にした）。体温だけは数字にする（साढे सैंतीस डिग्री を 35.5度 と訳した）-> 37.5 डिग्री
 * - モデルが読みちがえる数の言い方（2026-12-23 測定）: आठ बज्न दस मिनेट बाँकी -> 7:50 बजे、तीन चौथाइ -> 3/4、अठतीस दशमलव दुई -> 38.2、
 *   एक सय चालीस नब्बे（血圧の話のとき）-> 140/90、पाँच गते -> 5 गते、आधा लिटर -> 500 मिलिलिटर
 * - デーヴァナーガリー数字 ०-९ -> 0-9。U+200C/U+200D は取り除く
 * 1 桁の数（एक, छ など）は単独では変換しない（छ は「〜です」とも読めるため）。同じ理由で、दुई सय छ（200 です）の छ も数に足さない。
 * 語の切れ目はデーヴァナーガリーの文字（ダンダ । ॥ は除く）と数字で判定する。正規表現の繰り返しを使わず Java で走査し、例外は出さない。
 * Generated from ColabMagi pipeline _NE_NUM_WORDS_11_99 (2026-12-21).
 */
public final class NeNumberNormalizer {
    private NeNumberNormalizer() {}

    private static final String[][] WORDS = {
        {"एघार", "11"},
        {"बाह्र", "12"},
        {"तेह्र", "13"},
        {"चौध", "14"},
        {"पन्ध्र", "15"},
        {"सोह्र", "16"},
        {"सत्र", "17"},
        {"अठार", "18"},
        {"उन्नाइस", "19"},
        {"उन्नाईस", "19"},
        {"बिस", "20"},
        {"बीस", "20"},
        {"एक्काइस", "21"},
        {"एक्काईस", "21"},
        {"बाइस", "22"},
        {"बाईस", "22"},
        {"तेइस", "23"},
        {"तेईस", "23"},
        {"चौबीस", "24"},
        {"पच्चीस", "25"},
        {"छब्बीस", "26"},
        {"सत्ताइस", "27"},
        {"सत्ताईस", "27"},
        {"अट्ठाइस", "28"},
        {"अठ्ठाइस", "28"},
        {"अठ्ठाईस", "28"},
        {"अट्ठाईस", "28"},
        {"उनन्तीस", "29"},
        {"तीस", "30"},
        {"एकतीस", "31"},
        {"बत्तीस", "32"},
        {"तेत्तीस", "33"},
        {"चौँतीस", "34"},
        {"चौंतीस", "34"},
        {"पैँतीस", "35"},
        {"पैंतीस", "35"},
        {"छत्तीस", "36"},
        {"सैँतीस", "37"},
        {"सैंतीस", "37"},
        {"अठतीस", "38"},
        {"अड्तीस", "38"},
        {"उनन्चालीस", "39"},
        {"चालिस", "40"},
        {"चालीस", "40"},
        {"एकचालीस", "41"},
        {"बयालीस", "42"},
        {"त्रिचालीस", "43"},
        {"चवालीस", "44"},
        {"पैँतालीस", "45"},
        {"पैंतालिस", "45"},
        {"पैंतालीस", "45"},
        {"छयालीस", "46"},
        {"सतचालीस", "47"},
        {"अठचालीस", "48"},
        {"उनन्चास", "49"},
        {"पचास", "50"},
        {"एकाउन्न", "51"},
        {"बाउन्न", "52"},
        {"त्रिपन्न", "53"},
        {"चउन्न", "54"},
        {"पचपन्न", "55"},
        {"छपन्न", "56"},
        {"सन्ताउन्न", "57"},
        {"अन्ठाउन्न", "58"},
        {"उनन्साठी", "59"},
        {"साठी", "60"},
        {"साठ्ठी", "60"},
        {"एकसट्ठी", "61"},
        {"बयसट्ठी", "62"},
        {"त्रिसट्ठी", "63"},
        {"चौँसट्ठी", "64"},
        {"चौंसट्ठी", "64"},
        {"पैँसट्ठी", "65"},
        {"पैंसट्ठी", "65"},
        {"छयसट्ठी", "66"},
        {"सतसट्ठी", "67"},
        {"अठसट्ठी", "68"},
        {"उनन्सत्तरी", "69"},
        {"सत्तरी", "70"},
        {"एकहत्तर", "71"},
        {"बहत्तर", "72"},
        {"त्रिहत्तर", "73"},
        {"चौहत्तर", "74"},
        {"पचहत्तर", "75"},
        {"छयहत्तर", "76"},
        {"सतहत्तर", "77"},
        {"अठहत्तर", "78"},
        {"उनासी", "79"},
        {"असी", "80"},
        {"अस्सी", "80"},
        {"एकासी", "81"},
        {"बयासी", "82"},
        {"त्रियासी", "83"},
        {"चौरासी", "84"},
        {"पचासी", "85"},
        {"छयासी", "86"},
        {"सतासी", "87"},
        {"अठासी", "88"},
        {"उनान्नब्बे", "89"},
        {"नब्बे", "90"},
        {"एकान्नब्बे", "91"},
        {"बयान्नब्बे", "92"},
        {"त्रियान्नब्बे", "93"},
        {"चौरान्नब्बे", "94"},
        {"पन्चानब्बे", "95"},
        {"छयान्नब्बे", "96"},
        {"सन्तान्नब्बे", "97"},
        {"अन्ठान्नब्बे", "98"},
        {"उनान्सय", "99"}
    };
    private static final String[][] SMALL = {
        {"एक", "1"},
        {"दुई", "2"},
        {"तीन", "3"},
        {"चार", "4"},
        {"पाँच", "5"},
        {"छ", "6"},
        {"सात", "7"},
        {"आठ", "8"},
        {"नौ", "9"},
        {"दस", "10"},
        {"दश", "10"}
    };
    private static final Map<String, Integer> NUM = new HashMap<>();   // 1〜99
    private static final Set<String> WORD_11_99 = new HashSet<>();
    static {
        for (String[] e : WORDS) { NUM.put(e[0], Integer.parseInt(e[1])); WORD_11_99.add(e[0]); }
        for (String[] e : SMALL) NUM.putIfAbsent(e[0], Integer.parseInt(e[1]));
    }
    private static final String[] SCALE_WORDS = {"करोड", "लाख", "हजार", "सय"};
    private static final long[] SCALE_VALUES = {10000000L, 100000L, 1000L, 100L};
    // सत्र is also "session/term": a number only before one of these (or a scale word)
    private static final String[] UNITS = {"मिनेट", "मिनट", "घण्टा", "घन्टा", "घंटा", "सेकेन्ड", "दिन", "हप्ता", "वर्ष", "बर्ष", "साल",
            "महिना", "जना", "वटा", "ओटा", "पटक", "रुपैयाँ", "रुपियाँ", "बजे", "किलो", "ग्राम", "लिटर", "मिलि", "मिटर", "प्रतिशत", "डिग्री", "गते"};
    // a quarter more or less of these is written out in digits (an ending may be written on: घण्टासम्म)
    private static final String[] HOURS = {"घण्टा", "घन्टा", "घंटा"};
    private static final String[] MEASURES = {"किलो", "लिटर", "मिटर", "ग्राम", "केजी", "डिग्री"};
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100), LIMIT = new BigDecimal("1e15");
    private static final BigDecimal QUARTER = new BigDecimal("0.25");
    private static final String[] PRESSURE = {"रक्तचाप", "प्रेसर", "बिपी", "बीपी"};
    private static final Set<String> EVERY = new HashSet<>(Arrays.asList("दिनमा", "हप्तामा", "महिनामा", "घण्टामा", "घन्टामा", "घंटामा"));
    private static final Set<String> NOT_EVERY = new HashSet<>(Arrays.asList("हरेक", "प्रत्येक", "हर", "गत", "पछिल्लो", "बितेको", "यी", "यो", "यति", "त्यो", "जम्मा"));
    private static final Set<String> YOU_ENDING = new HashSet<>(Arrays.asList("को", "का", "की", "लाई", "ले", "सँग", "संग", "सँगै", "संगै", "बाट", "मा", "हरू", "हरु", "हरूको", "हरुको", "हरूलाई", "हरुलाई", "हरूले", "हरुले"));
    //magi.435: answer words after a lone हजुर (हजुर ठिक छ, हजुर बुझें): an answer, not "you"
    private static final Set<String> ANSWER = new HashSet<>(Arrays.asList("ठिक", "ठीक", "बुझें", "बुझेँ", "हुन्छ", "हो", "अँ", "हजुर"));
    private static final Set<String> FIRST_PERSON = new HashSet<>(Arrays.asList("म", "हामी", "मैले", "हामीले", "मलाई", "हामीलाई", "मेरो", "हाम्रो"));   // हुन्छ हजुर म आउँछु: a call, not "you"
    private static final Set<String> MEDICINE = new HashSet<>(Arrays.asList("औषधि", "औषधी", "दबाइ", "दबाई", "ओखती", "गोली"));
    private static final Set<String> POINT = new HashSet<>(Arrays.asList("दशमलव", "पोइन्ट", "प्वाइन्ट", "पोइण्ट"));
    // several hundred, about a hundred: not one hundred and ...
    private static final Set<String> MANY = new HashSet<>(Arrays.asList("केही", "कयौं", "कैयौं", "कैयन", "थुप्रै", "हरेक", "प्रति", "प्रत्येक", "करिब", "झन्डै"));
    /** 2 हजार 11मा, 2 हजार 5 सयको: an ending written on the last word of a number with scale words; a hair space keeps it apart while the number is read */
    private static final Pattern ENDING_ON = Pattern.compile("((?:सय|हजार|लाख|करोड)\\s+[0-9]{1,3})(?=[\\u0900-\\u0963\\u0970-\\u097F])"
            + "|((?:हजार|लाख|करोड)\\s+[0-9\\u0900-\\u0963\\u0970-\\u097F]+\\s+(?:सय|हजार|लाख))(?=(?:को|का|की|ले|लाई|मा|बाट|देखि|सम्म|भन्दा|भित्र|वटा|जना|जति)(?![\\u0900-\\u0963\\u0970-\\u097F]))");
    private static final String HAIR = "\u200A";

    /** The ne->ja hook of both engines: normalised unless -Djane.neNumbers=false, the raw text on any failure. */
    public static String forNeJa(String t) {
        if (t == null || !Boolean.parseBoolean(System.getProperty("jane.neNumbers", "true"))) return t;
        return normalize(t);
    }

    /** Never throws: on any failure the text comes back as it was. */
    public static String normalize(String text) {
        if (text == null || text.isEmpty()) return text;
        try {
            return normalizeUnsafe(text);
        } catch (RuntimeException | StackOverflowError e) {
            return text;
        }
    }

    private static boolean wordChar(char c) {
        return (c >= '\u0900' && c <= '\u097F' && c != '\u0964' && c != '\u0965') || (c >= '0' && c <= '9');
    }

    private static boolean isDigit(char c) { return c >= '0' && c <= '9'; }

    private static String digits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\u200C' || c == '\u200D') continue;
            b.append(c >= '०' && c <= '९' ? (char) ('0' + (c - '०')) : c);
        }
        return b.toString();
    }

    private static boolean allDigits(String t, int from, int to) {
        if (from >= to) return false;
        for (int i = from; i < to; i++) if (!isDigit(t.charAt(i))) return false;
        return true;
    }

    /** A plain number: a known word (1〜99), up to 12 digits, or digits with a decimal part; null otherwise. */
    private static BigDecimal number(String t) {
        Integer v = NUM.get(t);
        if (v != null) return BigDecimal.valueOf(v);
        if (t.length() > 15) return null;
        int dot = t.indexOf('.');
        if (dot < 0) return t.length() <= 12 && allDigits(t, 0, t.length()) ? new BigDecimal(t) : null;
        return allDigits(t, 0, dot) && allDigits(t, dot + 1, t.length()) ? new BigDecimal(t) : null;
    }

    private static long scale(String t) {
        for (int i = 0; i < SCALE_WORDS.length; i++) if (SCALE_WORDS[i].equals(t)) return SCALE_VALUES[i];
        return 0;
    }

    /** दुईसय: the number part of a number with its scale written on (उनान्सय is a word of its own: number() first). */
    private static BigDecimal attachedNumber(String t) {
        for (String u : SCALE_WORDS)
            if (t.endsWith(u) && t.length() > u.length()) return number(t.substring(0, t.length() - u.length()));
        return null;
    }

    private static long attachedScale(String t) {
        for (int i = 0; i < SCALE_WORDS.length; i++) if (t.endsWith(SCALE_WORDS[i])) return SCALE_VALUES[i];
        return 0;
    }

    /** सवा +1/4, साढे +1/2, पौने -1/4: in quarters, 0 when not one of them */
    private static int fractionQuarters(String t) {
        if (t.equals("सवा")) return 1;
        if (t.equals("साढे") || t.equals("साढ़े")) return 2;
        if (t.equals("पौने")) return -1;
        return 0;
    }

    /**
     * {@code n} and {@code q} quarters (1, 2 or -1) of {@code unit}: सवा दुई घण्टा -> 2 घण्टा 15 मिनेट, पौने एक घण्टाको -> 45 मिनेटको,
     * सवा दुई किलो -> 2.25 किलो. A half only of a temperature (साढे सैंतीस डिग्री was read as 35.5 -> 37.5 डिग्री): the model reads
     * साढे तीन घण्टा, अढाई किलो as they are. Null for any other unit or number.
     */
    private static String quarter(BigDecimal n, int q, String unit) {
        String hs = whole(n);
        if (unit == null || hs == null || hs.length() > 3 || n.signum() <= 0 || (q == 2 && !unit.startsWith("डिग्री"))) return null;
        for (String h : HOURS)
            if (unit.startsWith(h)) {
                int m = Integer.parseInt(hs) * 60 + q * 15;
                return (m >= 60 ? m / 60 + " " + h + " " : "") + m % 60 + " मिनेट" + unit.substring(h.length());
            }
        for (String u : MEASURES) if (unit.startsWith(u)) return n.add(QUARTER.multiply(BigDecimal.valueOf(q))).stripTrailingZeros().toPlainString() + " " + unit;
        return null;
    }

    /** डेढ 1.5, अढाई 2.5 */
    private static BigDecimal halfWord(String t) {
        if (t.equals("डेढ")) return new BigDecimal("1.5");
        if (t.equals("अढाई") || t.equals("अढाइ")) return new BigDecimal("2.5");
        return null;
    }

    private static boolean unitOrScale(String t) {
        if (t == null) return false;
        if (scale(t) > 0) return true;
        for (String u : UNITS) if (t.startsWith(u)) return true;
        return false;
    }

    /** A whole number as digits, null when it has a fraction. */
    private static String whole(BigDecimal v) {
        BigDecimal s = v.stripTrailingZeros();
        return s.scale() <= 0 ? s.toPlainString() : null;
    }

    private static String normalizeUnsafe(String text) {
        String s = ENDING_ON.matcher(digits(text)).replaceAll("$0" + HAIR);
        int n = s.length();
        // words: maximal runs of Devanagari letters (not the danda) and digits; 37.5 stays one word
        List<int[]> spans = new ArrayList<>();
        for (int i = 0; i < n; ) {
            if (!wordChar(s.charAt(i))) { i++; continue; }
            int j = i;
            while (j < n && (wordChar(s.charAt(j)) || (s.charAt(j) == '.' && j + 1 < n && isDigit(s.charAt(j - 1)) && isDigit(s.charAt(j + 1))))) j++;
            spans.add(new int[]{i, j});
            i = j;
        }
        int w = spans.size();
        String[] tok = new String[w];
        boolean[] joined = new boolean[w];   // joined[k]: only white space between word k-1 and word k
        for (int k = 0; k < w; k++) {
            tok[k] = s.substring(spans.get(k)[0], spans.get(k)[1]);
            if (k > 0) {
                boolean ws = true;
                for (int i = spans.get(k - 1)[1]; i < spans.get(k)[0]; i++) if (!Character.isWhitespace(s.charAt(i))) { ws = false; break; }
                joined[k] = ws;
            }
        }
        String[] repl = new String[w];   // the replacement of words k..runEnd[k]
        int[] runEnd = new int[w];
        int[] last = new int[1];
        boolean pressure = false;   // the text speaks of blood pressure
        for (String t : tok) for (String p : PRESSURE) if (t.startsWith(p)) pressure = true;
        for (int k = 0; k < w; k++) {
            String next = k + 1 < w && joined[k + 1] ? tok[k + 1] : null;
            int until = phrase(tok, joined, k, pressure, repl);
            if (until >= k) { runEnd[k] = until; k = until; continue; }
            int q = fractionQuarters(tok[k]);
            if (next != null && number(next) == null && (q == 1 || q == -1 || tok[k].equals("पौन"))) {
                // no number of its own: सवा घण्टा = one and a quarter, पौन किलो = three quarters, सवा सय = 125
                String r = quarter(BigDecimal.ONE, q == 1 ? 1 : -1, next);
                last[0] = k + 1;
                if (r == null && q == 1 && scale(next) > 0) r = big(tok, joined, k, QUARTER.add(BigDecimal.ONE), last);
                if (r != null) { repl[k] = r; runEnd[k] = last[0]; k = last[0]; }
                continue;
            }
            BigDecimal half = halfWord(tok[k]);
            if (q != 0 || half != null) {
                int numAt = q != 0 ? k + 1 : k;
                BigDecimal v = q != 0 ? (next != null ? number(next) : null) : half;
                if (v == null) continue;
                String after = numAt + 1 < w && joined[numAt + 1] ? tok[numAt + 1] : null;
                if (after != null && after.startsWith("बजे")) {   // a clock time
                    String r = null;
                    if (q == 0) r = (half.intValue()) + ":30";   // डेढ 1:30, अढाई 2:30
                    else {
                        String hs = whole(v);
                        int h = hs != null && hs.length() <= 2 ? Integer.parseInt(hs) : -1;
                        if (h >= 1 && h <= 24) r = q == 1 ? h + ":15" : q == 2 ? h + ":30" : (h == 1 ? 12 : h - 1) + ":45";
                    }
                    if (r != null) { repl[k] = r; runEnd[k] = numAt; }
                    k = numAt;
                    continue;
                }
                String part = quarter(q != 0 ? v : BigDecimal.valueOf(half.intValue()), q != 0 ? q : 2, after);   // डेढ = one and two quarters
                if (part != null) { repl[k] = part; runEnd[k] = numAt + 1; k = numAt + 1; continue; }
                BigDecimal first = q != 0 ? v.add(BigDecimal.valueOf(q).divide(BigDecimal.valueOf(4))) : v;
                String r = big(tok, joined, numAt, first, last);
                if (r != null) { repl[k] = r; runEnd[k] = last[0]; }
                k = Math.max(numAt, last[0]);   // not a clock, not a whole number: the words stay (no 2.25, no "1.5 सय")
                continue;
            }
            int lone = Math.max(loneHundred(tok, joined, k, last), loneThousand(tok, joined, k, last));
            if (lone > 0) { repl[k] = String.valueOf(lone); runEnd[k] = last[0]; k = last[0]; continue; }
            if (number(tok[k]) == null && attachedNumber(tok[k]) == null) continue;
            last[0] = -1;
            String r = big(tok, joined, k, null, last);
            if (r != null) { repl[k] = r; runEnd[k] = last[0]; k = last[0]; continue; }
            if (last[0] >= k) { k = last[0]; continue; }   // a run of scale words that is not a number: left as written
            if (!WORD_11_99.contains(tok[k])) continue;
            if (tok[k].equals("सत्र") && !unitOrScale(next)) continue;
            repl[k] = String.valueOf(NUM.get(tok[k])); runEnd[k] = k;
        }
        for (int k = 1; k < w; k++)   // 3 चोटि (three times) is read as 35 minutes, a glass, four o'clock; 3 पटक is read right
            if (repl[k] == null && joined[k] && tok[k].startsWith("चोटि") && (number(tok[k - 1]) != null || tok[k - 1].equals("कति"))) {
                repl[k] = "पटक" + tok[k].substring("चोटि".length());
                runEnd[k] = k;
            }
        for (int k = 0; k + 3 < w; k++) {   // दुई दिनमा एक पटक (once in two days) is read as twice a day; with हरेक before it, it is read right
            BigDecimal v = repl[k] == null || runEnd[k] == k ? number(tok[k]) : null;
            if (v == null || v.compareTo(BigDecimal.valueOf(2)) < 0 || v.compareTo(BigDecimal.valueOf(60)) > 0 || !joined[k + 1] || !joined[k + 2] || !joined[k + 3]) continue;
            if (!EVERY.contains(tok[k + 1]) || !(tok[k + 2].equals("एक") || tok[k + 2].equals("1")) || !(tok[k + 3].startsWith("पटक") || tok[k + 3].startsWith("चोटि"))) continue;
            if (k > 0 && joined[k] && (NOT_EVERY.contains(tok[k - 1]) || number(tok[k - 1]) != null)) continue;
            if (k + 4 < w && joined[k + 4] && (tok[k + 4].equals("मात्र") || tok[k + 4].equals("पनि"))) continue;   // in three days only once, not even once
            repl[k] = "हरेक " + (repl[k] == null ? tok[k] : repl[k]);
            runEnd[k] = k;
        }
        for (int k = 0; k + 2 < w; k++) {   // दुई-दुई घण्टामा (every two hours) is read as "two hours and two minutes"; with हरेक it is read right
            BigDecimal v = number(tok[k]);
            if (v == null || !v.equals(number(tok[k + 1])) || v.signum() <= 0 || v.compareTo(BigDecimal.valueOf(60)) > 0) continue;
            String gap = s.substring(spans.get(k)[1], spans.get(k + 1)[0]).trim();
            if (!(gap.isEmpty() || gap.equals("-") || gap.equals("–")) || !joined[k + 2] || !(EVERY.contains(tok[k + 2]) || tok[k + 2].equals("मिनेटमा") || tok[k + 2].equals("मिनटमा"))) continue;
            boolean every = k > 0 && joined[k] && tok[k - 1].equals("हरेक");
            if (!every && k > 0 && (number(tok[k - 1]) != null || (joined[k] && NOT_EVERY.contains(tok[k - 1])))) continue;
            repl[k] = (every ? "" : "हरेक ") + (repl[k] == null ? tok[k] : repl[k]);
            runEnd[k] = k + 1;
        }
        for (int k = 1; k + 3 < w; k++)   // औषधि खाएको 2 घण्टा भयो (two hours since the medicine) is read as taking it for two hours; खाएपछि is read right
            if (tok[k].equals("खाएको") && MEDICINE.contains(tok[k - 1]) && joined[k] && joined[k + 1] && joined[k + 2] && joined[k + 3] && number(tok[k + 1]) != null
                    && (tok[k + 2].matches("घ(?:ण्|न्|ं)टा|मिनेट|मिनट")) && tok[k + 3].startsWith("भ")) {
                repl[k] = "खाएपछि";
                runEnd[k] = k;
            }
        for (int k = 0; k < w; k++) {
            if (repl[k] != null) { k = runEnd[k]; continue; }
            boolean follows = k + 1 < w && joined[k + 1];
            // the polite "you" (हजुर) is read as "the day before yesterday", "mother-in-law", "buttocks"; तपाईं is read right.
            // As an answer or a call (हुन्छ हजुर।, हजुर, ...) it stays; हजुरआमा and हजुरबुबा (grandparents) are other words.
            if (tok[k].startsWith("हजुर") && (YOU_ENDING.contains(tok[k].substring(4)) || (tok[k].length() == 4 && follows && !FIRST_PERSON.contains(tok[k + 1])
                    && !tok[k + 1].startsWith("आमा") && !tok[k + 1].startsWith("बुबा") && !ANSWER.contains(tok[k + 1])))) {   //magi.435: हजुर आमा (spaced grandmother) and हजुर ठिक छ (an answer) stay
                repl[k] = "तपाईं" + tok[k].substring(4);
                runEnd[k] = k;
            // बिहान बेलुका (morning and evening) loses the evening; with र (and) both are read
            } else if (follows && ((tok[k].equals("बिहान") && (tok[k + 1].startsWith("बेलुका") || tok[k + 1].equals("साँझ"))) || (tok[k].equals("साँझ") && tok[k + 1].equals("बिहान")))) {
                repl[k] = "बिहान र बेलुका" + (tok[k + 1].startsWith("बेलुका") ? tok[k + 1].substring("बेलुका".length()) : "");
                runEnd[k] = k + 1;
            } else if (follows && (tok[k].equals("दिउँसो") || tok[k].equals("दिउसो")) && tok[k + 1].startsWith("बेलुका")) {   // morning, noon and evening
                repl[k] = "दिउँसो र " + tok[k + 1];
                runEnd[k] = k + 1;
            }
        }
        StringBuilder out = new StringBuilder(n);
        int pos = 0;
        for (int k = 0; k < w; k++) {
            if (repl[k] == null) continue;
            out.append(s, pos, spans.get(k)[0]).append(repl[k]);
            pos = spans.get(runEnd[k])[1];
            k = runEnd[k];
        }
        return out.append(s, pos, n).toString().replace(HAIR, "");
    }

    /** word k when only white space stands between it and word k-1, "" otherwise */
    private static String at(String[] tok, boolean[] joined, int k) { return k > 0 && k < tok.length && joined[k] ? tok[k] : ""; }

    /** सय 18: one hundred and eighteen with एक left out (speech recognition writes what is said), its last word in end[0]; -1 when it is something else (सय 2 सय: one or two hundred) */
    private static int loneHundred(String[] tok, boolean[] joined, int k, int[] end) {
        if (k >= tok.length || !tok[k].equals("सय") || !at(tok, joined, k + 1).matches("[0-9]{1,2}") || scale(at(tok, joined, k + 2)) > 0) return -1;
        if (counted(tok, joined, k)) return -1;
        end[0] = k + 1;
        return 100 + Integer.parseInt(tok[k + 1]);
    }

    /** हजार 5 सय: one thousand five hundred, said without एक and read as 500; -1 when it is something else */
    private static int loneThousand(String[] tok, boolean[] joined, int k, int[] end) {
        if (!tok[k].equals("हजार") || counted(tok, joined, k)) return -1;
        int[] to = {-1};
        int rest = small(tok, joined, k + 1, to);
        if (rest < 100 || scale(at(tok, joined, to[0] + 1)) > 0) return -1;
        end[0] = to[0];
        return 1000 + rest;
    }

    /** the scale word k has its number, or केही, करिब, in front of it */
    private static boolean counted(String[] tok, boolean[] joined, int k) {
        String before = k > 0 && joined[k] ? tok[k - 1] : "";
        return number(before) != null || halfWord(before) != null || fractionQuarters(before) != 0 || scale(before) > 0 || MANY.contains(before);
    }

    /** the value of a whole number of at most three digits from word k (एक सय चालीस = 140), its last word in end[0]; -1 when there is none */
    private static int small(String[] tok, boolean[] joined, int k, int[] end) {
        if (k >= tok.length || (k > 0 && !joined[k])) return -1;
        int lone = loneHundred(tok, joined, k, end);
        if (lone > 0) return lone;
        String r = number(tok[k]) == null && attachedNumber(tok[k]) == null ? null : big(tok, joined, k, null, end);
        if (r == null) {
            if (end[0] >= k || number(tok[k]) == null) return -1;
            r = whole(number(tok[k]));
            end[0] = k;
        }
        return r == null || r.length() > 3 ? -1 : Integer.parseInt(r);
    }

    /**
     * Set phrases that start at word k and that the model misreads; the replacement goes to repl[k]. Returns the last word
     * of the phrase, -1 when there is none.
     */
    private static int phrase(String[] tok, boolean[] joined, int k, boolean pressure, String[] repl) {
        String t = tok[k], n1 = at(tok, joined, k + 1);
        if (t.equals("आधा") && n1.startsWith("लिटर")) { repl[k] = "500 मिलिलिटर" + n1.substring("लिटर".length()); return k + 1; }
        int[] end = {-1};
        int a = small(tok, joined, k, end), e = end[0];
        if (a < 0) return -1;
        String u = at(tok, joined, e + 1), u2 = at(tok, joined, e + 2);
        if (a <= 10 && (u.startsWith("तारिख") || u.startsWith("गते"))) { repl[k] = String.valueOf(a); return e; }
        if (a < 10 && (u.startsWith("चौथाइ") || u.startsWith("चौथाई") || u.startsWith("तिहाइ") || u.startsWith("तिहाई"))) {
            int of = u.startsWith("चौ") ? 4 : 3;
            if (a >= of) return -1;
            repl[k] = a + "/" + of + u.substring(of == 4 ? "चौथाइ".length() : "तिहाइ".length());
            return e + 1;
        }
        if (POINT.contains(u)) {   // अठतीस दशमलव दुई -> 38.2
            BigDecimal f = u2.isEmpty() ? null : number(u2);
            String fs = f == null ? null : whole(f);
            if (fs == null || fs.length() > 2) return -1;
            repl[k] = a + "." + fs;
            return e + 2;
        }
        if (u.equals("बज्न") && a >= 1 && a <= 24) {   // आठ बज्न दस मिनेट बाँकी -> 7:50 बजे
            int m = small(tok, joined, e + 2, end), z = end[0];
            if (m < 1 || m > 59 || !at(tok, joined, z + 1).startsWith("मिनेट") || !at(tok, joined, z + 2).equals("बाँकी")) return -1;
            repl[k] = (a == 1 ? 12 : a - 1) + ":" + (60 - m < 10 ? "0" : "") + (60 - m) + " बजे";
            return z + 2;
        }
        if (pressure && a >= 60 && a <= 260) {   // एक सय चालीस नब्बे, एक सय चालीस बाइ नब्बे -> 140/90
            boolean by = u.equals("बाइ") || u.equals("बाई") || u.equals("बाय");
            int low = small(tok, joined, by ? e + 2 : e + 1, end);
            if (low < 30 || low >= a || low > 160 || unitOrScale(at(tok, joined, end[0] + 1))) return -1;
            repl[k] = a + "/" + low;
            return end[0];
        }
        return -1;
    }

    /**
     * A number with scale words from word {@code at}: करोड > लाख > हजार each at most once and falling, सय once per
     * group after a number below 100 (दुई सय तीन हजार = 203000, तीन करोड असी लाख = 38000000, एक हजार पाँच = 1005).
     * {@code firstValue} stands for the value of word {@code at} (साढे तीन -> 3.5). Returns the digits and sets
     * last[0] to the last word read; null when there is no scale word (last[0] = -1), or when the scales are out of order
     * (दुई करोड करोड) or the total is not a whole number (last[0] = the last word looked at, all of it left as written).
     */
    private static String big(String[] tok, boolean[] joined, int at, BigDecimal firstValue, int[] last) {
        BigDecimal total = BigDecimal.ZERO, cur = BigDecimal.ZERO;
        long lastBig = Long.MAX_VALUE;
        boolean hundred = false, units = false, lastNum = false;
        int scales = 0, end = at;
        last[0] = -1;
        for (int k = at; k < tok.length; k++) {
            if (k > at && !joined[k]) break;
            String t = tok[k];
            long sc = scale(t);
            if (sc == 0) {
                BigDecimal v = k == at && firstValue != null ? firstValue : number(t);
                long attached = 0;
                if (v == null) {
                    v = attachedNumber(t);
                    if (v == null) break;
                    attached = attachedScale(t);
                }
                if (lastNum) break;   // two numbers in a row: the number ended before
                if (k > at && t.equals("छ") && !unitOrScale(k + 1 < tok.length && joined[k + 1] ? tok[k + 1] : null)) break;   // सुगर दुई सय छ = 200 (is), not 206
                if (cur.signum() != 0) {
                    if (!hundred || units || v.compareTo(HUNDRED) >= 0) break;
                    cur = cur.add(v);
                    units = true;
                } else cur = v;
                lastNum = true;
                end = k;
                if (attached == 0) continue;
                sc = attached;
            }
            // a scale word (or one written on the number)
            boolean ok;
            if (cur.signum() <= 0) ok = false;
            else if (sc == 100) ok = !hundred && cur.compareTo(HUNDRED) < 0;
            else ok = sc < lastBig;
            if (!ok) { last[0] = k; return null; }
            if (sc == 100) { cur = cur.multiply(HUNDRED); hundred = true; units = false; }
            else { total = total.add(cur.multiply(BigDecimal.valueOf(sc))); cur = BigDecimal.ZERO; lastBig = sc; hundred = false; units = false; }
            lastNum = false;
            scales++;
            end = k;
        }
        if (scales == 0) return null;
        BigDecimal sum = total.add(cur);
        last[0] = end;
        return sum.signum() > 0 && sum.compareTo(LIMIT) < 0 ? whole(sum) : null;
    }
}
