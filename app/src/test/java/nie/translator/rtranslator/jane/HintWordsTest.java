package nie.translator.rtranslator.jane;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Plain Java, run by the release workflow: the hints for everyday words the model does not know (HintWords) */
public class HintWordsTest {
    static int failures = 0;

    static void eq(String got, String want, String what) {
        boolean ok = java.util.Objects.equals(want, got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failures++;
    }

    static String hints(String src, String tgt, String text) {
        StringBuilder b = new StringBuilder();
        for (Glossary.Term t : HintWords.add(src, tgt, text, new ArrayList<>())) b.append(b.length() > 0 ? " " : "").append(t.source).append('=').append(t.target);
        return b.toString();
    }

    /** every line of the list: six columns, the right script in each, no spelling twice in one direction */
    static void list() throws java.io.IOException {
        int lines = 0;
        Set<String> seen = new HashSet<>();
        List<String> bad = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(HintWords.class.getResourceAsStream("/jane/hint_words.tsv"), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isEmpty() || line.startsWith("#")) continue;
                lines++;
                String[] c = line.split("\t", -1);
                if (c.length != 6) { bad.add(line); continue; }
                boolean ok = !UserDictionary.hasDevanagari(c[0] + c[2] + c[3] + c[5]);
                for (int k : new int[]{1, 4}) for (String f : c[k].split("\\|")) ok &= f.equals("-") || UserDictionary.hasDevanagari(f);
                // spellings need a translation, and a translation needs spellings
                ok &= c[0].equals("-") == (c[1].equals("-") && c[2].equals("-"));
                ok &= c[3].equals("-") == (c[4].equals("-") && c[5].equals("-"));
                for (int k : new int[]{0, 4, 5}) for (String f : c[k].split("\\|"))
                    ok &= f.equals("-") || (!f.trim().isEmpty() && f.equals(f.trim()) && seen.add(k + f));
                // a one-syllable Vietnamese word and a two-kana Japanese word are parts of too many other words
                for (String f : c[0].split("\\|")) ok &= !f.matches("[ぁ-ん]{1,2}");
                if (!ok) bad.add(line);
            }
        }
        eq(bad.toString(), "[]", "the list is well formed");
        eq(String.valueOf(lines > 50), "true", "lines: " + lines);
    }

    public static void main(String[] args) throws Exception {
        list();
        String[][] terms = {
            {"ja", "ne", "歯ぐきが腫れて、松葉杖が必要です。", "歯ぐき=गिजा 松葉杖=बैसाखी"},
            {"ja", "vi", "歯茎から血が出ます。", "歯茎=nướu"},
            // emergencies that came out wrong (12-27): vomited as "swallowed", collapsed below the stairs as "lying in bed", stop the drip
            {"ja", "ne", "食べたものを全部吐いて、お腹が固く張っています。", "たものを全部吐い=बान्ता गरेर"},
            {"ja", "ne", "階段の下で倒れていて、呼んでも目を開けません。", "階段=सिँढी 下で倒れていて=भुइँमा ढलेको अवस्थामा"},
            {"ja", "vi", "先生が看護師に、点滴を止めるよう言いました。", "点滴を止め=ngừng truyền dịch"},
            {"ja", "ne", "吐いたものが気管に入った可能性があります。", "気管に入った可能性=श्वासनलीमा पसेको हुन सक्छ"},
            {"ja", "ne", "薬が肺に入った可能性があります。", "肺に入った可能性=फोक्सोमा पसेको हुन सक्छ"},
            {"ja", "ne", "お風呂に入った可能性があります。", ""},
            {"ja", "ne", "息を吐いて、力を抜いてください。", ""},
            {"ne", "ja", "नाइटो दुख्छ।", "नाइटो=おへそ"},
            // symptoms and things of care the model did not know (12-25)
            {"ja", "ne", "利用者さんの結膜炎を看護師に見せました。", "結膜炎=आँखा पाक्ने रोग"},
            {"ja", "ne", "いぼ痔が痛いです。", "いぼ痔=अर्श"}, {"ja", "ne", "宝くじを買いました。", ""}, {"ja", "ne", "くしゃみが出ます。", ""},
            {"ja", "vi", "ピンセットと三角巾を取ってください。", "ピンセット=nhíp 三角巾=băng tam giác"},
            {"vi", "ja", "Bé bị vàng da sau khi sinh.", "vàng da=黄疸"}, {"vi", "ja", "Mắt cá này còn tươi.", ""}, {"vi", "ja", "Tôi mua một cái gối bông gòn.", ""},
            {"ja", "ne", "祖父は腰が曲がっています。", "腰が曲がっています=कम्मर कुप्रिने"}, {"ja", "ne", "腰が曲がらないので、座れません。", "腰が曲がらない=कम्मर झुकाउन नसकिने"},
            {"ja", "vi", "廊下で尻もちをつきました。", "尻もち=ngã ngồi"}, {"vi", "ja", "Tôi cần thuốc hạ sốt.", ""}, {"ja", "ne", "腰が曲がりません。", "腰が曲がりません=कम्मर झुकाउन नसकिने"}, {"ja", "vi", "腰が曲がりません。", "腰が曲がりません=không thể cúi người"}, {"ja", "vi", "腰が曲がりにくいです。", ""}, {"ja", "ne", "腰が曲がっていません。", ""},
            // a joint that does not bend: not hunched, not a little, not a corner to turn at, not "so that it does not bend"
            {"ja", "vi", "右の膝が曲がらなくて、立てません。", "膝が曲がらなくて=không thể gập đầu gối"},
            {"ja", "ne", "膝が曲がらないように支えてください。", ""}, {"ja", "vi", "膝が曲がりました。", ""}, {"ja", "ne", "車が曲がりません。", ""},
            {"ja", "vi", "膝を曲げてください。", "膝を曲げ=gập đầu gối"},
            {"ja", "ne", "ろれつが回っています。", ""}, {"ja", "vi", "ろれつが回っているので、大丈夫です。", ""}, {"ja", "ne", "ろれつが回っていません。", "ろれつが回っていません=बोली लरबरिने"},
            {"vi", "ja", "Đây là bệnh dịch truyền nhiễm.", "dịch truyền nhiễm=感染症"}, {"vi", "ja", "Hãy thay dịch truyền.", "dịch truyền=点滴"}, {"vi", "ja", "Tôi mặc áo màu vàng da cam.", ""},
            {"vi", "ja", "Bé đã hạ sốt rồi.", "hạ sốt rồi=熱が下がった"},
            {"ne", "ja", "उहाँको नाडी बीचमा छुट्छ।", "नाडी बीचमा छुट्छ=脈が飛ぶ"},
            {"ne", "ja", "एक चिम्टी नुन हाल्नुहोस्।", ""}, {"ne", "ja", "काखीमा थर्मोमिटर राख्नुहोस्।", "काखी=わきの下"},
            {"ne", "ja", "पैतालामा चोट लाग्यो।", "पैताला=足の裏"},
            {"vi", "ja", "Tôi bị đau đùi.", "đùi=太もも"},
            {"vi", "ja", "Lên nhà gái lúc 9 giờ.", "nhà gái=新婦側"}, {"vi", "ja", "Dịch truyền nhiễm đang lan.", "Dịch truyền nhiễm=感染症"}, {"vi", "ja", "Dịch truyền hết rồi.", "Dịch truyền=点滴"}, {"vi", "ja", "Ngủ dậy tóc bị vểnh lên.", "tóc bị vểnh=髪がはねる"},
            // a time word in front is another word, 椅子 in 車椅子 is not a word of its own
            {"ja", "ne", "明日兄が来ます。", "兄=दाजु"},
            {"ja", "ne", "曾祖母の話です。", ""},
            {"ja", "ne", "ボーナスが出ました。フォークリフトの免許です。", "フォークリフト=फोर्कलिफ्ट"},
            // one kanji with さん is a name
            {"ja", "ne", "桃さんが桃を食べました。", "桃=आरु"},
            {"ja", "ne", "アリさんの部屋にアリがいます。", "アリ=कमिला"},
            {"ja", "ne", "桃ちゃんは元気です。", ""},
            // the longer word: the eardrum, Mongolia, a chicken leg
            {"ne", "ja", "कानको पर्दा दुख्छ।", "कानको पर्दा=鼓膜"},
            {"vi", "ja", "Tôi đến từ Mông Cổ.", "Mông Cổ=モンゴル"},
            {"ja", "ne", "妻の姉と兄が来ました。", "妻の姉=जेठी सासू 兄=दाजु"},
            {"vi", "ja", "Chiếc ô tô màu đỏ và chiếc ô màu xanh.", "Chiếc ô tô=車 chiếc ô=傘"},
            // asked not to do it; 飲まないで寝た is "without drinking"
            {"ja", "ne", "水を飲まないでください。", "飲まないでください=नपिउनुहोस्"},
            {"ja", "ne", "この薬は飲まないでね。", "薬は飲まないで=औषधि नखानुहोस्"},
            {"ja", "ne", "何も飲まないで寝ました。", ""},
            {"ja", "ne", "お風呂に入らないでください。", "お風呂に入らないでください=नुहाउनु हुँदैन"},
            {"ja", "ne", "事故を起こさないで。", "事故を起こさないで=दुर्घटना नगर्नुहोस्"},
            // the family
            {"ne", "ja", "मेरो मामा आउनुभयो।", "मामा=おじさん"},
            {"ne", "ja", "भाउजूलाई फोन गर्नुहोस्।", "भाउजू=義理の姉"},
            {"ne", "ja", "बाजेको कोठामा लोग्ने मान्छे छ।", "बाजे=おじいさん लोग्ने मान्छे=男の人"},
            {"vi", "ja", "Hôm qua thím tôi gọi điện đến.", "thím tôi=おば"},
            {"ja", "ne", "おばさんが来ます。", "おばさん=काकी"},
            {"ja", "ne", "この映画の主人公は看護師です。", ""},
            {"ja", "ne", "ひげをそりましょう。", "ひげを=दाह्री"},
            {"ja", "ne", "知らないおじさんが来ました。", "おじさん=काका"},
            {"ja", "ne", "痛みを伴うけいれんです。", "けいれん=काँप्ने दौरा"},
            {"ja", "ne", "いいすね。", ""},
            //magi.433: a hiragana word is not read inside a longer hiragana word, but is before a particle or ending
            {"ja", "ne", "しらみつぶしに探しました。", ""}, {"ja", "ne", "もやしました。", ""}, {"ja", "ne", "ねんざいです。", ""},
            {"ja", "ne", "もやしを買った。しらみがいる。ねんざした。", "もやし=भटमासको टुसा しらみ=जुम्रा ねんざ=मर्केको चोट"},
            {"ja", "ne", "ひやかんしてください。", ""},
            //magi.433 review: the polite past and other endings still read the word
            {"ja", "ne", "足をねんざしました。", "ねんざ=मर्केको चोट"}, {"ja", "ne", "もやしなら安いです。", "もやし=भटमासको टुसा"},
            {"ja", "ne", "やかんが熱いです。", "やかん=किटली"},
            //magi.433: the old tone placement is the same word, măng in áo măng tô is not the bamboo shoot
            {"vi", "ja", "Cái bình thuỷ ở đâu?", "bình thuỷ=魔法瓶"},
            {"vi", "ja", "Tôi mặc áo măng tô.", ""},
            {"vi", "ja", "Tôi ăn măng.", "măng=たけのこ"},
            {"vi", "ja", "Tôi ăn măng cụt.", "măng cụt=マンゴスチン"},
            // words of an emergency, illnesses and treatments
            {"ja", "ne", "救急車を呼んでください。", "救急車=एम्बुलेन्स"}, {"ja", "ne", "最近息切れが多いです。", "息切れ=सास फुल्ने"}, {"ja", "ne", "時々幻覚があります。", "幻覚=मतिभ्रम"},
            {"ja", "ne", "人工呼吸器を使います。", "人工呼吸器=भेन्टिलेटर"}, {"ja", "vi", "人工呼吸をします。", "人工呼吸=hô hấp nhân tạo"}, {"ja", "vi", "地震です！", "地震=động đất"},
            {"ja", "ne", "人工透析を受けます。", "人工透析=डायलाइसिस"}, {"ja", "ne", "肺炎球菌の話です。", ""},
            {"ne", "ja", "बुबालाई टीबी भएको छ।", "टीबी=結核"}, {"ne", "ja", "डेंगु ज्वरो आयो।", "डेंगु ज्वरो=デング熱"}, {"ne", "ja", "भुइँचालो आयो!", "भुइँचालो=地震"},
            {"vi", "ja", "Bà đi chạy thận.", "chạy thận=透析"}, {"vi", "ja", "Ông bị sốc phản vệ.", "sốc phản vệ=アナフィラキシーショック"}, {"vi", "ja", "Cháu bị thuỷ đậu.", "thuỷ đậu=水ぼうそう"},
            // months of the Nepali calendar (फागुन १५ गते came back as "May 15"), words lost in short sentences
            {"ne", "ja", "फागुन १५ गते बिहे छ।", "फागुन=ファグン月"}, {"ne", "ja", "अर्को कात्तिकमा घर जान्छु।", "कात्तिक=カルティク月"}, {"ne", "ja", "पुस्तक पढ्छु।", ""},
            {"ne", "ja", "बाहुलामा हात छिराउनुहोस्।", "बाहुला=袖"}, {"ne", "ja", "एक्कासि रिंगटा लाग्यो।", "एक्कासि=急に"}, {"ne", "ja", "डाक्टरको पुर्जी ल्याउनुभयो?", "डाक्टरको पुर्जी=処方箋"},
            {"vi", "ja", "Thay tã quần cho ông nhé.", "tã quần=パンツ式おむつ"}, {"vi", "ja", "Tã dán ở đâu?", "Tã dán=テープ式おむつ"},
            // care equipment (12-31): a nebulizer read as an injection of an anaesthetic, a bedpan as a bed cover and a tray, a razor as a saw and an eraser
            {"ne", "ja", "पिसाबको झोला खाली गर्नुहोस्।", "पिसाबको झोला=尿バッグ"}, {"ne", "ja", "युरिन ब्याग खाली गर्नुहोस्।", "युरिन ब्याग=尿バッグ"},
            {"vi", "ja", "Hãy đổ túi nước tiểu.", "túi nước tiểu=尿バッグ"}, {"vi", "ja", "Túi nước tiểu đầy rồi.", "Túi nước tiểu=尿バッグ"}, {"ja", "ne", "尿バッグを空にしてください。", "尿バッグ=पिसाबको ब्याग"},
            {"ja", "vi", "尿バッグを空にしてください。", "尿バッグ=túi nước tiểu"}, {"ja", "ne", "蓄尿バッグがいっぱいです。", "蓄尿バッグ=पिसाबको ब्याग"}, {"ja", "vi", "蓄尿バッグがいっぱいです。", "蓄尿バッグ=túi nước tiểu"},
            {"ja", "vi", "尿バッグは膀胱より低い位置につるしてください。", "尿バッグ=túi nước tiểu 膀胱=bàng quang"}, {"ja", "ne", "尿バッグを床に置かないでください。", "尿バッグ=पिसाबको ब्याग 置かないでください=राख्नु हुँदैन"},
            {"ne", "ja", "नेबुलाइजर लगाउने समय भयो।", "नेबुलाइजर=吸入器"}, {"ne", "ja", "सक्सन मेसिन ल्याउनुहोस्।", "सक्सन मेसिन=吸引器"}, {"ne", "ja", "कफ सक्सन गरिदिनुहोस्।", "कफ=痰 सक्सन=吸引"},
            {"ne", "ja", "हावा भर्ने गद्दा बिग्रियो।", "हावा भर्ने गद्दा=エアマット"}, {"ne", "ja", "बेडप्यान ल्याइदिनुहोस्।", "बेडप्यान=差し込み便器"}, {"ne", "ja", "कोपरा ल्याउनुहोस्।", "कोपरा=差し込み便器"},
            {"ne", "ja", "थाली उठाउनुहोस्।", "थाली=お皿"}, {"ne", "ja", "नेलकटर दिनुहोस्।", "नेलकटर=爪切り"}, {"ne", "ja", "रेजर कहाँ छ?", "रेजर=かみそり"},
            {"ne", "ja", "सेन्सर म्याट बिछ्याउनुहोस्।", "सेन्सर म्याट=センサーマット"}, {"vi", "ja", "Ông chống gậy đi nhé.", "chống gậy=杖をつく"}, {"vi", "ja", "Để ghế bô cạnh giường.", "ghế bô=ポータブルトイレ"},
            {"vi", "ja", "Dao cạo ở đâu?", "Dao cạo=かみそり"}, {"vi", "ja", "Đẩy xe thuốc lại đây.", "xe thuốc=薬のカート"}, {"ja", "ne", "酸素ボンベが空になりました。", "酸素ボンベ=अक्सिजनको सिलिन्डर"},
            {"ja", "vi", "酸素ボンベが空になりました。", "酸素ボンベ=bình oxy"}, {"ja", "vi", "貼り薬を貼り替えてください。", "貼り薬=miếng dán thuốc"}, {"ja", "ne", "お膳を片付けてください。", "お膳=खानाको ट्रे"},
            {"ja", "vi", "お膳を片付けてください。", "お膳=khay cơm"}, {"ne", "ja", "नेबुलाइजर ल्याउनुहोस्।", "नेबुलाइजर=吸入器"}, {"ne", "ja", "हावा भर्ने गद्दामा हावा छैन।", "हावा भर्ने गद्दा=エアマット"},
            {"ne", "ja", "थाली कहाँ राखूँ?", "थाली=お皿"}, {"ne", "ja", "रेजरले दारी काट्नुहोस्।", "रेजर=かみそり"}, {"ne", "ja", "सेन्सर म्याट बिग्रियो।", "सेन्सर म्याट=センサーマット"},
            {"vi", "ja", "Bà chống gậy vào.", "chống gậy=杖をつく"}, {"vi", "ja", "Đỡ bà ngồi lên ghế bô nhé.", "ghế bô=ポータブルトイレ"}, {"vi", "ja", "Dao cạo để ở phòng tắm.", "Dao cạo=かみそり"},
            {"vi", "ja", "Đẩy xe thuốc sang phòng 205.", "xe thuốc=薬のカート"}, {"ja", "ne", "酸素ボンベの残りを確認してください。", "酸素ボンベ=अक्सिजनको सिलिन्डर"}, {"ja", "vi", "酸素ボンベの残りを確認してください。", "酸素ボンベ=bình oxy"},
            {"ja", "ne", "お膳を運んでください。", "お膳=खानाको ट्रे"}, {"ja", "vi", "お膳を運んでください。", "お膳=khay cơm"}, {"ja", "vi", "貼り薬を胸に貼ってください。", "貼り薬=miếng dán thuốc"}, {"ja", "vi", "くしを渡してください。", "くしを=lược"},
            {"ja", "ne", "体重計を渡してください。", "体重計=तौल नाप्ने मेसिन"}, {"ja", "vi", "体重計を渡してください。", "体重計=cái cân"}, {"ja", "vi", "ほうきを渡してください。", "ほうき=cây chổi"},
            {"ja", "ne", "体重計に乗ってください。", "体重計=तौल नाप्ने मेसिन"}, {"ja", "vi", "体重計に乗ってください。", "体重計=cái cân"}, {"ja", "vi", "くしで髪をとかしてください。", "くしで=lược"}, {"ne", "ja", "सक्सन गर्नुपर्छ।", "सक्सन=吸引"},
            {"ne", "ja", "नेलकटर कहाँ छ?", "नेलकटर=爪切り"}, {"ne", "ja", "उहाँको कफ धेरै छ।", "कफ=痰"}, {"ne", "ja", "कफ निस्कियो।", "कफ=痰"}, {"ne", "ja", "कफ थुक्नुहोस्।", "कफ=痰 थुक्नुहोस्=吐き出してください"},
            {"ja", "ne", "", ""},
            {"en", "ja", "a fork", ""},
        };
        for (String[] p : terms) eq(hints(p[0], p[1], p[2]), p[3], p[0] + ">" + p[1] + " " + p[2]);
        // the glossary's own entry for the same words is kept instead
        List<Glossary.Term> own = new ArrayList<>();
        own.add(Glossary.Term.hint("松葉杖", "बैसाखी लौरो"));
        eq(String.valueOf(HintWords.add("ja", "ne", "松葉杖です。", own) == own), "true", "the glossary's entry is kept");
        eq(String.valueOf(HintWords.add("ja", "ne", "今日は寒いです。", own) == own), "true", "no word: the same list");
        eq(FixedTerms.add("ja", "ne", "明後日、松葉杖を返します。", new ArrayList<>()).toString(), "[明後日=पर्सि?, 松葉杖=बैसाखी?]", "together with the fixed expressions");
        //magi.433: a glossary term in another case is the same span (Cái nạng = cái nạng), not given twice
        List<Glossary.Term> nang = new ArrayList<>();
        nang.add(Glossary.Term.hint("cái nạng", "松葉杖"));
        eq(String.valueOf(HintWords.add("vi", "ja", "Cái nạng bị gãy.", nang).size()), "1", "vi glossary term in another case");
        eq(HintWords.viTone("Hoà KHOẺ thuỷ quả"), "Hòa KHỎE thủy quả", "old tone placement");
        // a glossary term inside a longer word of the table gives way to that word; elsewhere in the sentence it stays
        List<Glossary.Term> inner = new ArrayList<>();
        inner.add(Glossary.Term.hint("体温", "शरीरको तापक्रम"));
        eq(HintWords.add("ja", "ne", "体温計です。", inner).toString(), "[体温計=थर्मोमिटर?]", "体温 inside 体温計");
        eq(HintWords.add("ja", "ne", "体温計で体温を測ります。", inner).toString(), "[体温=शरीरको तापक्रम?, 体温計=थर्मोमिटर?]", "体温 also on its own");
        eq(HintWords.add("ja", "ne", "体温を測ります。", inner).toString(), "[体温=शरीरको तापक्रम?]", "体温 on its own");
        eq(String.valueOf(inner.size()), "1", "the caller's list is left as it was");
        StringBuilder many = new StringBuilder();
        for (String w : new String[]{"松葉杖", "補聴器", "絆創膏", "綿棒", "毛布", "電球", "財布", "体温計", "救急箱", "太もも"}) many.append(w).append("、");
        eq(String.valueOf(HintWords.add("ja", "ne", many.toString(), null).size()), String.valueOf(HintWords.MAX), "no more than " + HintWords.MAX);
        // the app's own check lets the right translation pass: だれ in よだれ, 日本 in 昨日本屋, न- of the shin
        String[][] right = {
            {"これはよだれですか。", "यो र्‍याल हो?", "ne", ""}, {"これはだれですか。", "यो र्‍याल हो?", "ne", "WH_LOST"},
            {"नलिहाड दुख्छ।", "すねが痛いです。", "ja", ""}, {"नदुख्ने भयो।", "痛いです。", "ja", "NEGATION_LOST"},
            {"हिजो किताब पसल गएको थिएँ।", "昨日本屋に行きました。", "ja", ""}, {"जापानी रक्सी मन पर्छ।", "日本酒が好きです。", "ja", ""},
            {"हिजो किन्डरगार्टेन गएको थिएँ।", "昨日幼稚園に行きました。", "ja", ""}, {"हिजो पसल गएको थिएँ।", "昨日、日本に行きました。", "ja", "PLACE_ADDED"},
            //magi.433: 先 is not 先日: 留学先日本で is 日本
            {"म जापानमा पढ्छु।", "留学先日本で勉強します。", "ja", ""},
        };
        for (String[] r : right) {
            StringBuilder hard = new StringBuilder();
            for (TranslationValidator.Issue i : JaNeTranslator.validate(r[0], r[1], new ArrayList<>(), r[2])) if (i.hard) hard.append(i.kind);
            eq(hard.toString(), r[3], "check: " + r[0] + " -> " + r[1]);
        }
        System.setProperty("jane.hintWords", "false");
        eq(hints("ja", "ne", "松葉杖"), "", "hints off");
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
