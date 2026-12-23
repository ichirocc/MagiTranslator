package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;

/** Plain Java, run by the release workflow: the set phrases PLaMo misreads, put into words or hints it reads right */
public class FixedExpressionsTest {
    static int failures = 0;

    static void eq(String got, String want, String what) {
        boolean ok = java.util.Objects.equals(want, got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failures++;
    }

    static String hints(String src, String tgt, String text) {
        StringBuilder b = new StringBuilder();
        for (Glossary.Term t : FixedTerms.add(src, tgt, text, new ArrayList<>())) b.append(b.length() > 0 ? " " : "").append(t.source).append('=').append(t.target);
        return b.toString();
    }

    public static void main(String[] args) {
        // Vietnamese: the text for the model
        String[][] vi = {
            {"Con trai bà sẽ đến vào thứ ba.", "Con trai bà sẽ đến vào thứ Ba."},
            {"Thứ tư tuần này ông đi khám.", "Thứ Tư tuần này ông đi khám."},
            {"Tôi được nghỉ thứ 5.", "Tôi được nghỉ thứ Năm."},
            // the third of something is no Tuesday
            {"Đây là lần thứ ba bà bị ngã.", "Đây là lần thứ ba bà bị ngã."},
            {"Mũi thứ ba tiêm hôm nay.", "Mũi thứ ba tiêm hôm nay."},
            {"Con thứ hai của bà", "Con thứ hai của bà"},
            {"Trong lần nỗ lực thứ 3 này, bà đã đứng được.", "Trong lần nỗ lực thứ 3 này, bà đã đứng được."},
            {"Thứ ba này tôi nghỉ.", "Thứ Ba này tôi nghỉ."},
            {"Thứ ba, chúng ta phải đi ngay.", "Thứ ba, chúng ta phải đi ngay."},
            {"Và thứ ba, tôi phải học.", "Và thứ ba, tôi phải học."},
            {"Mưa vào thứ ba và thứ tư, với gió mạnh.", "Mưa vào thứ Ba và thứ Tư, với gió mạnh."},
            {"Lương và thưởng không cân xứng.", "Lương và thưởng không cân xứng."},
            {"Nước này có tám mươi triệu người.", "Nước này có tám mươi triệu người."},
            {"Ngân sách là một ngàn tỷ đồng.", "Ngân sách là một ngàn tỷ đồng."},
            {"Hôm nay bà đi được hai nghìn không trăm năm mươi bước.", "Hôm nay bà đi được 2050 bước."},
            {"Tôi sang Nhật năm hai nghìn không trăm hai mươi tư.", "Tôi sang Nhật năm 2024."},
            {"2 giờ kém 10", "1 giờ 50"},
            {"1 giờ kém 5 phút", "12 giờ 55"},
            {"Bà nặng 48 ký.", "Bà nặng 48 kg."},
            {"Ông sụt hai cân rưỡi.", "Ông sụt 2,5 kg."},
            {"Bà lên cân.", "Bà lên cân."},
            {"Chờ nửa tiếng nhé.", "Chờ 30 phút nhé."},
            {"Bà sốt ba mươi tám độ hai.", "Bà sốt 38,2 độ."},
            {"Huyết áp một trăm bốn mươi trên chín mươi.", "Huyết áp 140/90."},
            {"Bà năm nay sáu tám tuổi.", "Bà năm nay 68 tuổi."},
            {"Bà chín mươi tám tuổi.", "Bà 98 tuổi."},
            {"Mùng ba tháng tư", "Ngày 3 tháng 4"},
            {"Uống ngày hai lần.", "Uống ngày hai lần."},
            {"Ba tôi năm nay khỏe.", "Ba tôi năm nay khỏe."},
            // //magi.432 desk-check cases
            {"Năm hai tuổi tôi bị ốm.", "Năm hai tuổi tôi bị ốm."},
            {"Con thứ hai và thứ ba đều đi học.", "Con thứ hai và thứ ba đều đi học."},
            {"Thứ hai là phải uống thuốc.", "Thứ hai là phải uống thuốc."},
            {"hai giờ kém một khắc", "hai giờ kém một khắc"},
            {"hai giờ kém một chút", "hai giờ kém một chút"},
            {"Có hai ký túc xá.", "Có hai ký túc xá."},
            {"Có ba ký sinh trùng.", "Có ba ký sinh trùng."},
            {"Sốt 39 độ hai đêm liền.", "Sốt 39 độ hai đêm liền."},
            {"Bé hai ngày ba tháng tuổi.", "Bé hai ngày ba tháng tuổi."},
            {"", ""},
        };
        for (String[] p : vi) eq(ViNormalizer.forViJa(p[0]), p[1], "vi " + p[0]);
        eq(ViNormalizer.forViJa(null), null, "vi null");
        // Japanese: the text for the model
        String[][] ja = {
            {"会議は8時10分前に始まります。", "会議は7時50分に始まります。"},
            {"8時の5分前です。", "7時55分です。"},
            {"1時10分前", "12時50分"},
            {"8時10分前後に来ます。", "8時10分前後に来ます。"},
            {"8時13分前", "8時13分前"},
            {"18時10分前", "17時50分"},
            {"食事の10分前に飲みます。", "食事の10分前に飲みます。"},
            {"しあさって退院します。", "しあさって退院します。"},
            {"1日おきに入浴します。", "2日ごとに入浴します。"},
            {"11日おきに", "11日おきに"},
            {"隔日でリハビリをします。", "2日ごとにリハビリをします。"},
            {"再来週の月曜日", "2週間後の月曜日"},
            {"先々週から", "2週間前から"},
            {"おととし", "2年前"},
            {"再来年", "2年後"},
            {"4分の3食べました。", "3/4食べました。"},
            {"3分の10", "3分の10"},
            {"来月のついたちに受診します。", "来月の1日に受診します。"},
            {"どうしようか。", "どうしようか。"},
            {"明後日の朝", "明後日の朝"},
            // //magi.432 desk-check cases
            {"今月はつかれた", "今月はつかれた"},
            {"今月とおかまで", "今月10日まで"},
            {"毎日30分の3セット", "毎日30分の3セット"},
            {"4分の3", "3/4"},
            {"", ""},
        };
        for (String[] p : ja) eq(JaNumberPhrases.apply(p[0]), p[1], "ja " + p[0]);
        eq(JaNumberPhrases.apply(null), null, "ja null");
        // hints: the text stays, the right word is given beside it
        String[][] terms = {
            {"ja", "ne", "明後日の朝、ご家族が来ます。", "明後日=पर्सि"},
            {"ja", "vi", "あさってまでに出してください。", "あさって=ngày kia"},
            {"ja", "ne", "一昨日から半錠です。", "一昨日=अस्ति 半錠=आधा चक्की"},
            {"ja", "vi", "おととい転びました。", "おととい=hôm kia"},
            {"ja", "ne", "しあさって、さきおととい", "しあさって=3 दिनपछि さきおととい=3 दिनअघि"},
            {"ja", "vi", "しあさっての朝", "しあさって=3 ngày nữa"},
            {"ja", "ne", "あさっての方を見ています。", ""},
            {"ne", "ja", "पर्सिदेखि बिदा हो।", "पर्सि=あさって"},
            {"ne", "ja", "अस्तिको औषधि", "अस्ति=おととい"},
            {"ne", "ja", "भोलि वा पर्सि आउँछु।", "पर्सि=あさって"},
            // lately, some day soon, the week before last, Persian: other words
            {"ne", "ja", "हिजो अस्ति धेरै चिसो छ।", ""},
            {"ne", "ja", "भोलि पर्सि हेरौंला।", ""},
            {"ne", "ja", "अस्तिको हप्ता आएँ।", ""},
            {"ne", "ja", "पर्सियन कार्पेट", ""},
            {"ne", "ja", "आधा चक्की दिनुहोस्।", "आधा चक्की=半錠"},
            {"ne", "ja", "डेढ चक्की", "डेढ चक्की=1錠半"},
            {"ne", "ja", "एक दिन बिराएर नुहाउनुहुन्छ।", "एक दिन बिराएर=1日おき"},
            {"ne", "ja", "11 दिन बिराएर", ""},
            {"vi", "ja", "Hôm kia bà bị ngã.", "Hôm kia=おととい"},
            {"vi", "ja", "Ngày mốt tôi nghỉ.", "Ngày mốt=あさって"},
            {"vi", "ja", "Hôm nay bà khỏe.", ""},
            {"ja", "ne", "", ""},
        };
        for (String[] p : terms) eq(hints(p[0], p[1], p[2]), p[3], "hint " + p[0] + ">" + p[1] + " " + p[2]);
        List<Glossary.Term> own = new ArrayList<>();
        own.add(Glossary.Term.hint("明後日", "पर्सिको दिन"));
        eq(String.valueOf(FixedTerms.add("ja", "ne", "明後日です。", own) == own), "true", "an entry of the glossary is kept instead");
        // the answer checks accept the natural word (a rewrite to 2日後 would ask for a 2 in it)
        eq(JaNeTranslator.validate("पर्सि आउनुहोस्।", "あさって来てください。", java.util.Collections.emptyList(), "ja").toString(), "[]", "check of あさって");
        eq(JaNeTranslator.validate("आधा चक्की दिनुहोस्।", "半錠ください。", java.util.Collections.emptyList(), "ja").toString(), "[]", "check of 半錠");
        for (String k : new String[]{"jane.jaPhrases", "jane.viWords", "jane.fixedTerms"}) System.setProperty(k, "false");
        eq(JaNumberPhrases.apply("再来週"), "再来週", "Japanese off");
        eq(ViNormalizer.forViJa("vào thứ ba"), "vào thứ ba", "Vietnamese off");
        eq(hints("ja", "ne", "明後日"), "", "hints off");
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
