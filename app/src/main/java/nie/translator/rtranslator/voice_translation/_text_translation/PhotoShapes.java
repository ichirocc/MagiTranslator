package nie.translator.rtranslator.voice_translation._text_translation;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Readings whose shape gives them away, from the text alone (no Android class: tested on the desk). A time in a box of
 * an old program loses its colon ("0645", "13|15"), a measurement comes out of range ("124779 mmHg", SpO2 "9336"),
 * half-width katakana stays half-width, a "ない" loses a letter ("使わな"). Each becomes a {@link PhotoFix.Candidate} beside those of Gemini Nano: a
 * suggestion or a place to look at, never a change without a tap.
 */
final class PhotoShapes {
    private PhotoShapes() {}

    /** at most this many places, not to bury the offers of the sentence */
    static final int MAX = 6;

    /** two digits, a mark that stood for the colon or the rule between two boxes, two digits; each the whole cell */
    private static final Pattern TIME_MARK = Pattern.compile("([0-2]?[0-9])[ 　]*[|｜lI!.．・,、;；][ 　]*([0-5][0-9])");
    private static final Pattern TIME_SPACE = Pattern.compile("^([0-2][0-9])[ 　]+([0-5][0-9])$");
    private static final Pattern TIME_FOUR = Pattern.compile("^([0-2][0-9])([0-5][0-9])$");
    /**
     * The colon read as a letter, in a photo of a screen ("16F00"), with the clock icon before it read as a figure
     * ("217F45"). One figure before the F is a floor with a room ("2F10"), not an hour.
     */
    private static final Pattern TIME_LETTER = Pattern.compile("^[0-9]?([0-2][0-9])[ 　]*[FfＦｆ][ 　]*([0-9]{2})$");
    /** a page of rooms: "12F10" on it is the tenth room of the twelfth floor */
    private static final Pattern ROOMS = Pattern.compile("部屋|居室|病室|号室|[0-9０-９]階|(?<![0-9A-Za-z])[1-9][FfＦｆ][0-9]{2}(?![0-9])");
    /** 164.836円: the comma of thousands read as a point; yen have no thousandths (0.500円 is left alone) */
    private static final Pattern YEN = Pattern.compile("(?<![0-9.,])[1-9][0-9]{0,2}(?:[.,][0-9]{3})+(?=[ 　]*円)");
    private static final Pattern TIME = Pattern.compile("(?<![0-9])[0-2]?[0-9][:：][0-5][0-9](?![0-9])");
    /** a label, a few characters, then what was read as its value */
    private static final Pattern TEMPERATURE = Pattern.compile("(体温|KT|BT)[^0-9A-Za-z\\n]{0,6}([0-9A-Za-z][0-9A-Za-z.．]{0,5})");
    private static final Pattern PRESSURE = Pattern.compile("(血圧)[^0-9\\n]{0,10}([0-9]{2,7}(?:[ 　]*[/／][ 　]*[0-9]{1,3})?)|([0-9]{2,7}(?:[ 　]*[/／][ 　]*[0-9]{1,3})?)[ 　]*mmHg");
    private static final Pattern OXYGEN = Pattern.compile("(?i)(sp[o0]2|ｓｐｏ２|SPO２)[^0-9\\n]{0,6}([0-9]{1,5})");
    private static final Pattern PULSE = Pattern.compile("(脈拍|脈|P)[^0-9A-Za-z\\n]{0,6}([0-9]{1,4})(?=[ 　]*(?:回|bpm|/分|\\n|$))");
    private static final Pattern HALF_KANA = Pattern.compile("[\\uFF66-\\uFF9F]+");

    static List<PhotoFix.Candidate> find(String text, List<PhotoFix.Candidate> offered) {
        return find(text, offered, null);
    }

