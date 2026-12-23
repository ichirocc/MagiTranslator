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
            // how often: once in two days was read as twice a day, the "a day" was lost
            {"Uống ngày hai lần.", "Uống mỗi ngày hai lần."},
            {"Ngày uống 3 lần, sau bữa ăn.", "Mỗi ngày uống 3 lần, sau bữa ăn."},
            {"Đo huyết áp cho bác ngày 2 lần.", "Đo huyết áp cho bác mỗi ngày 2 lần."},
            {"Uống mỗi ngày 2 lần, một ngày 2 viên.", "Uống mỗi ngày 2 lần, một ngày 2 viên."},
            {"Hai ngày ba lần.", "Hai ngày ba lần."},
            {"Ngày 3 tháng 4 lần đầu tôi gặp ông.", "Ngày 3 tháng 4 lần đầu tôi gặp ông."},
            {"Thuốc này 2 ngày uống một lần.", "Thuốc này cứ 2 ngày uống một lần."},
            {"Miếng dán thay ba ngày một lần.", "Miếng dán thay cứ ba ngày một lần."},
            {"Cứ 3 ngày thay băng một lần.", "Cứ 3 ngày thay băng một lần."},
            {"Mười hai tiếng đo một lần.", "Cứ 12 tiếng đo một lần."},
            {"3 ngày nay bà chỉ ăn một lần.", "3 ngày nay bà chỉ ăn một lần."},
            {"Trong 2 ngày bà ngã một lần.", "Trong 2 ngày bà ngã một lần."},
            {"Bà sốt 2 ngày uống thuốc một lần.", "Bà sốt 2 ngày uống thuốc một lần."},
            {"Hôm nay là ngày uống 2 viên.", "Hôm nay là ngày uống 2 viên."},
            {"2 ngày nữa gọi tôi một lần nữa.", "2 ngày nữa gọi tôi một lần nữa."},
            {"Uống liên tục trong năm ngày.", "Uống liên tục trong 5 ngày."},
            {"Bà ho bốn năm lần.", "Bà ho bốn năm lần."},
            {"Mỗi năm ngày sinh của bà đều có tiệc.", "Mỗi năm ngày sinh của bà đều có tiệc."},
            {"Ba tôi năm nay khỏe.", "Ba tôi năm nay khỏe."},
            {"Mỗi lần uống ba viên, ngày uống hai lần.", "Mỗi lần uống 3 viên, mỗi ngày uống hai lần."},
            {"Tôi đã uống ba viên.", "Tôi đã uống ba viên."},
            {"Tôi uống thuốc được hai tiếng rồi.", "Tôi uống thuốc cách đây hai tiếng."},
            {"Ông tiêm được 30 phút rồi.", "Ông tiêm cách đây 30 phút."},
            {"Bà ngủ được 2 tiếng rồi.", "Bà ngủ được 2 tiếng rồi."},
            {"Bác ăn trưa được 30 phút rồi.", "Bác ăn trưa được 30 phút rồi."},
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
            {"ne", "ja", "बिहान 1 चक्की, बेलुका दुई चक्की खानुहोस्।", "चक्की=錠"},
            {"ne", "ja", "3 चक्कीबाट 2 चक्कीमा घटाउँछौँ।", "चक्की=錠"},
            {"ne", "ja", "एक चक्की साबुन दिनुहोस्।", ""},
            {"ne", "ja", "गहुँ पिस्ने चक्की", ""},
            // symptoms and care, whose words change their ending
            {"ja", "ne", "夜中に足がつりました。", "足がつりました=खुट्टा बाउँडियो"},
            {"ja", "ne", "足がつって目が覚めました。", "足がつって=खुट्टा बाउँडिएर"},
            {"ja", "ne", "寝ているとき、足がよくつります。", "足がよくつります=खुट्टा बाउँडिन्छ"},
            {"ja", "ne", "足がつるつるです。", ""},
            {"ne", "ja", "खुट्टा बाउँडिएर ब्युँझिएँ।", "खुट्टा बाउँडिएर=足がつる"},
            {"vi", "ja", "Tôi bị chuột rút nên tỉnh giấc.", "bị chuột rút=足がつる"},
            {"vi", "ja", "Tay tôi bị chuột rút.", ""},
            {"ja", "ne", "魚をつりました。", ""},
            {"ja", "ne", "足首をくじきました。", "くじきました=मर्कियो"},
            {"ja", "ne", "犬に手をかまれました。", "かまれました=टोक्यो"},
            {"ja", "vi", "犬に手を噛まれました。", "噛まれました=bị chó cắn"},
            {"ja", "vi", "猫にかまれて血が出ています。", "かまれて=bị mèo cắn"},
            {"ja", "vi", "子どもに腕をかまれました。", "かまれました=bị cắn"},
            {"ja", "vi", "唇をかまれました。", ""},
            {"ja", "vi", "蚊に刺されてかゆいです。", "蚊に刺されて=bị muỗi đốt"},
            {"ja", "vi", "何かに刺されました。", ""},
            {"ja", "vi", "お餅がのどに詰まりました。", "のどに詰まりました=mắc ở cổ họng"},
            {"ja", "ne", "蜂に刺されました。", "刺されました=चिल्यो 蜂=मौरी"},
            {"ja", "vi", "声がかれています。", "声がかれています=khàn giọng"},
            {"ja", "ne", "トイレに間に合わず、もらしました。", "もらしました=लुगामै पिसाब"},
            {"ja", "ne", "秘密をもらしました。", ""},
            {"ne", "ja", "राति पटक पटक कोल्टे फेर्छु।", "कोल्टे फेर्छु=寝返り"},
            {"ne", "ja", "2 घण्टामा कोल्टे फेराउँछौँ।", "कोल्टे फेराउँछौँ=体の向きを変える"},
            {"ne", "ja", "कुकुरले हातमा टोक्यो।", "टोक्यो=かまれた"},
            {"ne", "ja", "बच्चालाई कुकुरले टोकेर रोइरहेको छ।", "टोकेर=かまれて"},
            {"ne", "ja", "यो कुकुरले टोक्छ।", "टोक्छ=かむ"},
            {"ne", "ja", "लामखुट्टेले टोकेर चिलायो।", ""},
            {"ne", "ja", "टोक्यो जापानको राजधानी हो।", ""},
            {"ne", "ja", "हिजोदेखि सन्चो छैन।", "सन्चो छैन=具合が悪い"},
            {"ne", "ja", "अब सन्चो भयो।", ""},
            {"ne", "ja", "यहाँ सही गर्नुहोस्।", "सही गर्नुहोस्=サイン"},
            {"ne", "ja", "यो सही छ।", ""},
            {"ne", "ja", "जीउ उठाइदिन्छु है।", "जीउ उठाइदिन्छु=体を起こす"},
            {"ne", "ja", "गीत गाएर स्वर बस्यो।", "स्वर बस्यो=声がかれる"},
            {"ne", "ja", "लडेर नाडी मर्कियो।", "मर्कियो=捻挫"},
            {"ne", "ja", "उहाँलाई मर्का पर्यो।", ""},
            {"vi", "ja", "Tôi bị hóc xương cá.", "bị hóc=のどに詰まった"},
            {"vi", "ja", "Ăn xong tôi bị nấc cụt.", "nấc cụt=しゃっくり"},
            {"vi", "ja", "Cháu khóc nấc lên.", ""},
            {"vi", "ja", "Trong đờm có lẫn máu.", "đờm=痰"},
            {"vi", "ja", "Hôm nay có đàm phán.", ""},
            {"vi", "ja", "Bác từ từ ngồi dậy nhé.", "ngồi dậy=起き上がる"},
            {"vi", "ja", "Sau mỗi bữa ăn uống 1 viên.", "Sau mỗi bữa ăn=毎食後"},
            {"vi", "ja", "Đừng uống gộp hai liều.", "gộp hai liều=2回分をまとめて"},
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
