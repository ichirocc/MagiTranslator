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
            // tomorrow alone was read as May or "mother", last night as the night before last
            {"Mai tôi nghỉ.", "Ngày mai tôi nghỉ."},
            // not yet: khoan ... đã is read as "please do"
            {"Bác khoan ngủ đã nhé.", "Bác đừng ngủ lúc này nhé."},
            {"Khoan nuốt đã nhé.", "Đừng nuốt lúc này nhé."},
            {"Khoan hãy uống thuốc nhé.", "Đừng uống thuốc lúc này nhé."},
            {"Bác khoan đứng dậy đã, đợi cháu một chút.", "Bác đừng đứng dậy lúc này, đợi cháu một chút."},
            {"Khoan tháo khẩu trang, đợi tôi một chút.", "Đừng tháo khẩu trang lúc này, đợi tôi một chút."},
            {"Khoan đứng dậy để tôi đỡ.", "Đừng đứng dậy lúc này để tôi đỡ."},
            {"Khoan đã, bác đừng đứng dậy.", "Khoan đã, bác đừng đứng dậy."},
            {"Nha sĩ khoan răng cho tôi.", "Nha sĩ khoan răng cho tôi."},
            {"Anh khoan vào tường đi.", "Anh khoan vào tường đi."},
            {"Máy khoan đi đâu rồi?", "Máy khoan đi đâu rồi?"},
            {"Tắm xong thấy khoan khoái.", "Tắm xong thấy khoan khoái."},
            {"Hẹn mai gặp lại.", "Hẹn ngày mai gặp lại."},
            {"Tối mai con đến.", "Tối ngày mai con đến."},
            {"Chị Mai đến rồi.", "Chị Mai đến rồi."},
            {"Mai là y tá.", "Mai là y tá."},
            {"Mai mốt tôi về nước.", "Mai mốt tôi về nước."},
            {"Sáng mai bác khám bệnh.", "Sáng mai bác khám bệnh."},
            {"Tối qua bà không ngủ được.", "Tối hôm qua bà không ngủ được."},
            {"Trưa qua ông ăn cháo.", "Trưa hôm qua ông ăn cháo."},
            {"Tối qua nhà tôi ăn cơm nhé.", "Tối qua nhà tôi ăn cơm nhé."},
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
            {"vi", "ja", "Tay tôi bị chuột rút.", "bị chuột rút=手がつる"},
            {"ja", "ne", "魚をつりました。", ""},
            {"ja", "ne", "足首をくじきました。", "くじきました=मर्कियो"},
            {"ja", "ne", "犬に手をかまれました。", "かまれました=टोक्यो"},
            {"ja", "vi", "犬に手を噛まれました。", "噛まれました=bị chó cắn"},
            {"ja", "vi", "猫にかまれて血が出ています。", "かまれて=bị mèo cắn"},
            {"ja", "vi", "子どもに腕をかまれました。", "かまれました=bị cắn"},
            {"ja", "vi", "唇をかまれました。", ""},
            {"ja", "ne", "鼻をかまれました。", ""},
            {"ja", "ne", "よく噛まれて食べました。", ""},
            {"ja", "vi", "蚊に刺されてかゆいです。", "蚊に刺されて=bị muỗi đốt"},
            {"ja", "vi", "何かに刺されました。", ""},
            {"ja", "vi", "お餅がのどに詰まりました。", "のどに詰まりました=mắc ở cổ họng"},
            {"ja", "ne", "蜂に刺されました。", "刺されました=चिल्यो 蜂=मौरी"},
            {"ja", "vi", "声がかれています。", "声がかれています=khàn giọng"},
            {"ja", "ne", "トイレに間に合わず、もらしました。", "もらしました=लुगामै पिसाब"},
            {"ja", "ne", "秘密をもらしました。", ""},
            {"ja", "ne", "おしっこをもらしてしまいました。", "おしっこをもらしてしまいました=लुगामै पिसाब भयो"},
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
            {"ja", "ne", "2日おきに飲みます。", "2日おき=2 दिन बिराएर"},
            {"ja", "vi", "３日おきに注射します。", "３日おき=cách 3 ngày một lần"},
            {"ja", "ne", "12日おき", ""},
            {"ja", "ne", "電気がついたままです。", "ついたまま=बलिरहेको"},
            {"ja", "ne", "テレビがついたままです。", "ついたまま=चलिरहेको"},
            {"ja", "ne", "窓が開いたままです。", "開いたまま=खुलै"},
            {"ja", "ne", "猫にひっかかれました。", "ひっかかれました=चिथोर्यो"},
            {"ne", "ja", "उहाँले ओकल्नुभयो।", "ओकल्नुभयो=吐く"},
            {"ne", "ja", "ओके, हुन्छ।", ""},
            {"ne", "ja", "मलाई सघाउनुहोस्।", "सघाउनुहोस्=手伝う"},
            {"ne", "ja", "घाउको पट्टी फेर्नुहोस्।", "पट्टी=包帯"},
            {"vi", "ja", "Y tá thay băng cho bác.", "thay băng=包帯を交換する"},
            {"vi", "ja", "Tí nữa tôi quay lại.", "Tí nữa=あとで"},
            {"vi", "ja", "Mai mốt bác khỏe thì về.", "Mai mốt=そのうち"},
            {"vi", "ja", "Ngày kia tôi nghỉ.", "Ngày kia=あさって"},
            {"vi", "ja", "Một ngày kia, có một người đến.", ""},
            // the medicine: not to stop it, not to miss it
            {"ja", "ne", "薬をやめないでください。", "やめないでください=नछोड्नुहोस्"},
            {"ne", "ja", "बीचमै औषधि नछोड्नुहोस्।", "औषधि नछोड्नुहोस्=薬をやめないでください"},
            {"ne", "ja", "औषधि खान छोड्नु हुँदैन।", "औषधि खान छोड्नु हुँदैन=薬をやめてはいけない"},
            {"ne", "ja", "औषधि नछुटाउनुहोस्।", "औषधि नछुटाउनुहोस्=薬を飲み忘れないでください"},
            {"ne", "ja", "आज औषधि खान छुट्यो।", "औषधि खान छुट्यो=薬を飲み忘れた"},
            {"ne", "ja", "घरमा औषधि छुट्यो।", ""},
            {"ne", "ja", "औषधि खानुहोस्।", ""},
            {"ne", "ja", "मलाई एक्लै नछोड्नुहोस्।", ""},
            {"vi", "ja", "Bác đừng tự ý bỏ thuốc.", "bỏ thuốc=薬をやめる"},
            {"vi", "ja", "Tôi bỏ thuốc lá rồi.", ""},
            {"vi", "ja", "Bác bỏ thuốc vào hộp nhé.", ""},
            {"vi", "ja", "Hôm qua tôi quên một liều.", "quên một liều=薬を飲み忘れる"},
            {"vi", "ja", "Nếu quên thì đừng uống bù nhé.", "uống bù=忘れた分をまとめて飲む"},
            {"vi", "ja", "Bác nhớ uống bù nước nhé.", ""},
            {"vi", "ja", "Tí nữa thì tôi ngã.", ""},
            {"vi", "ja", "Tôi nhỏ mắt ngày 3 lần.", "nhỏ mắt=目薬をさす"},
            {"vi", "ja", "Cho tôi thuốc nhỏ mắt.", "thuốc nhỏ mắt=目薬"},
            {"vi", "ja", "Thuốc nhỏ mắt nhỏ hai giọt.", "Thuốc nhỏ mắt=目薬"},
            {"vi", "ja", "Bác đừng cuống nhé.", "cuống=慌てる"},
            {"vi", "ja", "Tôi luống cuống quá.", "luống cuống=慌てる"},
            {"vi", "ja", "Cuống rốn của bé đã rụng.", ""},
            {"vi", "ja", "Đau cuống họng.", ""},
            {"vi", "ja", "Phơi khô những cuống hoa.", ""},
            {"ja", "ne", "私のいとこは看護師です。", "いとこ=कजिन"},
            {"ja", "ne", "いいとこですね。", ""},
            {"ja", "ne", "遠いとこからありがとう。", ""},
            // "pressure" and "sugar" are the blood's, but not at work or in the tea
            {"ne", "ja", "प्रेसरको औषधि खानुभयो?", "प्रेसरको औषधि=血圧の薬"},
            {"ne", "ja", "उहाँलाई हाई प्रेसर छ।", "हाई प्रेसर=高血圧"},
            {"ne", "ja", "प्रेसर घट्यो।", "प्रेसर=血圧"},
            {"ne", "ja", "कामको प्रेसर धेरै छ।", ""},
            {"ne", "ja", "मलाई प्रेसर नदिनुहोस्।", ""},
            {"ne", "ja", "सुगर कति छ?", "सुगर=血糖値"},
            {"ne", "ja", "उहाँलाई सुगर लागेको छ।", "सुगर लागेको=糖尿病"},
            {"ne", "ja", "चियामा सुगर हाल्नुहोस्।", ""},
            {"ne", "ja", "सुगरको बिरामी हुनुहुन्छ।", "सुगर=糖尿病"},
            {"ne", "ja", "आफूखुसी औषधि बन्द नगर्नुहोस्।", "आफूखुसी=勝手に"},
            // not yet, not "still not"
            {"ja", "ne", "まだ立たないでください。", "まだ=अहिले 立たないでください=नउठ्नुहोस्"},
            {"ja", "vi", "まだ食べないでね。", "まだ=lúc này"},
            {"ja", "ne", "まだ来ていません。", ""},
            {"ja", "ne", "まだ熱いので飲まないでください。", "飲まないでください=नपिउनुहोस्"},
            {"ja", "ne", "お嫁さんが来ました。", "お嫁さん=बुहारी"},
            {"ja", "vi", "お嫁さんに電話します。", "お嫁さん=con dâu"},
            {"ja", "ne", "お嫁さんになりたいです。", ""},
            {"ja", "ne", "主人が迎えに来ます。", "主人=श्रीमान"},
            {"ja", "ne", "犬は主人を待っています。", ""},
            {"ja", "ne", "女主人が出てきました。", ""},
            {"ja", "ne", "点滴の管が外れています。", "点滴の管=सलाइनको पाइप"},
            {"ja", "ne", "鼻の管に触りました。", "管=पाइप"},
            {"ja", "ne", "血管とレーザー管を管理します。", ""},
            {"vi", "ja", "Con cả của tôi ở Việt Nam.", "Con cả=一番上の子"},
            {"vi", "ja", "Con cả ngày không ăn.", ""},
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
