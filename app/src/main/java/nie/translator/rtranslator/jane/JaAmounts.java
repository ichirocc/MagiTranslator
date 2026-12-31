package nie.translator.rtranslator.jane;

import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decimals, "two or three" and blood pressures in kanji -> digits, before {@link KanjiNumber}. In words the model made another amount of them (made-up
 * sentences, 2026-12-31): 二点五ミリグラム "2 tablets of 5 mg", 零点二五ミリグラム "25 mg", 四五日前 "45 days ago", 二三百ミリリットル "2300 ml",
 * 血圧は九十の六十 "960". Only what has one reading: 血圧は百五十 is 150 (not 100/50), 昭和四五年 and 七八歳 may be 45 and 78, 二三時 may be 23 o'clock.
 */
public final class JaAmounts {
    private JaAmounts() {}

    private static final String K = "〇零一二三四五六七八九", ALL = K + "十百千万0-9０-９", TIMES = "日(?![本曜])|時間|回|錠|人|名|週|[かヶカヵケ箇]月|分(?!の)|秒|口|杯|個|枚|歩|割|種類|件|本(?![人当])|包|滴|年(?=前|間|ほど|くらい|ぐらい)";
    private static final String UNIT = "(?=\\s*(?:ミリ|㎎|㎖|mg|ｍｇ|ml|mL|ｍｌ|cc|CC|ｃｃ|シーシー|マイクロ|グラム|キロ|㎏|kg|ｋｇ|リットル|リッター|L(?![A-Za-z])|錠|包|度|℃|センチ|㎝|cm|ｃｍ|メートル|パーセント|％|%|単位|倍|割|時間))";
    private static final Pattern DECIMAL = Patterns.of("(?<![" + ALL + ".．・])([0-9０-９]{1,4}|[" + K + "十百]{1,7}|ゼロ|れい)(点|コンマ|・|．)([" + K + "0-9０-９]{1,4})" + UNIT);
    /** 血糖値は五点六です: a value told without its unit */
    private static final Pattern DECIMAL_VALUE = Patterns.of("(?<=血圧[^。！!？?]{0,20}[上下][がは]|(?:血糖値?|体温|検温|熱|体重|CRP|クレアチニン|カリウム|ヘモグロビン)[^。！!？?、" + ALL + "]{0,6})([0-9０-９]{1,4}|[" + K + "十百]{1,7})(点|コンマ)([" + K + "0-9０-９]{1,2})(?![" + ALL + "点])");
    private static final Pattern POINT_ONLY = Patterns.of("(?<=^|[、。\\s]|[はをがで])(?:小数点|点|コンマ)([" + K + "0-9０-９]{1,3})" + UNIT);
    /** 三七度五分: 37.5 (三十七度五分 is read by {@link KanjiNumber}) */
    private static final Pattern FEVER = Patterns.of("(?<![" + ALL + "])(三[四五六七八九]|四[〇零一二])度(?:([一二三四五六七八九])分(?![間後前お]|ごと)|(半))");
    /** 今朝は七度五分: said of a body, the 30 left out. Not water, a room or a fridge, and not an angle */
    private static final Pattern FEVER_SHORT = Patterns.of("^(?![^\\n]*(?:角度|傾|勾配|緯度|経度|北緯|南緯|東経|西経|冷蔵|冷凍|室温|水温|気温|湯温|お湯|室内|部屋の温度|地震|ベッドを|ベッドの|背もた|風呂[はのがを]|湯船|シャワーの|ミルク|エアコン|暖房|冷房|設定|(?<!体の)温度は))([^\\n]*?)(?<![" + ALL + ".．第])([六七八九6-9６-９])度([一二三四五六七八九1-9１-９])分(?![間後前おほ]|ごと|くらい[待休]|休|待|かか|" + "[" + ALL + "])");
    private static final Pattern FEVER_WHOLE = Patterns.of("(?<![" + ALL + "])(三[六七八九]|四[〇零一])度(?![目線])");
    private static final Pattern HALF = Patterns.of("(?<![" + ALL + ".．])([一二三四五六七八九1-9１-９])(ミリグラム|ミリリットル|ミリ|グラム|リットル|センチ)半(?![分額身日年月時錠])");

