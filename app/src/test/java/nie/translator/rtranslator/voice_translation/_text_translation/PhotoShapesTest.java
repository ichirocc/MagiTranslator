package nie.translator.rtranslator.voice_translation._text_translation;

import java.util.ArrayList;
import java.util.List;

/** Readings whose shape gives them away: times without their colon, values no body has, half-width katakana. */
public class PhotoShapesTest {
    private static int failed = 0;

    private static void eq(Object got, Object want, String what) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": got <" + got + "> want <" + want + ">"));
    }

    /** each place as before>after, or before? when it is only to be looked at */
    private static String shown(String text) {
        StringBuilder b = new StringBuilder();
        for (PhotoFix.Candidate c : PhotoShapes.find(text, new ArrayList<>())) {
            if (!text.startsWith(c.before, c.start)) return "wrong place " + c.start;
            b.append(b.length() > 0 ? " " : "").append(c.onlyDoubtful() ? c.before + "?" : c.before + ">" + c.after);
        }
        return b.toString();
    }

    /** the same for a table: the photo's text has a line for each cell */
    private static String table(String rows) {
        List<List<String>> cells = new ArrayList<>();
        for (String row : rows.split("\n")) cells.add(java.util.Arrays.asList(row.split("\t", -1)));
        StringBuilder b = new StringBuilder();
        for (PhotoFix.Candidate c : PhotoShapes.find(rows.replace('\t', '\n'), new ArrayList<>(), cells)) b.append(b.length() > 0 ? " " : "").append(c.before).append("?");
        return b.toString();
    }

    public static void main(String[] args) {
        //magi.507: a room number in a table with times
        eq(table("時刻\t部屋\t内容\n7:30\t1012\t朝食\n12:00\t1105\t昼食"), "", "a column named rooms");
        eq(table("時刻\t居室番号\n7:30\t1012\n0645\t1105"), "0645?", "the time beside it still is one");
        eq(table("山田\t1012\t7:30\n佐藤\t1265\t12:00"), "", "a column with four digits that are no time");
        eq(table("山田\t1012\t7:30\n佐藤\t1105\t12:00\n鈴木\t1120\t18:00"), "", "a column that never has a colon beside one that has");
        eq(table("山田\t0912\t7:30\n佐藤\t1105\t1200"), "0912? 1105? 1200?", "too few to tell: looked at as before");
        eq(table("起床\t0645\n朝食\t7:30\n入浴\t1315"), "0645? 1315?", "times of one column, some without the colon");
        eq(table("開始\t終了\n0900\t0945\n1000\t1030"), "0900? 0945? 1000? 1030?", "two columns of times without colons");
        eq(table("部屋\t名前\n1012\t山田\n1105\t佐藤\n1120\t鈴木"), "", "rooms alone make no page of times");
        eq(table("部屋\t時刻\n1012\t7:30\n1105\t1012"), "1012? 1012?", "the same digits as a room and as a time: both looked at");
        eq(shown("5/20\t217F45\t食事\n6/18\t16F00\t会議\n6/22\t14F90\t健康状態"), "217F45>17:45 16F00>16:00 14F90?",
                "a photo of a screen: the colon read as F, the clock icon as a figure; minutes over 59 only to be looked at");
        eq(shown("F45\t入浴\n2F10\t見本\n品番 12F10\t棚"), "", "no hour, a floor with a room, or words with it: left alone");
        eq(shown("部屋\t名前\n10F05\t山田\n12F10\t佐藤"), "", "rooms above the ninth floor are no times");
        eq(shown("2F10\t山田\n12F10\t佐藤"), "", "beside a room of a lower floor, too");
        eq(shown("部屋\t時刻\n201\t15:00\n202\t16F00"), "16F00?", "rooms and times on one page: only to be looked at");
        eq(shown("本体 164.836円\n1.234.500 円\n168,200円"), "164.836>164,836 1.234.500>1,234,500", "the comma of a price read as a point");
        eq(shown("0.500円\n12.50円\n1.250mg\n1.250"), "", "a decimal, or no yen: left alone");
        eq(shown("12/3\n06 45\t起床\n13|15\t入浴\n9.30\t散歩"), "06 45>06:45 13|15>13:15 9.30>09:30", "a time in boxes, its colon lost or read as the rule");
        eq(shown("記録者\t004417\n12:00\t昼食\n0645\t起床"), "0645?", "four digits alone are a time only to be looked at when the page has times");
        eq(shown("番号 1319\n0645"), "", "four digits on a page without times are left alone");
        eq(shown("0645\t起床\n0930\t健康\n0800\t申し送り"), "0645? 0930? 0800?", "several cells of four digits make a page of times");
        eq(shown("12/4\t0 13 | 15 ロ\t入浴\nC) 08 ・ 00 ロ"), "13 | 15>13:15 08 ・ 00>08:00", "a time beside an icon read as one character");
        eq(shown("13|15 に入浴した"), "", "a time inside a sentence is not a cell");
        eq(shown("25:10\n36.5\n12.5"), "", "no hour 25, no minutes of one digit");
        eq(shown("体温\t36.5\t℃\n体温 B6.6\n体温 88.80"), "B6.6? 88.80?", "a temperature no body has");
        eq(shown("血圧(高/低)\t128/76\tmmHg\n124779 mmHg\n128/7 mmHg\n血圧 76/128"), "124779? 128/7? 76/128?", "blood pressure: upper over lower, both possible");
        eq(shown("SpO2\t97\t%\nSpO2 9336\nSp02 93"), "9336?", "oxygen saturation up to 100");
        eq(shown("脈拍 72 回/分\n脈拍 720 回/分"), "720?", "a pulse no body has");
        eq(shown("保湿クリームを塗り、ｶﾞｰｾﾞで保護する。\nﾈﾊﾟｰﾙ"), "ｶﾞｰｾﾞ>ガーゼ ﾈﾊﾟｰﾙ>ネパール", "half-width katakana as full-width");
        eq(shown("0.25 mg\nデパス\t0.50\t錠\n1.25 L\n12.50 円"), "", "an amount is not a time");
        eq(shown("体温37.5C\n体温1日3回測定\n体温 9:00 36.5\n血圧が高めで160台\n血圧測定 10時\nSpO2 2L 97%"), "", "a figure beside a label that is not its value");
        eq(shown("ﾔﾏﾀﾞ\nｽｽﾞｷ\nｻﾄｳ\nｲﾄｳ\nｶﾄｳ\nｺﾊﾞﾔｼ\n13|15\n体温 B6.6").startsWith("13|15>13:15 B6.6? "), true, "a time and a value before the names in half-width kana");
        eq(shown("10:圓\t入浴\n17:0口"), "10:圓>10:00 17:0口?", "a time with a zero read as a kanji of its shape is to be looked at");
        eq(PhotoShapes.misreadTime("2回") || PhotoShapes.misreadTime("10:00") || PhotoShapes.misreadTime("回:口") || PhotoShapes.misreadTime("10:圓圓圓"), false, "no colon, no odd character, no figure or three of them: no misread time");
        eq(TextParts.lines("10:圓\n入浴").get(0).copy, true, "a misread time is copied, not translated");
        eq(TextParts.lines("10:圓\n入浴").get(1).copy, false, "the line beside it is translated");
        eq(shown("10:圓 入浴\n17:0口~18:00 夕食\n10:00 入浴"), "10:圓>10:00 17:0口~18:00?", "a misread time with words after it on its line");
        eq(PhotoShapes.misreadTimeEnd("回:口 入浴") + PhotoShapes.misreadTimeEnd("2回 入浴") + PhotoShapes.misreadTimeEnd("口腔ケア 10:00"), 0, "no misread time at the start of the line");
        eq(shown("血圧 12/3 128/76\n血圧\t12/24\t118/70"), "", "a day before the blood pressure");
        eq(shown("血圧 12/3 128/7\n血圧 12/3"), "128/7? 12/3?", "a wrong value after the day, and a value that is all there is");
        for (String[] lost : new String[][]{{"使った手袋は再び使わな", "使わな>使わない"}, {"再び使わなし、", "使わなし、>使わない"},
                {"廊下に物を置かなでください。", "置かな>置かない"}, {"廊下に物を置かいでください。", "置かい>置かない"}, {"外に出なでください。", "出な>出ない"},
                {"予約がなとできません。", "予約がなと>予約がないと"}, {"コードを踏まなよう注意", "踏まな>踏まない"}, {"一人で立たなこと。", "立たな>立たない"},
                {"他の人の服を着なように。", "着な>着ない"}, {"手を洗わすに食べては", "洗わすに>洗わずに"}, {"名前の書いていな荷物", "書いていな>書いていない"},
                {"混ぜてはいけませho", "ませho>ません"}, {"持ち込みはできませ。", "できませ>できません"}, {"用がなば入らない", "用がなば>用がなければ"},
                {"異常がなれば連絡は要りません", "異常がなれば>異常がなければ"}, {"夜はテレビを見な", "見な>見ない"}, {"飲み物は控え、飲みすぎな。", "飲みすぎな>飲みすぎない"},
                {"再び使わな\n9.手すり", "使わな>使わない"}})
            eq(shown(lost[0]), lost[1], "a ない, ません or ずに without one of its letters");
        for (String plain : new String[]{"静かなようす", "小さなこと", "平らなこと", "新たなことを始める", "さかなでください", "ひらがなでください", "ひらがなとカタカナ",
                "急いでください", "脱いでください", "おいでください", "塞いでください", "さまざまなこと", "だからな。", "話しなし、", "頭をなでてください", "味わい。",
                "いらっしゃいませ", "お大事になさいませ。", "音がなれば", "大人になれば", "時間を合わすには", "丁寧な言葉", "再び使わな\nいこと", "入浴しないでください。", "使わない。"})
            eq(shown(plain), "", "ordinary words: " + plain.replace('\n', '/'));
        List<PhotoFix.Candidate> nano = new ArrayList<>();
        nano.add(new PhotoFix.Candidate(0, "13|15", "13:15", "13|15", "13:15", true, 0));
        eq(PhotoShapes.find("13|15\t入浴", nano).size(), 0, "a place Gemini Nano already offers is not offered twice");
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 10; i++) many.append("ｶﾞｰｾﾞ\n");
        eq(PhotoShapes.find(many.toString(), new ArrayList<>()).size(), PhotoShapes.MAX, "at most " + PhotoShapes.MAX + " places");
        eq(shown("ドPO2:95%、脈拍64回7分"), "ド>S 7>/", "SpO2 and the pulse per minute");
        eq(shown("SPO2:95%、脈拍64回/分"), "", "read right");
        eq(shown("1回7分歩く"), "", "seven minutes each time");
        eq(shown("|4:40より"), "|>", "a rule or a 1 beside a time");
        eq(shown("お茶を138し飲ましたか。"), "し>ml", "ml read as a kana before a word of drinking");
        eq(shown("お茶を138m [飲みましたか。"), "m [>ml", "ml read as m and a bracket");
        eq(shown("水 200m1\nお茶 150 rnl\n白湯を100m飲んだ"), "m1>ml rnl>ml m>ml", "the l read as a one, the m as rn, or the l lost");
        eq(shown("5mq 1錠\n10rng"), "mq>mg rng>mg", "mg with its g misread");
        eq(shown("05mg\n025 mg を1錠"), "05>0.5 025>0.25", "a lost point: ten times too much");
        eq(shown("お茶を138ml飲みましたか。\n5mg 1錠\n0.5mg\n100ml\n50m 歩いた\n廊下を20m|\n1回し、飲み物\n2回飲む\n1時05分\n10:05 g\n2錠飲む\n12/05 L"), "", "units read right, metres, times and dates: left alone");
        System.out.println(failed == 0 ? "all ok" : failed + " FAILED");
        if (failed > 0) System.exit(1);
    }
}