    /** {@code cells}: the rows of the table the text was read from ({@link PhotoOrder#cells(List)}), or null */
    static List<PhotoFix.Candidate> find(String text, List<PhotoFix.Candidate> offered, List<List<String>> cells) {
        Set<String> numbers = numbers(cells);
        List<PhotoFix.Candidate> found = new ArrayList<>();
        //a page of times: one written right, or several cells of four digits that could each be one
        int four = 0;
        for (String cell : text.split("[\t\n]")) {
            Matcher m = TIME_FOUR.matcher(cell.trim());
            if (m.matches() && hour(m.group(1)) && !numbers.contains(m.group())) four++;
        }
        boolean hasTime = TIME.matcher(text).find() || four >= 3;
        boolean rooms = ROOMS.matcher(text).find();
        int start = 0;
        for (String line : text.split("\n", -1)) {
            times(line, start, hasTime, rooms, numbers, found);
            measures(line, start, found);
            misread(line, start, found);
            units(line, start, found);
            Matcher yen = YEN.matcher(line);
            while (yen.find())
                if (yen.group().indexOf('.') >= 0) found.add(change(line, start, yen.start(), yen.group(), yen.group().replace('.', ','), true));
            start += line.length() + 1;
        }
        String[] lines = text.split("\n", -1);
        start = 0;
        for (int i = 0; i < lines.length; i++) {
            boolean goesOn = i + 1 < lines.length && lines[i + 1].matches("[ぁ-ん].*");
            lostNot(lines[i], start, goesOn, found);
            start += lines[i].length() + 1;
        }
        //last: a column of names in half-width kana would leave no place for a wrong time or value
        start = 0;
        for (String line : text.split("\n", -1)) {
            halfKana(line, start, found);
            start += line.length() + 1;
        }
        List<PhotoFix.Candidate> kept = new ArrayList<>();
        for (PhotoFix.Candidate c : found) {
            boolean known = false;
            for (PhotoFix.Candidate o : offered) known |= c.start < o.start + Math.max(1, o.before.length()) && o.start < c.start + Math.max(1, c.before.length());
            for (PhotoFix.Candidate o : kept) known |= c.start < o.start + o.before.length() && o.start < c.start + c.before.length();
            if (!known && kept.size() < MAX) kept.add(c);
        }
        return kept;
    }

    /** the S of SpO2 read as another character, the / of 回/分 as a figure, the rule beside a time as a 1 or a bar */
    private static final Pattern SPO2 = Pattern.compile("(?<![A-Za-zＡ-Ｚａ-ｚ])[^ 　\\tA-Za-zＡ-Ｚａ-ｚ、。,.:：()（）](?=[PpＰｐ][OoＯｏ0][2２])");
    private static final Pattern PER_MINUTE = Pattern.compile("(?:脈拍?|呼吸数?)[^0-9\\n]{0,4}[0-9]{1,3}回([71lI|])分");
    private static final Pattern BAR_TIME = Pattern.compile("(?:^|\\t)[ 　]*([|｜])[ 　]*(?=[0-9][:：][0-5][0-9])");

    private static void misread(String line, int at, List<PhotoFix.Candidate> out) {
        Matcher m = SPO2.matcher(line);
        while (m.find()) out.add(change(line, at, m.start(), m.group(), "S", false));
        m = PER_MINUTE.matcher(line);
        while (m.find()) out.add(change(line, at, m.start(1), m.group(1), "/", true));
        m = BAR_TIME.matcher(line);
        while (m.find()) out.add(change(line, at, m.start(1), m.group(1), "", true));
    }

    /** ml with its l read as a figure or a mark */
    private static final Pattern ML = Pattern.compile("[0-9][ 　]*([mｍ][1I!]|rn[l1I])(?![0-9A-Za-z])");
    /** an amount that is drunk: "138し飲", "138m [飲"; metres are not drunk, so a lone m before these words is ml too */
    private static final Pattern DRUNK = Pattern.compile("[0-9][ 　]*(し|レ|[mｍ][ 　]*[\\[\\]［］|｜]|[mｍ]|mi|nl)(?=[ 　]*(?:飲[みむまんめも]|摂取|注入|排尿))");
    private static final Pattern MG = Pattern.compile("[0-9][ 　]*(mq|m9|rng|rnq)(?![0-9A-Za-z])");
    /** 05mg: its point is gone, ten times too much */
    private static final Pattern NO_POINT = Pattern.compile("(?<![0-9.,:：/／\\-])(0[1-9][0-9]?)(?=[ 　]*(?:mg|㎎|g|ml|mL|㎖|L|錠|単位)(?![A-Za-z]))");

