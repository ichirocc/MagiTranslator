package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** magi.441: the text of a photo as lines to translate. Plain main(), run by the CI. */
public class PhotoLinesTest {
    private static int failures = 0;

    private static void eq(String got, String want, String what) {
        if (got.equals(want)) { System.out.println("ok   " + what); return; }
        failures++;
        System.out.println("FAIL " + what + "\n  got:  " + got.replace("\n", "⏎") + "\n  want: " + want.replace("\n", "⏎"));
    }

    /** horizontal lines of 20 px characters, one under the other */
    private static List<PhotoLines.Line> block(String... texts) {
        List<PhotoLines.Line> out = new ArrayList<>();
        int y = 0;
        for (String t : texts) { out.add(new PhotoLines.Line(t, 0, y, t.length() * 20, y + 20)); y += 30; }
        return out;
    }

    @SafeVarargs
    private static String join(List<PhotoLines.Line>... blocks) { return PhotoLines.join(Arrays.asList(blocks)); }

    public static void main(String[] args) {
        eq(join(block("この薬は一日三回、食後に飲ん", "でください。")), "この薬は一日三回、食後に飲んでください。", "a wrapped sentence is one line");
        eq(join(block("禁煙", "火気厳禁", "立入禁止")), "禁煙\n火気厳禁\n立入禁止", "short lines of a sign stay apart");
        eq(join(block("お知らせ", "エレベーターは点検のため使えま", "せん。階段を使ってください。")), "お知らせ\nエレベーターは点検のため使えません。階段を使ってください。", "a heading stays apart");
        eq(join(block("窓を開けないでください。", "電気を消してください。")), "窓を開けないでください。\n電気を消してください。", "a finished sentence ends its line");
        eq(join(block("・ごみは決まった曜日に出す", "・夜九時以降は静かにする")), "・ごみは決まった曜日に出す\n・夜九時以降は静かにする", "list items");
        eq(join(block("1. ごみは決まった曜日に出す", "2. 夜九時以降は静かにします", "(3) 自転車は駐輪場に置きます")), "1. ごみは決まった曜日に出す\n2. 夜九時以降は静かにします\n(3) 自転車は駐輪場に置きます", "numbered items");
        eq(join(block("水を加えて混ぜる量の目安は", "1.5リットルです")), "水を加えて混ぜる量の目安は1.5リットルです", "a decimal number is not an item number");
        eq(join(block("please call the office", "before noon ok")), "please call the office before noon ok", "Latin words keep a space");
        eq(join(block("受付"), block("内科")), "受付\n内科", "blocks are apart");
        eq(join(block("---", "", "受付")), "受付", "lines without a letter or digit are left out");
        eq(join(Arrays.asList(new PhotoLines.Line("本日は休業いたしますので", 100, 0, 120, 240), new PhotoLines.Line("ご注意ください", 70, 0, 90, 140))),
                "本日は休業いたしますのでご注意ください", "vertical writing: a full column goes on");
        eq(join(), "", "no block");
        eq(String.join("|", PhotoLines.split("一\n\n 二 \r\n三")), "一|二|三", "split");
        eq("" + PhotoLines.split(null).size(), "0", "split null");
        eq(PhotoLines.hasJapanese("薬") + " " + PhotoLines.hasJapanese("トイレ") + " " + PhotoLines.hasJapanese("1,280円") + " " + PhotoLines.hasJapanese("TEL 03-1234") + " " + PhotoLines.hasJapanese(null),
                "true true true false false", "hasJapanese");
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