    private static final String PAIR = "一、?二|二、?三|三、?四|四、?五|五、?六|六、?七|七、?八|八、?九";
    /** 十二月二三日 (a date), 十時四五分 (a time) and 昭和四五年 stay */
    private static final String FREE = "(?<![" + ALL + ".．、,・時度月第和成正治])";
    private static final Pattern PAIR_BARE = Patterns.of(FREE + "(一二|二三|三四|四五|五六|六七|七八|八九)(?=" + TIMES + ")");
    /** 十五六分, 二十二、三日 */
    private static final Pattern PAIR_TEENS = Patterns.of(FREE + "([二三四五六七八九]?)十、?(" + PAIR + ")(?=" + TIMES + "|歳|才|ミリ|ml|mL|cc|センチ|メートル|キロ|グラム|パーセント|％|%)");
    /** 二三百ミリ, 五、六十人 */
    private static final Pattern PAIR_TIMES = Patterns.of(FREE + "(" + PAIR + ")([十百千])(?=" + TIMES + "|円|歳|才|ミリ|ml|mL|cc|センチ|メートル|キロ|グラム|パーセント|％|%)");
    /** 十、十五分, 二十、三十分 */
    private static final Pattern TWO_TENS = Patterns.of(FREE + "([二三四五六七八九]?十[一二三四五六七八九]?)、([二三四五六七八九]?十[一二三四五六七八九]?)(?=" + TIMES + ")");
    private static final Pattern NINE_TEN = Patterns.of(FREE + "九、十(?=日(?:間|ほど|くらい|ぐらい|前|以上|続|熱)|時間|回|錠|人|名|週|[かヶカヵケ箇]月|分(?!の)|割)");
    /** 尿は一リットル二百でした was read as 200 litres */
    private static final Pattern LITRE = Patterns.of("(?<![" + ALL + ".．])([一二三四五六七八九1-9１-９])(?:リットル|リッター)と?([一二三四五六七八九]?)百(?:ミリリットル|ミリ|ml|mL|cc|シーシー)?(?![" + ALL + ".．人円名回グ])");

    private static final String SAID = "(?<=血圧[^。！!？?" + ALL + "]{0,12})";
    private static final String HIGH = "(二?百[一二三四五六七八九]?十?[一二三四五六七八九]?|[六七八九]十[一二三四五六七八九]?|[0-9０-９]{2,3})", LOW = "(百[一二三四五六七八九]?十?|[三四五六七八九]十[一二三四五六七八九]?|[0-9０-９]{2,3})";
    private static final Pattern PRESSURE = Patterns.of(SAID + HIGH + "[のと/／]" + LOW + "(?![" + ALL + "年月日時分人回歳代]|度目)");
    /** 血圧は九十六十, 百二十八十; 百五十 alone is one number */
    private static final Pattern PRESSURE_RUN = Patterns.of(SAID + "(二?百[一二三四五六七八九]?十[一二三四五六七八九]?|[六七八九]十[一二三四五六七八九]?)([三四五六七八九]十[一二三四五六七八九]?)(?![" + ALL + "年月日時分人回歳代])");

    /**
     * A number with 十, 百 or 千 in it, before what is counted. Written in kanji, 21 of 296 sentences came out with another number, in digits none (production
     * model, 2026-12-31): 百五歳 "15", 千五十円 "150", 二百四号室 "24", 百十一号室 "1100". 数十人, 何百回, 十分 (enough), 十八番, 百日咳, 百人一首 stay.
     */
    private static final String D = "[一二三四五六七八九]", NUMBER = "(" + D + "?千(?:" + D + "?百)?(?:" + D + "?十)?" + D + "?|" + D + "?百(?:" + D + "?十)?" + D + "?|" + D + "?十" + D + "?)";
    private static final Pattern COUNTED = Patterns.of("(?<![" + ALL + "何数幾時.．]|五十歩|麻布|[" + ALL + "][、・〜～~]|[" + ALL + "]から)(?!千[歳才]|十八番|五十歩百|百歳体操|十分(?!(?:間(?!に合|にあ)|後|前|以内|ほど|くらい|ぐらい|程度|おき|ごと)))" + NUMBER
            + "(?=号室|番(?!茶)|ミリ|センチ|メートル|キロ|グラム|リットル|パーセント|％|%|cc|ml|mL|mg|kg|単位|滴|歩(?!譲|ゆず)|段|度(?!目)|人(?![一十力])|名(?!前|店)|円|回|歳|才(?!能)|分(?!の)|秒|錠|個|枚(?!漬|田|通)|包|時間|日間|週間|[かヶカヵケ箇]月)");
    /** 血糖値は百八です */
    private static final Pattern MEASURED = Patterns.of("(?<=血圧[^。！!？?]{0,20}[上下][がは]|(?:血糖値?|血圧|脈拍?|脈拍数|酸素飽和度|サチュレーション)[^。！!？?、" + ALL + "何数幾]{0,6})" + NUMBER + "(?![" + ALL + "年月日時分秒人回歳代台何数]|[、・〜～~と][" + ALL + "])");
    /** 二〇四号室 */
    private static final Pattern ROOM = Patterns.of("(?<![" + ALL + "])([一二三四五六七八九][" + K + "]{2,3})(?=号室)");

