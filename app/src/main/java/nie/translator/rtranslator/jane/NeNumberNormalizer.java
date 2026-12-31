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
 * - 時刻でない半端は、時間・日・週・月・年・わん・カップ（साढे तीन घण्टा, डेढ घण्टा）は語のまま残す（モデルは正しく訳す。1.5 にすると
 *   「1時間半」と照合できず、検査が NUMBER_LOST にした）。अढाई घण्टा は साढे दुई घण्टा にする（PLaMo 8B が「2時間」、अढाई किलो を
 *   「体重が減りました」と訳した。2026-12-31 測定）。体温（साढे सैंतीस डिग्री を 35.5度）、重さ・量（साढे बाह्र किलो を 18キロ）、
 *   薬・コップ・びんなど（साढे तीन चक्की を 35錠、अढाई बोतल を 25本）は数字にする -> 37.5 डिग्री、3.5 चक्की
 * - モデルが読みちがえる数の言い方（2026-12-23 測定）: आठ बज्न दस मिनेट बाँकी -> 7:50 बजे、तीन चौथाइ -> 3/4、अठतीस दशमलव दुई -> 38.2、
 *   एक सय चालीस नब्बे（血圧の話のとき）-> 140/90、पाँच गते -> 5 गते、आधा लिटर -> 500 मिलिलिटर
 * - 話した数の書かれ方（音声認識の文に多い。直したあとに書いた 60 文で 14 -> 58 文。2026-12-24 測定）:
 *   綴りのゆれ（पैतिस, छ्यासी, साडे）、数詞に付いた語尾（एक सय उन्नाइसमा を「100番19に」と訳した -> 119मा、सत्रौँ -> 17औँ）、
 *   単位を言わない半端（साढे सैंतीसभन्दा माथि を「35分の150より上」-> 37.5、साढे आठमा を「5時30分に」-> 8:30मा）、
 *   単位を言わない体温（राति 38.5 थियो を「夜中の1時45分」-> 38.5 डिग्री）、朝・夜などのすぐ後の測った値（बिहान 97 थियो を
 *   「午前97時」-> बिहान नाप्दा 97）、1 けたずつ言う番号（एक एक नौमा を「一人ずつ」-> 119मा、कोठा दुई शून्य तीन -> 203）
 * - 朝・昼・夜や食前・食後で言う量（直したあとに書いた 24 文（ベトナム語の 8 文を含む）で 8 -> 23 文。2026-12-24 測定）: औषधि बिहान 1, बेलुका 1 खानुहोस् を
 *   「午前1時、夕方1時に」と訳す -> बिहान एउटा, बेलुका एउटा。単位を最後にだけ言うとき（बिहान दस, बेलुका आठ युनिट を「朝10時、夜8単位」）は
 *   前の数にも付ける。एक शून्य एक（1-0-1。朝・昼・夜の数）-> बिहान एउटा, बेलुका एउटा
 * - デーヴァナーガリー数字 ०-९ -> 0-9。U+200C/U+200D は取り除く
 * 1 桁の数（एक, छ など）は単独では変換しない（छ は「〜です」とも読めるため）。同じ理由で、दुई सय छ（200 です）の छ も数に足さない。
 * 語の切れ目はデーヴァナーガリーの文字（ダンダ । ॥ は除く）と数字で判定する。例外は出さない。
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
    /** The same numbers in other forms: speech recognition and people write them so. The spellings that {@link #fold} brings together (पच्चिस, पैतीस) need no line */
    private static final String[][] FORMS = {
        {"अठारा", "18"}, {"उनाइस", "19"}, {"अठाइस", "28"}, {"उनतिस", "29"}, {"उन्तिस", "29"}, {"उन्चालिस", "39"}, {"ब्यालिस", "42"}, {"तिरचालिस", "43"}, {"चौवालिस", "44"}, {"सैतालिस", "47"},
        {"उनपचास", "49"}, {"उनन्पचास", "49"}, {"एकावन्न", "51"}, {"बावन्न", "52"}, {"चौवन्न", "54"}, {"सन्तावन्न", "57"}, {"अन्ठावन्न", "58"}, {"एकसाठी", "61"}, {"बैसट्ठी", "62"}, {"छैसट्ठी", "66"},
        {"सतसाठी", "67"}, {"छ्यासी", "86"}, {"ब्यानब्बे", "92"}, {"पञ्चानब्बे", "95"}, {"पंचानब्बे", "95"}, {"छ्यानब्बे", "96"},
        {"त्रिपन", "53"}, {"चवन्न", "54"}, {"पचपन", "55"}, {"सत्ताउन्न", "57"}, {"अट्ठाउन्न", "58"}, {"उनान्साठी", "59"}, {"बासट्ठी", "62"}, {"पैसठी", "65"}, {"उनान्सत्तरी", "69"}, {"छिहत्तर", "76"},
        {"त्रियाशी", "83"}, {"चौराशी", "84"}, {"उनन्सय", "99"}, {"तिन", "3"}, {"दुइ", "2"}, {"दूई", "2"}, {"पांच", "5"}
    };
    private static final Map<String, Integer> NUM = new HashMap<>();   // 1〜99
    private static final Set<String> WORD_11_99 = new HashSet<>();
    static {
        for (String[][] table : new String[][][]{WORDS, FORMS, SMALL})
            for (String[] e : table) {
                int v = Integer.parseInt(e[1]);
                NUM.putIfAbsent(v > 10 ? fold(e[0]) : e[0], v);
                if (v > 10) WORD_11_99.add(fold(e[0]));
            }
    }

    /** One form for the spellings of a number word: long and short i, the nasal sign, ट्ठ and ठ्ठ, न्नब्बे and नब्बे (पैंतीस, पैँतिस and पैतिस are all 35) */
    private static String fold(String t) {
        return t.replace('ी', 'ि').replace('ई', 'इ').replace("ँ", "").replace("ं", "").replace("ठ्ठ", "ट्ठ").replace("न्नब्बे", "नब्बे");
    }

    /** the value of a number word, null for any other word */
    static Integer word(String t) {
        Integer v = NUM.get(t);
        if (v != null || t.length() > 20) return v;
        String f = fold(t);
        return WORD_11_99.contains(f) ? NUM.get(f) : null;
    }
    private static final String[] SCALE_WORDS = {"करोड", "लाख", "हजार", "सय"};
    private static final long[] SCALE_VALUES = {10000000L, 100000L, 1000L, 100L};
    // सत्र is also "session/term": a number only before one of these (or a scale word)
    private static final String[] UNITS = {"मिनेट", "मिनट", "घण्टा", "घन्टा", "घंटा", "सेकेन्ड", "दिन", "हप्ता", "वर्ष", "बर्ष", "साल",
            "महिना", "जना", "वटा", "ओटा", "पटक", "रुपैयाँ", "रुपियाँ", "बजे", "किलो", "ग्राम", "लिटर", "मिलि", "मिटर", "प्रतिशत", "डिग्री", "गते"};
    // a quarter more or less of these is written out in digits (an ending may be written on: घण्टासम्म)
    private static final String[] HOURS = {"घण्टा", "घन्टा", "घंटा"};
    private static final String[] MEASURES = {"किलो", "लिटर", "मिटर", "ग्राम", "केजी", "डिग्री"};
    private static final String[] HALVES_OF = {"चक्की", "ट्याब्लेट", "ट्याबलेट", "गोली", "क्याप्सुल", "पोका", "प्याकेट", "बोतल", "गिलास", "चम्चा", "चम्मच", "थोपा", "टुक्रा", "वटा", "युनिट", "एकाइ", "मिलि", "एमएल", "सिसी", "सीसी"};
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100), LIMIT = new BigDecimal("1e15");
    private static final BigDecimal QUARTER = new BigDecimal("0.25");
    private static final String[] PRESSURE = {"रक्तचाप", "प्रेसर", "बिपी", "बीपी"};
    private static final Set<String> EVERY = new HashSet<>(Arrays.asList("दिनमा", "हप्तामा", "महिनामा", "घण्टामा", "घन्टामा", "घंटामा"));
    private static final Set<String> NOT_EVERY = new HashSet<>(Arrays.asList("हरेक", "प्रत्येक", "हर", "गत", "पछिल्लो", "बितेको", "यी", "यो", "यति", "त्यो", "जम्मा"));
    private static final Set<String> YOU_ENDING = new HashSet<>(Arrays.asList("को", "का", "की", "लाई", "ले", "सँग", "संग", "सँगै", "संगै", "बाट", "मा", "हरू", "हरु", "हरूको", "हरुको", "हरूलाई", "हरुलाई", "हरूले", "हरुले"));
    //magi.435: answer words after a lone हजुर (हजुर ठिक छ, हजुर बुझें): an answer, not "you"
    private static final Set<String> ANSWER = new HashSet<>(Arrays.asList("ठिक", "ठीक", "बुझें", "बुझेँ", "हुन्छ", "हो", "अँ", "हजुर", "धन्यवाद", "नमस्ते", "नमस्कार"));
    private static final Set<String> FIRST_PERSON = new HashSet<>(Arrays.asList("म", "हामी", "मैले", "हामीले", "मलाई", "हामीलाई", "मेरो", "हाम्रो"));   // हुन्छ हजुर म आउँछु: a call, not "you"
    private static final Set<String> MEDICINE = new HashSet<>(Arrays.asList("औषधि", "औषधी", "दबाइ", "दबाई", "ओखती", "गोली"));
    private static final Set<String> POINT = new HashSet<>(Arrays.asList("दशमलव", "पोइन्ट", "प्वाइन्ट", "पोइण्ट"));
    // several hundred, about a hundred: not one hundred and ...
    private static final Set<String> MANY = new HashSet<>(Arrays.asList("केही", "कयौं", "कैयौं", "कैयन", "थुप्रै", "हरेक", "प्रति", "प्रत्येक", "करिब", "झन्डै", "आधा"));
    /** 2 हजार 11मा, 2 हजार 5 सयको: an ending written on the last word of a number with scale words; a hair space keeps it apart while the number is read */
    private static final Pattern ENDING_ON = Patterns.of("((?:सय|हजार|लाख|करोड)\\s+[0-9]{1,3})(?=[\\u0900-\\u0963\\u0970-\\u097F])"
            + "|((?:हजार|लाख|करोड)\\s+[0-9\\u0900-\\u0963\\u0970-\\u097F]+\\s+(?:सय|हजार|लाख))(?=(?:को|का|की|ले|लाई|मा|बाट|देखि|सम्म|भन्दा|भित्र|वटा|जना|जति)(?![\\u0900-\\u0963\\u0970-\\u097F]))");
    private static final String HAIR = "\u200A";
    /** What is written on a number word: पच्चिसदेखि, बिसभन्दा, दुई हजार पाँचमा. Any other rest makes another word (चालिसा, बाह्रमासे, असिना) */
    private static final String[] ENDINGS = {"को", "का", "की", "ले", "लाई", "मा", "बाट", "देखि", "सम्म", "भन्दा", "भित्र", "पछि", "अघि", "मध्ये", "तिर", "जति", "मै"};
    /** छ is also "is": छ किलोमिटर was read as 1 km, छ तलामा as "on the floor below". Not of days (औषधि छ दिनमा तीन पटक खाने), nor of a temperature (ज्वरो छ डिग्री कति: "how many degrees"), nor of what can be there by itself (भात छ चम्चा छैन) */
    private static final String[] SIX_OF = {"किलो", "केजी", "ग्राम", "मिलि", "सेन्टि", "मिटर", "लिटर", "एमएल", "एमजी", "प्रतिशत", "युनिट", "तला", "फिट", "इन्च"};
    private static final Set<String> NOW = new HashSet<>(Arrays.asList("अहिले", "अब", "ल", "लौ", "ए"));
    private static final Set<String> BEFORE = new HashSet<>(Arrays.asList("अगाडि", "अगाडी", "अघि", "पहिले", "पहिला", "पछि", "ढिलो", "ढिला"));
    private static final Set<String> MORE = new HashSet<>(Arrays.asList("बढी", "बढि", "कम", "माथि", "तल", "धेरै", "ज्यादा", "घटी"));
    private static final Set<String> TIME_ENDING = new HashSet<>(Arrays.asList("मा", "सम्म", "देखि", "तिर", "पछि", "अघि", "बाट", "सम्ममा", "देखिनै", "पछिको"));
    private static final Set<String> ORDINAL = new HashSet<>(Arrays.asList("ौँ", "ौं", "औँ", "औं"));
    private static final Set<String> AFTER_ENDING = new HashSet<>(Arrays.asList("", "को", "का", "की", "मा", "बाट", "नै", "पनि"));

    /** The ne->ja hook of both engines: normalised unless -Djane.neNumbers=false, the raw text on any failure. */
    public static String forNeJa(String t) {
        if (t == null || !Boolean.parseBoolean(System.getProperty("jane.neNumbers", "true"))) return t;
        return NeEnglishNumbers.units(normalize(NeNumberPairs.write(NeEnglishNumbers.toDigits(t))));
    }

    /** Never throws: on any failure the text comes back as it was. */
    public static String normalize(String text) { return MagiText.pick("nenum", () -> normalizeJava(text), text); }

    private static String normalizeJava(String text) {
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
        Integer v = word(t);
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
        if (t.equals("साढे") || t.equals("साढ़े") || t.equals("साडे")) return 2;
        if (t.equals("पौने")) return -1;
        return 0;
    }

    /**
     * {@code n} and {@code q} quarters (1, 2 or -1) of {@code unit}: सवा दुई घण्टा -> 2 घण्टा 15 मिनेट, पौने एक घण्टाको -> 45 मिनेटको,
     * सवा दुई किलो -> 2.25 किलो. A half only of a measure (साढे सैंतीस डिग्री was read as 35.5 -> 37.5 डिग्री) and of {@link #HALVES_OF}
     * (साढे तीन चक्की, read as 35 and as 5.5 tablets, -> 3.5 चक्की; not डेढ चक्की): the model reads साढे तीन घण्टा as it is.
     * Null for any other unit or number.
     */
    private static String quarter(BigDecimal n, int q, String unit) {
        String hs = whole(n);
        if (unit == null || hs == null || hs.length() > 3 || n.signum() <= 0) return null;
        if (q == 2 && !hs.equals("1")) for (String u : HALVES_OF) if (unit.startsWith(u)) return hs + ".5 " + unit;
        for (String h : HOURS)
            if (unit.startsWith(h)) {
                if (q == 2) return null;
                int m = Integer.parseInt(hs) * 60 + q * 15;
                return (m >= 60 ? m / 60 + " " + h + " " : "") + m % 60 + " मिनेट" + unit.substring(h.length());
            }
        for (String u : MEASURES) if (unit.startsWith(u)) return n.add(QUARTER.multiply(BigDecimal.valueOf(q))).stripTrailingZeros().toPlainString() + " " + unit;
        return null;
    }

    /**
     * A half or a quarter whose unit is not said. साढे with 35 to 42 is a temperature: साढे सैंतीसभन्दा माथि was read as "above 35/150" -> 37.5भन्दा.
     * Up to twelve with an ending of time it is the clock: साढे आठमा was read as 5:30 -> 8:30मा; but सुगर साढे सातमा झर्यो is a value ({@link #valued}). साढे बाह्र किलो (18キロ) -> 12.5 किलो.
     * साढे तीनभन्दा बढी (read as "more than a third") is a value, साढे तीनभन्दा अगाडि the clock. Null for anything else (साढे तीन जना, साढे चालीस वर्ष).
     */
    private static String unsaid(String n, int q, String after, boolean value) {
        int h = n != null && n.length() <= 2 ? Integer.parseInt(n) : 0;
        if (h < 1) return null;
        if (value) return q == 1 ? h + ".25" : q == 2 ? h + ".5" : h - 1 + ".75";
        if (q == 2 && h > 10 && after != null) for (String u : new String[]{"किलो", "केजी", "लिटर", "मिटर", "ग्राम", "मिलि", "सेन्टि", "प्रतिशत"}) if (after.startsWith(u)) return h + ".5";
        if (q == 2 && h >= 35 && h <= 42 && !unitOrScale(after)) return h + ".5";
        if (h > 12 || after == null || !(TIME_ENDING.contains(after) || after.startsWith("बज्"))) return null;
        return q == 1 ? h + ":15" : q == 2 ? h + ":30" : (h == 1 ? 12 : h - 1) + ":45";
    }

    /** डेढदेखि दुई वर्ष: from one and a half to two years, no clock; साढे सातदेखि आठ बजेसम्म is one */
    private static boolean range(String[] tok, boolean[] joined, int k) {
        if (!at(tok, joined, k).equals("देखि")) return false;
        int to = k + 1;
        if (fractionQuarters(at(tok, joined, to)) != 0) to++;
        String unit = at(tok, joined, to + 1);
        return (number(at(tok, joined, to)) != null || halfWord(at(tok, joined, to)) != null) && unitOrScale(unit) && !unit.startsWith("बजे");
    }

    /**
     * The half before word verb is a value, no clock: सुगर साढे सातमा झर्यो, अक्सिजन साढे दुईमा छ. Pulse, pressure and temperature are never so small
     * (ज्वरो साढे सातमा झर्यो: at 7:30), and सुगर साढे आठमा नाप्नुहोस् is the time to measure.
     */
    private static boolean valued(String[] tok, int k, int verb) {
        if (verb >= tok.length || !tok[verb].matches("(?:झर|झार|पुग|पुर|बढ|घट|ओर्ल|उक्ल|खस|अड).*|छ|छन्|थियो|भयो")) return false;
        for (int i = 0; i < k; i++) if (tok[i].matches("(?:सुगर|चिनी|तौल|वजन|हिमोग्लोबिन|अक्सिजन|दाम|भाउ|मूल्य).*")) return true;
        return false;
    }

    /** डेढ 1.5, अढाई 2.5 */
    private static BigDecimal halfWord(String t) {
        if (t.equals("डेढ")) return new BigDecimal("1.5");
        if (t.equals("अढाई") || t.equals("अढाइ") || t.equals("ढाई") || t.equals("ढाइ")) return new BigDecimal("2.5");
        return null;
    }

    private static boolean sixOf(String t) {
        for (String u : SIX_OF) if (t.startsWith(u)) return true;
        return false;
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

    private static boolean ending(String t) {
        for (String e : ENDINGS) if (t.startsWith(e) && AFTER_ENDING.contains(t.substring(e.length()))) return true;
        return false;
    }

    private static final List<String> DIGITS = Arrays.asList("शून्य", "एक", "दुई", "तीन", "चार", "पाँच", "छ", "सात", "आठ", "नौ");
    private static final String A_DIGIT = "(?:शून्य|जिरो|एक|दुई|तीन|चार|पाँच|छ|सात|आठ|नौ|[0-9])";
    private static final Pattern ONE_BY_ONE = Patterns.of("(?<![\\u0900-\\u097F0-9.,:/-])" + A_DIGIT + "(?:\\s+" + A_DIGIT + "){2,10}(?=(?:को|मा|लाई|बाट|ले|मै)?(?![\\u0900-\\u0963\\u0970-\\u097F0-9.:/-]))");

    /** what makes digits said one by one a number: the word in front (कोठा, नम्बर) or behind (119मा फोन, 203को बिरामी) */
    private static final Pattern CALLED = Patterns.of("(?:कोठा|रुम|नम्बर|फोन|बेड|वार्ड)\\s+$"), CALLS = Patterns.of("^(?:मा|को|बाट|लाई)?\\s*(?:फोन|कल|डायल|नम्बर|कोठा|बिरामी|घण्टी|बेल)");

    /**
     * एक एक नौमा फोन गर्नुहोस् -> 119मा, कोठा दुई शून्य तीन -> 203: digits said one by one were read as "one person each", "the room of 2 and 0 and 3".
     * Only of a room or a call: औषधि एक शून्य एक is a dose (one in the morning, none at noon, one in the evening), एक दुई तीन and तीन दुई एक count.
     */
    private static String oneByOne(String s) {
        java.util.regex.Matcher m = ONE_BY_ONE.matcher(s);
        StringBuilder b = new StringBuilder();
        int from = 0;
        while (m.find()) {
            String[] w = m.group().split("\\s+");
            StringBuilder d = new StringBuilder();
            for (String t : w) d.append(isDigit(t.charAt(0)) ? t : t.equals("जिरो") ? "0" : String.valueOf(DIGITS.indexOf(t)));
            int end = m.end();
            if (w[w.length - 1].equals("छ") && (end == s.length() || !s.substring(end).matches("(?s)(?:को|मा|लाई|बाट|ले).*"))) {   // the last छ is "is"
                d.setLength(d.length() - 1);
                end = m.start() + m.group().lastIndexOf("छ");
                while (end > m.start() && Character.isWhitespace(s.charAt(end - 1))) end--;
            }
            boolean up = true, down = true;
            for (int i = 1; i < d.length(); i++) {
                up &= d.charAt(i) == d.charAt(i - 1) + 1;
                down &= d.charAt(i) == d.charAt(i - 1) - 1;
            }
            String after = s.substring(end).trim();
            boolean number = d.toString().equals("119") || !up && !down && (CALLED.matcher(s.substring(0, m.start())).find() || CALLS.matcher(after).find());
            if (d.length() < 3 || !number || unitOrScale(after.isEmpty() ? null : after)) continue;
            b.append(s, from, m.start()).append(d);
            from = end;
        }
        return b.append(s, from, s.length()).toString();
    }

    /**
     * A number word with something written on it, set apart with a hair space so that it can be read: पच्चिसदेखि -> 25देखि, सत्रजना -> 17 जना,
     * दुई हजार पाँचमा -> दुई हजार 5मा (big() makes 2005मा of it), साढे सैंतीसभन्दा, अढाई सयभन्दा.
     */
    private static String apart(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        String before = "", first = "";   // the word in front of this one and the one in front of that; "" when more than white space stands between
        int n = s.length();
        for (int i = 0; i < n; ) {
            char c = s.charAt(i);
            if (!wordChar(c)) {
                if (!Character.isWhitespace(c)) before = "";
                b.append(c);
                i++;
                continue;
            }
            int j = i;
            while (j < n && wordChar(s.charAt(j))) j++;
            String t = s.substring(i, j);
            b.append(apart(t, before, first, s.substring(j, Math.min(n, j + 12))));
            first = before;
            before = t;
            i = j;
        }
        return b.toString();
    }

    /** बिसको असर: the effect of a poison, असिको धार: the edge of a sword; no 20 and no 80 */
    private static final Pattern OTHER_WORD = Patterns.of("^(?:बिसको (?:असर|प्रभाव|औषध|लक्षण|कारण|मात्रा|सेवन)|असिको (?:धार|म्यान)|बिसले(?![\\u0900-\\u097F]))");

    private static String apart(String t, String before, String first, String after) {
        if (word(t) != null || scale(t) > 0 || OTHER_WORD.matcher(t + after).find()) return t;
        boolean decade = after.startsWith(" दशक");
        boolean fraction = fractionQuarters(before) != 0 || halfWord(before) != null, scaled = scale(before) > 0 && (number(first) != null || halfWord(first) != null) || attachedNumber(before) != null, point = POINT.contains(before);
        for (int h = t.length() - 2; h > 0; h--) {
            String head = t.substring(0, h), rest = t.substring(h);
            boolean unit = unitOrScale(rest) && scale(rest) == 0 || rest.startsWith("चोटि"), ending = ending(rest);
            Integer v = point ? afterPoint(head) : word(head);
            // a half in front (अढाई सयभन्दा was read as 2500), or 25 सयको (25セント): दुई सयमा, 45 हजारको are read right
            if (scale(head) > 0 && (unit || ending) && (fraction || fractionQuarters(first) != 0 && number(before) != null || head.equals("सय") && number(before) != null && (word(before) == null || word(before) > 10)))
                return head + (unit ? " " : HAIR) + rest;
            if (halfWord(head) != null && ending) return head + HAIR + rest;
            if (v == null) continue;
            if (ORDINAL.contains(rest))   // सत्रौँ was read as the 70th, एक सय पाँचौँ as 150. बीसौँ and पचासौँ are also "scores of"
                return !fraction && (scaled || v > 10 && v != 20 && v != 50) ? v + HAIR + "औँ" : t;
            if (!unit && !ending) continue;
            if (fraction || point) return head + (unit ? " " : HAIR) + rest;   // सैँतीस दशमलव पाँचभन्दा was read as "37 degrees 500"
            // पाँचजना, दुईलाई are read right. सत्रमा: in the session; असीमा: a name; सत्तरीको दशक: the seventies
            if (!scaled && (v < 11 || !unit && (head.equals("सत्र") || decade && rest.equals("को") || head.startsWith("अस") && !head.startsWith("अस्") && (rest.equals("मा") || rest.equals("ले"))))) return t;
            return v + (unit ? " " : HAIR) + rest;
        }
        return t;
    }

    /** what is said after दशमलव: a number of one or two figures, शून्य too */
    private static Integer afterPoint(String t) {
        return t.equals("शून्य") || t.equals("जिरो") ? Integer.valueOf(0) : t.length() <= 2 && allDigits(t, 0, t.length()) ? Integer.valueOf(t) : word(t);
    }

    private static final String TIME_OF_DAY = "(?<![\\u0900-\\u097F])(बिहान|दिउँसो|दिउसो|बेलुका|साँझ|राति|अहिले|खाना\\s+(?:अघि|अगाडि|पछि|पछाडि|खाएपछि)|सुत्नुअघि|सुत्ने\\s+बेला(?:मा)?)\\s+", WORD_END = "(?![\\u0900-\\u0963\\u0970-\\u097F0-9.:/-])";
    private static final String TAKEN = "(?:चक्की|गोली|ट्याब्लेट|क्याप्सुल|चम्चा|पुरिया|पोका|थोपा|युनिट|एमएल|एमजी|मिलिलिटर|मिलिग्राम|जना|मान्छे|बिरामी|पटक|चोटि|कप|गिलास|बजे|मिनेट|घण्टा|घन्टा|किलो|लिटर|ग्राम|प्रतिशत|डिग्री|वटा|ओटा)";
    private static final Pattern AMOUNT = Patterns.of(TIME_OF_DAY + "([0-9]+(?:\\.[0-9]+)?|[\\u0900-\\u0963\\u0970-\\u097F]+?)(?:\\s*(" + TAKEN + "))?" + WORD_END);
    private static final Pattern AND = Patterns.of("\\s*(?:[,;]|र|अनि)?\\s*"), MEDICINE_WORD = Patterns.of("औषधि|औषधी|दबाइ|दबाई|ओखती|चक्की|गोली|ट्याब्लेट|क्याप्सुल");
    private static final Pattern TAKE = Patterns.of("^\\s*(?:मात्र\\s+|गरेर\\s+|गरी\\s+)?(?:खान|खाने|खाउ|खुवा|लिन|लिने|लिउ|दिनु|दिने)");
    private static final String PART = "(शून्य|जिरो|एक|दुई|दुइ|तीन|तिन|आधा|[0-3])", GAP = "(?:\\s*-\\s*|\\s+)";
    private static final Pattern DOSE = Patterns.of("(?<![\\u0900-\\u097F0-9.,:/-])" + PART + GAP + PART + GAP + PART + "(?:\\s*(चक्की|गोली|ट्याब्लेट|क्याप्सुल|चम्चा))?" + WORD_END + "(?!\\s*(?:नम्बर|कोठा|पटक|जना|वटा|दिन|बजे))");

    private static final Pattern CLOCK = Patterns.of("बजे|मिनेट|घण्टा|घन्टा"), DOSE_UNIT = Patterns.of("चक्की|गोली|ट्याब्लेट|क्याप्सुल|चम्चा|पुरिया|पोका|थोपा|युनिट|एमएल|एमजी|मिलिलिटर|मिलिग्राम");

    /** एउटा, दुईवटा, आधा: how many; "" for none. एक alone was read as one o'clock, one day, one time */
    private static String pieces(String t) {
        Integer v = t.length() == 1 && isDigit(t.charAt(0)) ? Integer.valueOf(t) : word(t);
        return t.equals("आधा") ? t : v == null || v < 1 || v > 4 ? "" : v == 1 ? "एउटा" : new String[]{"दुई", "तीन", "चार"}[v - 2] + "वटा";
    }

    /**
     * Amounts told by the time of the day. यो औषधि बिहान 1, बेलुका 1 खानुहोस् was read as "take it at one in the morning and at one in the evening" -> बिहान एउटा, बेलुका एउटा.
     * When only the last has its unit, the others get it: बिहान 1, बेलुका 2 चक्की; इन्सुलिन बिहान दस, बेलुका आठ युनिट; बिहान 40, बेलुका 50 जना थिए.
     * औषधि एक शून्य एक (one in the morning, none at noon, one in the evening) was read as "one each".
     */
    private static String amounts(String s) {
        java.util.regex.Matcher m = DOSE.matcher(s);
        if (m.find() && (m.group().contains("-") || m.group().matches(".*(?:शून्य|जिरो|0).*")) && !CALLED.matcher(s.substring(0, m.start())).find()
                && (MEDICINE_WORD.matcher(s).find() || TAKE.matcher(s.substring(m.end())).find())) {
            StringBuilder b = new StringBuilder();
            for (int i = 1; i <= 3; i++) {
                String many = m.group(4) == null || pieces(m.group(i)).isEmpty() ? pieces(m.group(i)) : m.group(i) + " " + m.group(4);
                if (!many.isEmpty()) b.append(b.length() > 0 ? ", " : "").append(new String[]{"बिहान", "दिउँसो", "बेलुका"}[i - 1]).append(' ').append(many);
            }
            if (b.length() > 0) s = s.substring(0, m.start()) + b + s.substring(m.end());
        }
        StringBuilder out = new StringBuilder();
        int from = 0;
        m = AMOUNT.matcher(s);
        for (boolean more = m.find(); more; ) {
            List<int[]> run = new ArrayList<>();   // start and end of each number, 1 when it has its unit
            String unit = null, few = "";
            int end = m.start();
            while (more && (run.isEmpty() || AND.matcher(s.substring(end, m.start())).matches()) && number(m.group(2)) != null | m.group(2).equals("आधा")) {
                unit = m.group(3);
                run.add(new int[]{m.start(2), m.end(2), unit == null ? 0 : 1});
                few += unit == null && !pieces(m.group(2)).isEmpty() ? "" : "-";
                end = m.end();
                more = m.find();
            }
            if (run.isEmpty()) { more = m.find(); continue; }
            boolean medicine = MEDICINE_WORD.matcher(s).find(), count = few.isEmpty() && TAKE.matcher(s.substring(end)).find() && (medicine || run.size() > 1) || few.isEmpty() && medicine && run.size() > 1;
            if (unit == null ? !count : CLOCK.matcher(unit).matches() && DOSE_UNIT.matcher(s.substring(end)).find()) continue;   // इन्सुलिन बिहान दस, बेलुका आठ बजे 6 युनिट: is the ten an hour?
            for (int[] r : run) {
                if (r[2] == 1) continue;
                String t = s.substring(r[0], r[1]);
                out.append(s, from, r[0]).append(count ? pieces(t) : t + " " + unit);
                from = r[1];
            }
        }
        return out.append(s, from, s.length()).toString();
    }

    /**
     * 205मा जानुहोस् was read as "go in the year 205", राति 205मा जानुहोस् as "at 20:55": to be told to go to a number of three digits, to bring somebody there, or a person in it, is a room.
     * Not a price: ट्याक्सी 300मा जानुहुन्छ, यो 480मा लैजानुहोस्; a price often ends in 00 or 50, a room does not.
     */
    private static final Pattern ROOM = Patterns.of("(?<![0-9.,:/-]|(?:कोठा|नम्बर|रुम|वार्ड|बेड|सन्|साल|कक्षा|गेट|रुट|हल|ब्लक)\\s)(?![1-9](?:00|50))([1-9][0-9]{2})\\s*मा\\s+(?=जानु(?!हुन्[छन])|जाउ|जाऊ|हुनुहुन्छ|(?<=लाई\\s[0-9]{3}\\s?मा\\s)(?:लैजा|सार्|सर्))");
    private static final Pattern PRICE = Patterns.of("(?<![\\u0900-\\u097F])बस(?![\\u0900-\\u0963\\u0970-\\u097F])|ट्याक्सी|गाडी|अटो|रिक्सा|भाडा|टिकट|सामान|रुपैयाँ|रुपियाँ|रुपिया|येन|पैसा|दाम|भाउ|मूल्य|मोल|छुट|सस्तो|मह[ँं]गो|किन्|बेच|बिक्री");

    /** उन्नाइस बीसको फरक (nineteen or twenty: next to no difference) was read as "29 and 22 are different" */
    private static final Pattern HARDLY = Patterns.of("(?<![\\u0900-\\u097F0-9])(?:उन्नाइस|उन्नाईस|उनाइस|19)\\s*-?\\s*(?:बीस|बिस|20)\\s*(?:को|का)?\\s+(?=फरक)");

    private static String normalizeUnsafe(String text) {
        String s = ENDING_ON.matcher(apart(oneByOne(amounts(HARDLY.matcher(digits(text)).replaceAll("थोरै मात्र "))))).replaceAll("$0" + HAIR);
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
                String bare = range(tok, joined, numAt + 1) ? null : unsaid(whole(q != 0 ? v : BigDecimal.valueOf(half.intValue())), q != 0 ? q : 2, "भन्दा".equals(after) && BEFORE.contains(at(tok, joined, numAt + 2)) ? "अघि" : after, !unitOrScale(after) && valued(tok, k, numAt + 2) || "भन्दा".equals(after) && MORE.contains(at(tok, joined, numAt + 2)));
                if (bare == null && after != null && q != 2 && (after.startsWith("भयो") || after.startsWith("भइ")) && (k == 0 || !joined[k] || NOW.contains(tok[k - 1])))
                    bare = unsaid(whole(q != 0 ? v : BigDecimal.valueOf(half.intValue())), q != 0 ? q : 2, "मा", false);   // पौने नौ भयो was read as 59 years old; साढे सात भयो is read right
                if (bare != null) { repl[k] = bare; runEnd[k] = numAt; k = numAt; continue; }
                BigDecimal first = q != 0 ? v.add(BigDecimal.valueOf(q).divide(BigDecimal.valueOf(4))) : v;
                String r = big(tok, joined, numAt, first, last);
                if (r != null) { repl[k] = r; runEnd[k] = last[0]; }
                else if (q == 0 && half.intValue() == 2 && scale(after == null ? "" : after) == 0) { repl[k] = "साढे दुई"; runEnd[k] = k; }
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
            Integer v = word(tok[k]);
            if (tok[k].equals("छ") && next != null && sixOf(next)) { repl[k] = "6"; runEnd[k] = k; }
            if (v == null || v < 11 || (tok[k].equals("सत्र") && !unitOrScale(next))) continue;
            repl[k] = String.valueOf(v); runEnd[k] = k;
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
                // at the head with no polite verb and no question after it, it is the answer "yes" (हजुर तातो कानै लाउँदैन: they do not
                // listen at all); as तपाईं it was read as "you" (熱いお湯が飲めません), with a comma as "yes" (12-29)
                boolean yes = tok[k].length() == 4 && (k == 0 || !joined[k] || tok[k - 1].equals("हजुर")) && !asksYou(s, spans, tok, joined, k + 1);
                repl[k] = yes ? "हजुर," : "तपाईं" + tok[k].substring(4);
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
        String t = tenThousands(out.append(s, pos, n).toString().replace(HAIR, ""));
        return reading(degree(PRICE.matcher(t).find() ? t : ROOM.matcher(t).replaceAll("$1 नम्बर कोठामा ")));
    }

    /**
     * अठार मान: 180000 yen, as those who work in Japan say it (万); read as 18, "10 grains of rice", 800, 100元 (9 of 12 made-up sentences, 2026-12-31).
     * Right after a number मान is hardly anything else; alone it is honour (मान राख्नु) or a value (सुगरको मान 120). पाँच सेन: 5000 yen.
     */
    private static final String FEW = "(?:एक|दुई|तीन|चार|पाँच|छ|सात|आठ|नौ|दस|दश|[0-9]{1,4}(?:\\.[0-9]{1,2})?)", NO_LETTER = "(?![\\u0900-\\u0963\\u0970-\\u097F])";
    private static final Pattern TEN_THOUSANDS = Patterns.of("(?<![\\u0900-\\u097F0-9.,:/-])(?:(" + FEW + ")(\\s*[-–]\\s*|\\s+देखि\\s+|\\s+))?(?:(?:(सवा|साढे|साडे|पौने)\\s+(?=[\\u0900-\\u0963\\u0970-\\u097F0-9.]))?(" + FEW + "|(?<=(?:सवा|साढे|साडे|पौने)\\s)[\\u0900-\\u0963\\u0970-\\u097F]{2,12})|(डेढ))\\s*मान"
            + "(?:\\s+(?:([1-9]000)|(" + FEW + ")\\s+सेन)" + NO_LETTER + ")?(?:\\s+येन)?(?=(?:को|का|की|ले|लाई|मा|भन्दा|सम्म|देखि|जति|पनि|नै|बाट|चाहिँ)?" + NO_LETTER + ")(?!\\s+(?:बहादुर|सिंह|कुमार|प्रसाद|माया|सम्मान|राख))");
    private static final Pattern THOUSANDS = Patterns.of("(?<![\\u0900-\\u097F0-9.,:/-])(" + FEW + ")\\s*सेन(?:\\s+येन)?(?=(?:को|का|की|ले|लाई|मा|भन्दा|सम्म|देखि|जति|पनि|नै|बाट|चाहिँ)?" + NO_LETTER + ")");
    /** सुगर 120 मान, रक्तचाप एक सय बीस मान: a reading, not 1200000 yen; a price is told by what is said of money */
    private static final Pattern MEASURED_VALUE = Patterns.of("सुगर|चिनी|ग्लुकोज|रक्तचाप|प्रेसर|बिपी|बीपी|अक्सिजन|स्याचुरेसन|हिमोग्लोबिन|युरिक|क्यालोरी|सोडियम|पोटासियम|क्याल्सियम|भिटामिन|पल्स|नाडी|ज्वरो|तापक्रम|तापमान|कोलेस्ट्रोल|क्रिएटिनिन|जाँच|परीक्षण|रिपोर्ट");
    /** what makes it a price must stand beside the number: सुगर 120 मान छ, औषधि दिनुहोस् was 1200000 yen for the medicine in the same text */
    private static final Pattern PRICE_BEFORE = Patterns.of("(?:मेसिन|खर्च|शुल्क|भाडा|तलब|दाम|मूल्य|पैसा)[^।.!?,]*$");
    private static final Pattern PRICE_AFTER = Patterns.of("^(?:को|का|की|ले|मा|भन्दा|सम्म|देखि|जति|पनि|नै|बाट|चाहिँ)?\\s*(?:(?:बढी|कम|जति|मात्र|मात्रै)\\s+)?(?:येन|पर्छ|पर्यो|पर्ने|लाग्|तिर्|तिरे|तिरिन|खर्च|शुल्क|भाडा|पैसा|किन्|किने)");

    private static String tenThousands(String t) {
        if (t.contains("मान")) {
            boolean measured = MEASURED_VALUE.matcher(t).find();
            java.util.regex.Matcher m = TEN_THOUSANDS.matcher(t);
            StringBuilder b = new StringBuilder();
            int from = 0;
            while (m.find()) {
                if (measured && !m.group().endsWith("येन") && !m.group().contains("सेन") && !PRICE_BEFORE.matcher(t.substring(0, m.start())).find() && !PRICE_AFTER.matcher(t.substring(m.end())).find()) continue;
                if (m.group(5) == null && number(m.group(4)) == null) continue;   // not a number word after साढे
                BigDecimal more = m.group(6) != null ? new BigDecimal(m.group(6)) : m.group(7) != null ? number(m.group(7)).multiply(BigDecimal.valueOf(1000)) : BigDecimal.ZERO;
                BigDecimal much = m.group(5) != null ? new BigDecimal("1.5") : number(m.group(4)).add(QUARTER.multiply(BigDecimal.valueOf(m.group(3) == null ? 0 : fractionQuarters(m.group(3)))));
                String yen = whole(much.multiply(BigDecimal.valueOf(10000)).add(more));
                if (yen == null || much.signum() <= 0) continue;
                b.append(t, from, m.start());
                if (m.group(1) != null) {   // बीस पच्चीस मान, 20-25 मान: from 200000 to 250000; any other number in front stays
                    BigDecimal least = number(m.group(1));
                    boolean range = least.signum() > 0 && least.compareTo(much) < 0 && (!m.group(2).trim().isEmpty() || much.compareTo(least.multiply(BigDecimal.valueOf(2))) <= 0);
                    b.append(range ? whole(least.multiply(BigDecimal.valueOf(10000))) + " देखि " : m.group(1) + m.group(2));
                }
                b.append(yen).append(" येन");
                from = m.end();
            }
            t = b.append(t, from, t.length()).toString();
        }
        if (!t.contains("सेन")) return t;
        java.util.regex.Matcher m = THOUSANDS.matcher(t);
        StringBuilder b = new StringBuilder();
        int from = 0;
        while (m.find()) {
            String yen = whole(number(m.group(1)).multiply(BigDecimal.valueOf(1000)));
            if (yen == null) continue;
            b.append(t, from, m.start()).append(yen).append(" येन");
            from = m.end();
        }
        return b.append(t, from, t.length()).toString();
    }

    /** राति 38.5 थियो was read as 夜中の1時45分, 36.5 as 36時5分: a body temperature whose degree is not said -> 38.5 डिग्री थियो */
    private static final Pattern BODY = Patterns.of("(?<![0-9.,:/-])((?:3[5-9]|4[0-2])\\.[0-9])(?=\\s*(?:$|[।,?!;]|(?:को|मा|बाट|सम्म|देखि|भन्दा|मै|मात्र|जति|र|तर|अहिले|छ|छन्|हो)(?![\\u0900-\\u0963\\u0970-\\u097F])|थि|भए|भयो|भइ|पुग|आयो|आएको|देखा|देखि|झर|घट|बढ|नाप))");
    private static final Pattern NO_BODY = Patterns.of("तौल|वजन|किलो|केजी|सुगर|चिनी|हिमोग्लोबिन|हेमाटोक्रिट|बिएमआई|बीएमआई|प्रतिशत|%|दाम|भाउ|मूल्य|रुपैयाँ|येन|डलर|लाख|उमेर|वर्ष|बर्ष|अंक|अङ्क|नम्बर|साइज|उचाइ|लम्बाइ|मिटर|लिटर|इन्च|घण्टा|मिनेट");
    private static final Pattern NO_FEVER = Patterns.of("(?:अक्सिजन|स्याचुरेसन|पल्स|नाडी|धड्कन|प्रेसर|रक्तचाप|बिपी|बीपी|श्वास)[^।,?!;]*$"), FEVER = Patterns.of("ज्वरो|तापक्रम|तापमान");
    private static String degree(String t) {
        if (t.indexOf('.') < 0 || NO_BODY.matcher(t).find()) return t;
        java.util.regex.Matcher m = BODY.matcher(t);
        StringBuilder b = new StringBuilder();
        int from = 0;
        while (m.find()) {
            java.util.regex.Matcher other = NO_FEVER.matcher(t.substring(0, m.start()));
            if (other.find() && !FEVER.matcher(other.group()).find()) continue;   // अक्सिजन 40.5 छ
            b.append(t, from, m.end()).append(" डिग्री");
            from = m.end();
        }
        return b.append(t, from, t.length()).toString();
    }

    /**
     * बिहान 97 थियो was read as 午前97時, राति 150 थियो as 夜中の1時50分: a reading that cannot be an hour, right after a time of the day.
     * नाप्दा (when measured) keeps it a number. With its noun it is read right (पल्स राति 98 थियो), but not when two readings are told.
     */
    private static final String VALUE_VERB = "(?:पुग|झर|घट|बढ|ओर्ल|उक्ल|(?:छ|थियो|भयो|भएको)(?![\\u0900-\\u0963\\u0970-\\u097F]))";
    private static final String A_READING = "(\\s+)(?=(?:(?:2[5-9]|[3-9][0-9]|[1-9][0-9]{2})(?:/[0-9]{2,3})?|[0-9]{1,2}\\.[0-9])(?![0-9./:%])\\s*(?:$|[।,?!;]|भन्दा(?![\\u0900-\\u0963\\u0970-\\u097F])|(?:(?:मा|सम्म|मात्र|जति)\\s*)?" + VALUE_VERB + "|भए(?![\\u0900-\\u0963\\u0970-\\u097F])|आयो|आएको|देखा|देखि[यएन]|निस्क))";
    private static final Pattern READING = Patterns.of("(?<![\\u0900-\\u097F])(बिहान|राति|बेलुका|साँझ|दिउँसो)" + A_READING), READING_NOW = Patterns.of("(?<![\\u0900-\\u097F])(अहिले)" + A_READING);
    private static final Pattern READ_THING = Patterns.of("पल्स|नाडी|प्रेसर|रक्तचाप|बिपी|बीपी|सुगर|चिनी|अक्सिजन|स्याचुरेसन|ज्वरो|तापक्रम|तापमान|तौल|वजन|पिसाब|नाप्");
    /** बिहान 40, बेलुका 50 मान्छे थिए: one of them is counted, so all are */
    private static final Pattern COUNTED = Patterns.of("(?<![\\u0900-\\u097F])(?:बिहान|राति|बेलुका|साँझ|दिउँसो)\\s+[0-9]+\\s+(?!(?:मा|सम्म|भन्दा|मात्र|जति|र|अनि|तर|छ|थियो|भयो|भएको|भए|पनि|नै)(?![\\u0900-\\u0963\\u0970-\\u097F])|पुग|झर|घट|बढ|ओर्ल|उक्ल|आयो|आएको|देखा|देखि[यएन]|निस्क|डिग्री)[\\u0900-\\u0963\\u0970-\\u097F]");
    private static String reading(String t) {
        java.util.regex.Matcher m = READING.matcher(t);
        if (!m.find() || COUNTED.matcher(t).find()) return t;
        boolean named = READ_THING.matcher(t.substring(0, m.start())).find(), now = READING_NOW.matcher(t).find();
        if (named && !now && !m.find()) return t;
        t = m.replaceAll("$1 नाप्दा$2");
        return now ? READING_NOW.matcher(t).replaceAll("$1 नाप्दा$2") : t;
    }

    /** word k when only white space stands between it and word k-1, "" otherwise */
    private static final Pattern POLITE = Patterns.of("नु(?:हुन|हुँद|हुने|भय|भए|होस|होल|स्$)"), POLITE_NEXT = Patterns.of("^(?:हुन|हुँद|हुने|भय|भए|होस|होल)");
    private static final Set<String> ASKING = new HashSet<>(Arrays.asList("के", "कहाँ", "कता", "कति", "कसरी", "किन", "कहिले", "कुन", "को", "कसको", "कसलाई", "कस्तो"));

    /** a polite verb (…नुहुन्छ, …नुभयो, सम्झिनु भयो) or a question among the words from k to the end of the sentence */
    private static boolean asksYou(String s, List<int[]> spans, String[] tok, boolean[] joined, int k) {
        int j = k;
        for (; j < tok.length && joined[j]; j++) {
            if (POLITE.matcher(tok[j]).find() || ASKING.contains(tok[j])) return true;
            if (tok[j].endsWith("नु") && j + 1 < tok.length && joined[j + 1] && POLITE_NEXT.matcher(tok[j + 1]).find()) return true;
        }
        return j > k && s.substring(spans.get(j - 1)[1]).trim().startsWith("?");
    }

    private static String at(String[] tok, boolean[] joined, int k) { return k > 0 && k < tok.length && joined[k] ? tok[k] : ""; }

    /** सय 18, सय अठार: one hundred and eighteen with एक left out (speech recognition writes what is said), its last word in end[0]; -1 when it is something else (सय 2 सय: one or two hundred) */
    private static int loneHundred(String[] tok, boolean[] joined, int k, int[] end) {
        if (k >= tok.length || !tok[k].equals("सय") || scale(at(tok, joined, k + 2)) > 0) return -1;
        String t = at(tok, joined, k + 1), after = at(tok, joined, k + 2);
        Integer n = t.matches("[0-9]{1,2}") ? Integer.valueOf(t) : word(t);
        if (n == null || counted(tok, joined, k)) return -1;
        // in words (सय अठार): not एक ("a"), nor छ ("is": सुगर सय छ), nor one of two small numbers (सय दुई तीन)
        if (!isDigit(t.charAt(0)) && (n < 2 || n > 99 || t.equals("छ") || n < 10 && !after.equals("छ") && number(after) != null)) return -1;
        end[0] = k + 1;
        return 100 + n;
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

    /** डेढ सय 150, सवा सय 125, पौने दुई सय 175: said of blood pressure (डेढ सय बाइ एक सय), its last word in end[0]; -1 when it is something else */
    private static int quarterHundred(String[] tok, boolean[] joined, int k, int[] end) {
        BigDecimal v = halfWord(tok[k]), n = number(at(tok, joined, k + 1));
        int q = fractionQuarters(tok[k]), hundreds = v != null || n == null ? k + 1 : k + 2;
        if (v == null) v = q == 0 || n == null && q != 1 ? null : (n == null ? BigDecimal.ONE : n).add(QUARTER.multiply(BigDecimal.valueOf(q)));
        if (v == null || !at(tok, joined, hundreds).equals("सय")) return -1;
        end[0] = hundreds;
        return v.multiply(HUNDRED).intValue();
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
        int a = small(tok, joined, k, end);
        if (a < 0 && pressure) a = quarterHundred(tok, joined, k, end);
        int e = end[0];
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
            Integer f = afterPoint(u2);
            if (f == null) return -1;
            repl[k] = a + "." + f;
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
            if (low < 0 && by && u2.equals("सय")) { low = 100; end[0] = e + 2; }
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
                int q = fractionQuarters(t);
                if (k > at && cur.signum() == 0 && !lastNum && (q != 0 || halfWord(t) != null)) {   // एक हजार डेढ सय = 1150, दुई हजार सवा तीन सय = 2325
                    boolean alone = q == 0 || scale(at(tok, joined, k + 1)) > 0;
                    v = q == 0 ? halfWord(t) : alone ? (q == 1 ? BigDecimal.ONE : null) : number(at(tok, joined, k + 1));
                    if (v == null || scale(at(tok, joined, alone ? k + 1 : k + 2)) == 0) break;
                    v = v.add(QUARTER.multiply(BigDecimal.valueOf(q)));
                    if (!alone) k++;
                }
                if (v == null) {
                    v = attachedNumber(t);
                    if (v == null) break;
                    attached = attachedScale(t);
                }
                if (lastNum) break;   // two numbers in a row: the number ended before
                if (k > at && t.equals("छ") && !unitOrScale(at(tok, joined, k + 1)) && !sixOf(at(tok, joined, k + 1))) break;   // सुगर दुई सय छ = 200 (is), not 206; तीन सय छ एमएल = 306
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