    /** The unit of an amount misread, or its point lost: offered, never changed without a tap. */
    private static void units(String line, int at, List<PhotoFix.Candidate> out) {
        Matcher m = ML.matcher(line);
        while (m.find()) out.add(change(line, at, m.start(1), m.group(1), "ml", true));
        m = DRUNK.matcher(line);
        while (m.find()) out.add(change(line, at, m.start(1), m.group(1), "ml", true));
        m = MG.matcher(line);
        while (m.find()) out.add(change(line, at, m.start(1), m.group(1), "mg", true));
        m = NO_POINT.matcher(line);
        while (m.find()) out.add(change(line, at, m.start(1), m.group(1), "0." + m.group(1).substring(1), true));
    }

    private static final Pattern FOUR = Pattern.compile("[0-9]{4}");
    private static final Pattern WRITTEN_TIME = Pattern.compile("(?:^|.*[^0-9])[0-2]?[0-9][:：][0-5][0-9](?:[^0-9].*|$)");
    /** the name of a column of numbers that are no times: 部屋, 居室番号, 内線, ID, No. */
    private static final Pattern NUMBER_COLUMN = Pattern.compile("(?i)(?:部屋|居室|病室|号室|室|内線|コード|ID|N[oO][.．]?|№)|.{0,8}番号|.{0,8}(?:部屋|居室|病室)(?:No[.．]?|名)?");

    /**
     * Four digits of a table that are a room or another number, not a time without its colon: their column has the name
     * of such numbers, holds four digits that are no time (1265, 3001), or never has a colon where the times of another
     * column have theirs. Digits that also stand in another kind of column are left out.
     */
    private static Set<String> numbers(List<List<String>> cells) {
        Set<String> numbers = new HashSet<>(), others = new HashSet<>();
        if (cells == null) return numbers;
        int columns = 0;
        for (List<String> row : cells) columns = Math.max(columns, row.size());
        int[] written = new int[columns];   //times with their colon
        for (List<String> row : cells)
            for (int c = 0; c < row.size(); c++) if (WRITTEN_TIME.matcher(row.get(c).trim()).matches()) written[c]++;
        for (int c = 0; c < columns; c++) {
            Set<String> digits = new HashSet<>();
            int four = 0, beside = 0;
            boolean named = false, noTime = false;
            for (List<String> row : cells) {
                if (c >= row.size()) continue;
                String cell = row.get(c).trim();
                named |= NUMBER_COLUMN.matcher(cell).matches();
                if (!FOUR.matcher(cell).matches()) continue;
                digits.add(cell);
                four++;
                Matcher m = TIME_FOUR.matcher(cell);
                noTime |= !m.matches() || !hour(m.group(1));
            }
            for (int o = 0; o < columns; o++) if (o != c) beside = Math.max(beside, written[o]);
            boolean number = written[c] == 0 && (named || noTime || four >= 3 && beside >= 3);
            (number ? numbers : others).addAll(digits);
        }
        numbers.removeAll(others);
        return numbers;
    }

