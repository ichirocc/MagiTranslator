package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日本語 -> ネパール語・ベトナム語の直前の前処理。PLaMo が読みちがえる日・時刻・量の言い方を、同じ意味の数字の形に直す
 * （モデルが読む文だけ。画面に出る原文は変えない）。いまの本番の翻訳モデルで測った結果（自作の文、2026-12-23）:
 * - 8時10分前（7時50分のこと）を 8:10 と訳す（6 文で正解 0 文）。7時50分なら 6 文とも正解
 * - 再来週を「来週」、1日おきを「毎日」「1日2回」と訳す。2週間後・2日ごとなら正しい
 * - 明後日・一昨日などの日の言葉は、数字にせず {@link FixedTerms} のヒントで直す
 */
public final class JaNumberPhrases {
    private JaNumberPhrases() {}

    private static final String[][] WORDS = {
            {"翌々日|翌翌日", "2日後"},
            {"再来週", "2週間後"}, {"先々週|先先週", "2週間前"},
            {"再来月", "2か月後"}, {"先々月|先先月", "2か月前"},
            {"再来年", "2年後"}, {"おととし|一昨年", "2年前"},
            {"(?<![0-9０-９])[1１一]日おき", "2日ごと"}, {"隔日で|隔日に", "2日ごとに"}, {"隔日", "2日ごと"},
            {"(?<=月の?)ついたち", "1日"}, {"(?<=月の?)ふつか", "2日"}, {"(?<=月の?)みっか", "3日"}, {"(?<=月の?)よっか", "4日"}, {"(?<=月の?)むいか", "6日"},
            {"(?<=月の?)ようか(?=[にのはがでまか、。]|$)", "8日"}, {"(?<=月の?)とおか", "10日"}, {"(?<=月の?)はつか", "20日"},
    };
    private static final Pattern[] WORD_P = new Pattern[WORDS.length];
    static { for (int i = 0; i < WORDS.length; i++) WORD_P[i] = Pattern.compile(WORDS[i][0]); }

    // 8時10分前 = 7時50分, as the clock is read; 8時10分前後 is about ten past eight
    private static final Pattern BEFORE = Pattern.compile("(?<![0-9])([0-9]{1,2})時の?([0-9]{1,2})分前(?!後)");
    private static final Pattern SHARE = Pattern.compile("(?<![0-9])([0-9]{1,2})分の([0-9]{1,2})(?![0-9])");

    /** The text for the model. Never throws: on any failure the text comes back as it was. */
    public static String apply(String ja) {
        if (ja == null || ja.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.jaPhrases", "true"))) return ja;
        try {
            String t = ja;
            for (int i = 0; i < WORDS.length; i++) t = WORD_P[i].matcher(t).replaceAll(WORDS[i][1]);
            return share(before(t));
        } catch (RuntimeException e) {
            return ja;
        }
    }

    private static String before(String t) {
        Matcher m = BEFORE.matcher(t);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            int h = Integer.parseInt(m.group(1)), x = Integer.parseInt(m.group(2));
            // only the round minutes that are said this way (8時13分前 is a moment before 8:13)
            boolean clock = h >= 1 && h <= 24 && (x == 5 || x == 10 || x == 15 || x == 20);
            m.appendReplacement(b, clock ? (h == 1 ? 12 : h - 1) + "時" + (60 - x) + "分" : Matcher.quoteReplacement(m.group()));
        }
        return m.appendTail(b).toString();
    }

    /** 4分の3 -> 3/4 */
    private static String share(String t) {
        Matcher m = SHARE.matcher(t);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            int of = Integer.parseInt(m.group(1)), n = Integer.parseInt(m.group(2));
            m.appendReplacement(b, n >= 1 && n < of ? n + "/" + of : Matcher.quoteReplacement(m.group()));
        }
        return m.appendTail(b).toString();
    }
}