    /** Never throws: on any failure the text comes back as it was. */
    static String toDigits(String text) {
        if (text == null || text.isEmpty()) return text;
        try {
            String t = DECIMAL.matcher(text).replaceAll(JaAmounts::decimal);
            t = DECIMAL_VALUE.matcher(t).replaceAll(JaAmounts::decimal);
            t = POINT_ONLY.matcher(t).replaceAll(m -> "0." + each(m.group(1)));
            t = FEVER.matcher(t).replaceAll(m -> each(m.group(1)) + "." + (m.group(3) != null ? "5" : each(m.group(2))) + "度");
            for (int i = 0; i < 4 && FEVER_SHORT.matcher(t).find(); i++) t = FEVER_SHORT.matcher(t).replaceAll(m -> Matcher.quoteReplacement(m.group(1)) + "3" + each(m.group(2)) + "." + each(m.group(3)) + "度");
            t = FEVER_WHOLE.matcher(t).replaceAll(m -> each(m.group(1)) + "度");
            t = PAIR_BARE.matcher(t).replaceAll(m -> pair(m.group(1), 0, 1));
            t = PAIR_TEENS.matcher(t).replaceAll(m -> pair(m.group(2), m.group(1).isEmpty() ? 10 : 10 * digit(m.group(1).charAt(0)), 1));
            t = PAIR_TIMES.matcher(t).replaceAll(m -> pair(m.group(1), 0, "十".equals(m.group(2)) ? 10 : "百".equals(m.group(2)) ? 100 : 1000));
            t = TWO_TENS.matcher(t).replaceAll(m -> {
                long a = KanjiNumber.parse(m.group(1)), b = KanjiNumber.parse(m.group(2));
                return b - a == 1 || b - a == 5 || b - a == 10 ? a + "〜" + b : Matcher.quoteReplacement(m.group());
            });
            t = NINE_TEN.matcher(t).replaceAll("9〜10");
            t = LITRE.matcher(t).replaceAll(m -> each(m.group(1)) + "." + (m.group(2).isEmpty() ? "1" : each(m.group(2))) + "リットル");
            t = HALF.matcher(t).replaceAll(m -> each(m.group(1)) + ".5" + m.group(2));
            if (t.contains("血圧")) t = PRESSURE_RUN.matcher(PRESSURE.matcher(t).replaceAll(JaAmounts::pressure)).replaceAll(JaAmounts::pressure);
            t = COUNTED.matcher(t).replaceAll(m -> whole(m.group(1)));
            t = MEASURED.matcher(t).replaceAll(m -> whole(m.group(1)));
            t = ROOM.matcher(t).replaceAll(m -> each(m.group(1)));
            return t;
        } catch (RuntimeException e) {
            return text;
        }
    }

    /** 四五, 四、五: 4〜5, each with {@code tens} before it or {@code times} after it */
    private static String pair(String two, int tens, int times) {
        int a = tens + digit(two.charAt(0));
        return a * times + "〜" + (a + 1) * times;
    }

    private static String decimal(MatchResult m) {
        String w = whole(m.group(1)), f = each(m.group(3));
        // 二・三錠: two or three
        boolean either = "・".equals(m.group(2)) && w.length() == 1 && f.length() == 1 && f.charAt(0) == w.charAt(0) + 1;
        return either ? Matcher.quoteReplacement(m.group()) : w + "." + f;
    }

    private static String pressure(MatchResult m) {
        int a = Integer.parseInt(whole(m.group(1))), b = Integer.parseInt(whole(m.group(2)));
        return a >= 60 && a <= 260 && b >= 30 && b <= 130 && a - b >= 15 ? a + "/" + b : Matcher.quoteReplacement(m.group());
    }

    private static int digit(char c) {
        int kanji = "〇一二三四五六七八九".indexOf(c);
        return c == '零' ? 0 : kanji >= 0 ? kanji : c >= '０' ? c - '０' : c - '0';
    }

    /** digit by digit: 二五 25, 〇五 05 */
    private static String each(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) b.append(digit(s.charAt(i)));
        return b.toString();
    }

    /** 十二 12, 百二十五 125, 三七 37, ゼロ 0 */
    private static String whole(String s) {
        if ("ゼロ".equals(s) || "れい".equals(s)) return "0";
        return s.indexOf('十') < 0 && s.indexOf('百') < 0 && s.indexOf('千') < 0 ? each(s) : Long.toString(KanjiNumber.parse(s));
    }
}