    /**
     * A cell of a time read without its colon: "13|15" and "13 15" become "13:15", also beside an icon read as one
     * character ("0 13 | 15 ロ"); "0645" alone is only to be looked at, when the page has other times.
     */
    private static void times(String line, int at, boolean hasTime, boolean rooms, Set<String> numbers, List<PhotoFix.Candidate> out) {
        int from = 0;
        for (String cell : line.split("\t", -1)) {
            String bare = cell.trim();
            int place = from + cell.indexOf(bare);
            from += cell.length() + 1;
            if (bare.isEmpty()) continue;
            int misread = misreadTimeEnd(bare);
            if (misread > 0) {
                String time = bare.substring(0, misread), sure = PhotoText.sureTimes(time);   //08:圓 can only be 08:00, and is translated so
                out.add(misreadTime(sure) || sure.equals(time) ? look(line, at, place, time) : change(line, at, place, time, sure, true));
                continue;
            }
            Matcher m = TIME_LETTER.matcher(bare);
            if (m.matches() && hour(m.group(1))) {
                if (rooms) {   //a room more likely than a time: at most to be looked at
                    if (hasTime) out.add(look(line, at, place, bare));
                } else if (Integer.parseInt(m.group(2)) <= 59) out.add(change(line, at, place, bare, m.group(1) + ":" + m.group(2), true));
                else out.add(look(line, at, place, bare));   //14F90: the minutes are misread too
                continue;
            }
            m = TIME_SPACE.matcher(bare);
            if (m.matches() && hour(m.group(1))) {
                out.add(change(line, at, place, bare, m.group(1) + ":" + m.group(2), true));
                continue;
            }
            m = TIME_MARK.matcher(bare);
            boolean marked = false;
            while (m.find()) {
                if (!hour(m.group(1)) || !onlyIcons(bare, m.start(), m.end()) || amount(bare, m)) continue;
                out.add(change(line, at, place + m.start(), m.group(), pad(m.group(1)) + ":" + m.group(2), true));
                marked = true;
            }
            if (marked) continue;
            m = TIME_FOUR.matcher(bare);
            if (m.matches() && hasTime && hour(m.group(1)) && !numbers.contains(bare)) out.add(look(line, at, place, bare));
        }
    }

    /** what a zero can be read as in a time of an old program's box: 10:圓, 17:0口 */
    private static final String ZERO_SHAPES = "圓園円囗口ロ回〇○◯OoQDΟ";

