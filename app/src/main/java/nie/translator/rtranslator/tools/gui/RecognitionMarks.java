package nie.translator.rtranslator.tools.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.242 (Ken 19:32, from Aqua Voice's "check names, dates and key points before sending"): the names, numbers and
 * dates/times of a recognised text, to be coloured in the bubble so a mishearing there is seen at once (田中 for 古田,
 * 15時 for 5時). Display only: the text itself (translation, TTS, copy, history) is not changed. Plain Java
 * (RecognitionMarksTest).
 */
public final class RecognitionMarks {
    private RecognitionMarks() {}

    public static final int NAME = 1, NUMBER = 2, DATE = 3;
    /** setting (on by default) */
    public static final String KEY = "markRecognition";

    /** a marked span: [start, end) and its kind */
    public static final class Mark {
        public final int start, end, kind;
        Mark(int start, int end, int kind) { this.start = start; this.end = end; this.kind = kind; }
        @Override public String toString() { return start + "-" + end + ":" + kind; }
    }

    private static final String D = "[0-9０-９]";
    private static final String K = "[〇一二三四五六七八九十百千]";
    /** dates and times: a number with 年/月/日/時/分, a weekday, the days around today, 午前/午後 */
    private static final Pattern DATE_P = Pattern.compile(
            //desk check: kanji numerals without 分 (十分 is "enough"); a weekday needs 曜 (水は, 火に, 毎日に are not)
            D + "+(?:年|月|日|時半|時|分)(?:" + D + "+(?:分|日))?"
                    + "|" + K + "+(?:年|月|日|時半|時)(?:" + K + "+(?:分|日))?"
                    + "|[月火水木金土日]曜日?"
                    + "|一昨日|明後日|今日|明日|昨日|午前|午後|今朝|今夜|来週|先週|今週");
    /** other numbers: digits (with a unit), or kanji numerals before a counter (一緒 is not a number) */
    private static final Pattern NUMBER_P = Pattern.compile(
            D + "+(?:[.:：]" + D + "+)?(?:万|億)?(?:錠|個|号室|番|度|円|回|人|歳|階|週間|割|本|枚|杯|包|袋|ml|mg|kg|cc|ミリ|キロ|%|％)?"
                    + "|" + K + "+(?:万|億)?(?:錠|個|号室|番|度|円|回|人|歳|階|週間|割|本|枚|杯|包|袋)");
    /** a katakana name before an honorific (ビクラムさん) */
    private static final Pattern KATAKANA_NAME = Pattern.compile("[\\u30A1-\\u30FAー][\\u30A1-\\u30FB・ー]*[\\u30A1-\\u30FAー](?=さん|様|さま|くん|君|ちゃん|氏|先生)");

    /** the marks, in order, not overlapping (a name first, then dates, then numbers) */
    public static List<Mark> find(String text, List<String> names) {
        List<Mark> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        boolean[] taken = new boolean[text.length()];
        if (names != null) {
            List<String> sorted = new ArrayList<>();
            for (String n : names) if (n != null && n.trim().length() >= 2) sorted.add(n.trim());
            sorted.sort((a, b) -> b.length() - a.length());   //longest first: 伊藤美咲 before 伊藤
            for (String n : sorted) {
                for (int i = text.indexOf(n); i >= 0; i = text.indexOf(n, i + n.length())) add(out, taken, i, i + n.length(), NAME);
            }
        }
        Matcher m = KATAKANA_NAME.matcher(text);
        while (m.find()) add(out, taken, m.start(), m.end(), NAME);
        m = DATE_P.matcher(text);
        while (m.find()) add(out, taken, m.start(), m.end(), DATE);
        m = NUMBER_P.matcher(text);
        while (m.find()) add(out, taken, m.start(), m.end(), NUMBER);
        out.sort((a, b) -> a.start - b.start);
        return out;
    }

    private static void add(List<Mark> out, boolean[] taken, int s, int e, int kind) {
        if (e <= s) return;
        for (int i = s; i < e; i++) if (taken[i]) return;
        for (int i = s; i < e; i++) taken[i] = true;
        out.add(new Mark(s, e, kind));
    }
}
