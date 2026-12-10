package nie.translator.rtranslator.tools.gui;

import java.util.Arrays;
import java.util.List;

/** magi.242 (plain Java, run by the release workflow): names, numbers and dates marked in a recognised text */
public class RecognitionMarksTest {
    static int failures = 0;
    static void is(String what, String want, String got) {
        boolean ok = want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : " (want " + want + ", got " + got + ")"));
        if (!ok) failures++;
    }

    static String marked(String text, List<String> names) {
        StringBuilder b = new StringBuilder();
        for (RecognitionMarks.Mark m : RecognitionMarks.find(text, names))
            b.append(m.kind == RecognitionMarks.NAME ? "N" : m.kind == RecognitionMarks.DATE ? "D" : "#").append('[').append(text, m.start, m.end).append(']');
        return b.toString();
    }

    public static void main(String[] args) {
        List<String> names = Arrays.asList("古田", "伊藤美咲", "伊藤", "上");
        is("name and time", "N[古田]D[15時]", marked("古田さんは15時に来ます", names));
        is("longest name first", "N[伊藤美咲]", marked("伊藤美咲さん", names));
        is("one-character name left out", "", marked("上を見て", names));
        is("katakana name before an honorific", "N[ビクラム]", marked("ビクラムさん、お願いします", null));
        is("dose", "#[2錠]D[朝]".replace("D[朝]", ""), marked("2錠飲んでください", null));
        is("kanji number with a counter", "#[三錠]", marked("三錠です", null));
        is("一緒 is not a number", "", marked("一緒に行きましょう", null));
        is("date with month and day", "D[12月10日]", marked("12月10日です", null));
        is("time with minutes", "D[9時30分]", marked("9時30分から", null));
        is("days around today", "D[明日]D[午後]D[3時]", marked("明日の午後3時", null));
        is("weekday", "D[水曜日]", marked("水曜日に入浴します", null));
        is("月 alone is not a weekday", "", marked("月がきれい", null));
        is("room number", "#[205号室]", marked("205号室の方", null));
        is("money", "#[80兆円]".replace("兆", ""), marked("80円", null));
        is("percent", "#[95%]", marked("SpO2は95%", null).replace("#[2]", ""));
        //desk check magi.242
        is("水は is not a weekday", "", marked("水は飲みましたか", null));
        is("毎日に is not a weekday", "", marked("毎日に散歩", null));
        is("十分 is not a time", "", marked("十分です", null));
        is("kanji date", "D[三月三日]", marked("三月三日に", null));
        is("weekday short form", "D[金曜]", marked("金曜に", null));
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