    /**
     * A cell that is a time with a zero misread as a character of its shape (10:圓, 17:0口): not translated (it came out
     * as "10: ball") and only to be looked at. The same test as misread_time in the Windows version (paste.rs).
     */
    static boolean misreadTime(String t) {
        String s = t.trim();
        int digits = 0, odd = 0;
        boolean colon = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isDigit(c)) digits++;
            else if (ZERO_SHAPES.indexOf(c) >= 0) odd++;
            else if (c == ':' || c == '：') colon = true;
            else if (" :：~〜～-－".indexOf(c) < 0) return false;
        }
        return digits > 0 && odd >= 1 && odd <= 2 && colon;
    }

    /** a time or a range of two at the start of a line, with words after it */
    private static final Pattern LEADING_TIME = Pattern.compile("^([^ 　\\t]+(?:[ 　]*[~〜～\\-－][ 　]*[^ 　\\t]+)?)[ 　\\t]+[^ 　\\t]");
    private static final Pattern LEADING_WORD = Pattern.compile("^([^ 　\\t]+)[ 　\\t]+[^ 　\\t]");

    /** Where the misread time that {@code t} is or starts with ("10:圓 入浴") ends; 0 without one. */
    static int misreadTimeEnd(String t) {
        if (misreadTime(t)) return t.length();
        for (Pattern p : new Pattern[]{LEADING_TIME, LEADING_WORD}) {
            Matcher m = p.matcher(t);
            if (m.find() && misreadTime(m.group(1))) return m.end(1);
        }
        return 0;
    }

    /** 0.25 mg, 0.50, 12.50 円: a point or comma right between figures is a decimal, unless the cell is 9.30 or 13.15 alone */
    private static boolean amount(String cell, Matcher m) {
        String mark = cell.substring(m.end(1), m.start(2));
        if (mark.length() != 1 || ".．・,、".indexOf(mark.charAt(0)) < 0) return false;
        return m.end() - m.start() < cell.length() || (m.group(1).length() == 1 && m.group(1).charAt(0) < '6');
    }

    /** the rest of the cell is nothing or characters standing alone (a clock or a box read as "0", "ロ", "C)") */
    private static boolean onlyIcons(String cell, int from, int to) {
        if (from > 0 && !Character.isWhitespace(cell.charAt(from - 1))) return false;
        if (to < cell.length() && !Character.isWhitespace(cell.charAt(to))) return false;
        for (String word : (cell.substring(0, from) + " " + cell.substring(to)).trim().split("[ 　]+"))
            if (word.length() > 2) return false;
        return true;
    }

    private static boolean hour(String h) {
        return Integer.parseInt(h) <= 23;
    }

    private static String pad(String h) {
        return h.length() == 1 ? "0" + h : h;
    }

    /** Values beside a label that no body has: only to be looked at, the paper tells which is right. */
    private static void measures(String line, int at, List<PhotoFix.Candidate> out) {
        Matcher m = TEMPERATURE.matcher(line);
        while (m.find()) {
            String v = m.group(2);
            if (v.matches(".*[0-9][CcＣ]")) v = v.substring(0, v.length() - 1);   //℃ read as C
            if (!inRange(v, 34, 42.5, true) && !other(line, m.start(2) + v.length(), v)) out.add(look(line, at, m.start(2), v));
        }
        m = PRESSURE.matcher(line);
        while (m.find()) {
            int g = m.group(2) != null ? 2 : 3;
            String v = m.group(g).trim();
            if (g == 2 && date(v)) {   //血圧 12/3 128/76: the day it was taken, then the value
                Matcher value = AFTER_DATE.matcher(line).region(m.end(2), line.length());
                if (value.lookingAt()) {
                    v = value.group(1);
                    if (!pressure(v)) out.add(look(line, at, value.start(1), v));
                    continue;
                }
            }
            if (!pressure(v) && !(v.length() < 4 && v.matches("[0-9]+"))) out.add(look(line, at, m.start(g), v));
        }
        m = OXYGEN.matcher(line);
        while (m.find()) if (!inRange(m.group(2), 50, 100, false) && !other(line, m.end(2), m.group(2))) out.add(look(line, at, m.start(2), m.group(2)));
        m = PULSE.matcher(line);
        while (m.find()) if (!m.group(1).equals("P") && !inRange(m.group(2), 25, 220, false)) out.add(look(line, at, m.start(2), m.group(2)));
    }

    /** not the value of the label: 1日3回, 9:00, 2L */
    private static boolean other(String line, int end, String v) {
        return v.matches("[0-9]{1,2}") && end < line.length() && "日回時月分:：/LlＬ".indexOf(line.charAt(end)) >= 0;
    }

    private static boolean inRange(String v, double low, double high, boolean point) {
        String n = Normalizer.normalize(v, Normalizer.Form.NFKC);
        if (!n.matches(point ? "[0-9]{2}(\\.[0-9])?" : "[0-9]{1,3}")) return false;
        double d = Double.parseDouble(n);
        return d >= low && d <= high;
    }

    private static final Pattern AFTER_DATE = Pattern.compile("[ 　\\t]+([0-9]{2,3}[ 　]*[/／][ 　]*[0-9]{1,3})(?![0-9])");

    /** a month and a day */
    private static boolean date(String v) {
        Matcher m = Pattern.compile("([0-9]{1,2})[/／]([0-9]{1,2})").matcher(v);
        if (!m.matches()) return false;
        int month = Integer.parseInt(m.group(1)), day = Integer.parseInt(m.group(2));
        return month >= 1 && month <= 12 && day >= 1 && day <= 31;
    }

    /** upper over lower, both in what a body has */
    private static boolean pressure(String v) {
        String[] p = Normalizer.normalize(v, Normalizer.Form.NFKC).replace(" ", "").split("/");
        if (p.length != 2 || p[0].length() > 3 || p[1].isEmpty()) return false;
        int high = Integer.parseInt(p[0]), low = Integer.parseInt(p[1]);
        return high >= 50 && high <= 260 && low >= 25 && low <= 160 && high > low;
    }

    /** at the end of a line, or of the sentence */
    private static final String END = "(?=[。.]?$)";
    private static final String KANJI = "[一-龥々]";
    /**
     * A ない, ません or ずに that lost a letter ("置かなでください", "予約がなとできません", "洗わすに食べて"): translated as
     * read, the sentence can turn into its opposite. Shapes that are no Japanese as they stand, and at the end of a line
     * those that could also be a plain command ("見な"). The same as negation.rs in the Windows version, measured there.
     */
    private static final String[][] LOST_NOT = {
            {"(?:(?<=[かがさただばまらわしせてけげべめれえじね])|(?<=" + KANJI + "))な(?=で(?:くだ|くた|下さ))", "ない"},
            {"(?:(?<=" + KANJI + "[がたばまらわれ])|(?<=[てで]い)|(?<=[なか]ら)|(?<=[見出着寝来]))な(?=こと|よう[に注気お])", "ない"},
            {"(?:(?<=" + KANJI + "[がばまらわ])|(?<=[ばは]なら)|(?<=[てで]い)|(?<=分から))な" + END, "ない"},
            {"(?:(?<=[見出着寝来])|(?<=すぎ)|(?<=" + KANJI + "[たべけせてめれえげ]))な" + END, "ない"},
            {"(?:(?<=" + KANJI + "が)|(?<=痛みが))なと(?=[きこす、で])", "ないと"},
            {"(?:(?<=" + KANJI + "[かがたばまらわ])|(?<=[てで]い))なし、(?=。?$|こと|で|よう)", "ない"},
            {"(?:(?<=" + KANJI + "わ)|(?<=つかまら))(?<![合交]わ)すに(?![はも])", "ずに"},
            {"(?<=[てで]い)な(?=" + KANJI + ")", "ない"},
            {"(?<=ませ)(?:ho|h|N|n)(?![A-Za-z])", "ん"},
            {"(?<=でき|いけ|あり|なり|要り|開き)ませ" + END, "ません"},
            {"(?<=" + KANJI + "が)なば", "なければ"},
            {"(?<=異常が|用が|必要が|問題が|痛みが|熱が|変化が|指示が|許可が)なれば", "なければ"},
            {"(?<=" + KANJI + "[かがさたばまらわ])い(?=で(?:くだ|くた|下さ))", "ない"},
    };
    private static final Pattern[] LOST_NOT_READ = new Pattern[LOST_NOT.length];
    static {
        for (int i = 0; i < LOST_NOT.length; i++) LOST_NOT_READ[i] = Pattern.compile(LOST_NOT[i][0]);
    }
    /** words that only look so: 平らなこと, 新たなこと, さかなでください, ひらがなでください */
    private static final Pattern NOT_LOST = Pattern.compile("(?:平ら|新た|柔ら|さか|らが|りが|みが|平が|振が|仮名が)な$");
    /** the word the letter is missing from, from its kanji on */
    private static final Pattern WORD_END = Pattern.compile("(?:" + KANJI + "{1,3}[ぁ-ん]{0,3}|[ぁ-ん]{1,2})$");

    /** {@code goesOn}: the next line may be the rest of the sentence, so the end of this one proves nothing */
    private static void lostNot(String line, int at, boolean goesOn, List<PhotoFix.Candidate> out) {
        for (int i = 0; i < LOST_NOT.length; i++) {
            Matcher m = LOST_NOT_READ[i].matcher(line);
            while (m.find()) {
                if (goesOn && m.end() == line.length() || NOT_LOST.matcher(line.substring(0, m.start() + 1)).find()) continue;
                Matcher word = WORD_END.matcher(line.substring(0, m.start()));
                int from = word.find() ? word.start() : m.start();
                String head = line.substring(from, m.start());
                out.add(change(line, at, from, head + m.group(), head + LOST_NOT[i][1], false));
            }
        }
    }

    /** Half-width katakana as the full-width the translation knows (ｶﾞｰｾﾞ is ガーゼ); a voiced mark may still be misread. */
    private static void halfKana(String line, int at, List<PhotoFix.Candidate> out) {
        Matcher m = HALF_KANA.matcher(line);
        while (m.find()) {
            String whole = Normalizer.normalize(m.group(), Normalizer.Form.NFKC);
            if (!whole.equals(m.group())) out.add(change(line, at, m.start(), m.group(), whole, false));
        }
    }

    private static PhotoFix.Candidate change(String line, int at, int from, String before, String after, boolean number) {
        int left = Math.max(0, from - 3), right = Math.min(line.length(), from + before.length() + 3);
        String shown = line.substring(left, right);
        return new PhotoFix.Candidate(at + from, before, after, shown, shown.substring(0, from - left) + after + shown.substring(from - left + before.length()), number, from - left);
    }

    private static PhotoFix.Candidate look(String line, int at, int from, String word) {
        return change(line, at, from, word, word, true);
    }
}
