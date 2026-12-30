package nie.translator.rtranslator.jane;

import java.util.Collections;
import java.util.List;

/** Plain Java, run by the release workflow: magi.508 right translations the check stopped, and wrong ones it must still stop */
public class SameMeaningTest {
    static int failures = 0;

    static void check(boolean jaNe, String src, String out, TranslationValidator.Kind want) {
        List<TranslationValidator.Issue> issues = jaNe ? TranslationValidator.validateJaToNe(src, out, Collections.emptyList()) : TranslationValidator.validateNeToJa(src, out);
        boolean hard = false, found = false;
        for (TranslationValidator.Issue i : issues) {
            hard |= i.hard;
            found |= i.hard && i.kind == want;
        }
        boolean ok = want == null ? !hard : found;
        System.out.println((ok ? "ok   " : "FAIL ") + src + " -> " + out + " " + issues);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        String[][] right = {
                {"いつでも構いません", "जुनसुकै समय ठिक छ"},
                {"窓が開いてないですね。", "झ्याल बन्द भएको छ।"},
                {"違うと思ったことは遠慮しないで教えてください", "फरक लागेको कुरा नहिचकिचाई भन्नुहोस्"},
                {"怒らないので正直に言ってください", "म रिसाउँदिन, इमानदारीपूर्वक भन्नुहोस्"},
                {"痛いところがないか聞いてください", "कतै दुखेको छ कि भनेर सोध्नुहोस्"},
                {"寒くないですか", "जाडो भएको छ?"},
                {"ご迷惑をおかけしました", "दुख दिएकोमा माफ गर्नुहोला"},
                {"お騒がせしました", "हल्लाखल्ला गरेकोमा माफ गर्नुहोला"},
                {"次の勉強会の資料、もう確認した？", "अर्को अध्ययन बैठकको कागजात हेरिसक्यौ?"},
                {"カードでお願いします", "म कार्डबाट तिर्छु"},
        };
        for (String[] t : right) check(true, t[0], t[1], null);
        String[][] rightNe = {
                {"घरमा फर्कन नसक्ने हुँदा गाह्रो हुन्छ है।", "家に帰れなくなったら、大変ですね。"},
                {"मन पर्ने खाना र मन नपर्ने खाना निश्चय गर्नुपर्छ।", "食べ物の好みを確認します。"},
                {"रिंगटा त लागेको छैन नि?", "めまいはないですか？"},
                {"आज पनि ज्वरो वा स्वास्थ्यमा परिवर्तन छैन, शान्तपूर्वक बस्नुभएको छ।", "本日も熱や体調の変化はなく、穏やかに過ごされていますよ。"},
                {"जापानी इन्सेफलाइटिस", "日本脳炎"},
        };
        for (String[] t : rightNe) check(false, t[0], t[1], null);
        // magi.512: なく and なし after a noun
        String[][] none = {
                {"हिजोदेखि परिवर्तन छैन, राम्ररी सुत्नुभयो।", "昨日から変わりなく、よく眠れました。"},
                {"हिजोदेखि परिवर्तन छैन, राम्ररी सुत्नुभयो।", "昨日から変わりもなく、よく眠れました。"},
                {"ज्वरो छैन, राम्ररी सुत्नुभयो।", "熱もなく、よく眠れました。"},
                {"ज्वरो छैन, राम्ररी सुत्नुभयो।", "熱なく、よく眠れました。"},
                {"दुखाइ छैन, हिँड्न सक्नुभयो।", "痛みなく、歩けました。"},
                {"दुखाइ छैन, हिँड्न सक्नुभयो।", "痛みはなく、歩けました。"},
                {"खाने मन छैन, आधा छोड्नुभयो।", "食欲がなく、半分残しました。"},
                {"असामान्य छैन, सकियो।", "異常なく、終わりました。"},
                {"कुनै समस्या छैन, सकियो।", "異常はなく、終わりました。"},
                {"समस्या छैन, खान सक्नुभयो।", "問題なく、食べられました。"},
                {"समस्या छैन, खान सक्नुभयो।", "問題なく食べられました。"},
                {"लड्नुभएको छैन।", "転倒なく、過ごされました。"},
                {"सर्केन, खानुभयो।", "むせなく食べました。"},
                {"दिसा भएको छैन, पेट फुलेको छ।", "便がなく、お腹が張っています。"},
                {"परिवर्तन छैन।", "変わりありません。"},
                {"नदुखी हिँड्न सक्नुभयो।", "痛みがなく歩けました。"},
                {"परिवर्तन छैन।", "変わりありません。"},
                {"परिवर्तन छैन।", "特に変わりはありません。"},
                {"शरीरको तापक्रम 36.5 डिग्री, असामान्य छैन।", "体温36.5度、異常なし。"},
                {"राति खोकी पनि लागेन, सुत्नुभयो।", "夜間、咳もなく眠られました。"},
                {"सहारा नलिई उठ्नुभयो।", "支えなしで立ち上がりました。"},
                {"नसोधिकन भित्र आउनुभयो।", "断りなしに入ってきました。"},
                {"शौचालय जान नपाउँदै पिसाब चुहियो।", "トイレに行けず漏らしてしまいました。"},
                {"राति सुत्न नसकेर थाक्नुभयो।", "夜眠れず疲れています。"},
        };
        for (String[] t : none) check(false, t[0], t[1], null);
        String[][] noneWrong = {
                {"अहिले आउँदैन।", "間もなく来ます。"},
                {"खानुभएन।", "少なく、食べました。"},
                {"ज्वरो छैन, राम्ररी सुत्नुभयो।", "熱があり、よく眠れました。"},
                {"समस्या छैन, खानुभयो।", "問題があり、食べました。"},
                {"ज्वरो छैन, दुखाइ छैन।", "熱はなく、痛みがあります。"},
                {"ज्वरो छैन, औषधि नखानुहोस्।", "熱がなくなりました。"},
                {"दुखाइ छैन, औषधि खानुभएन।", "痛みなく、薬を飲みました。"},
                {"सहारा नलिई नउठ्नुहोस्।", "支えなしで立ち上がってください。"},
                {"सहारा नलिई उठ्नुभयो।", "支えてもらって立ち上がりました。"},
                {"औषधि नखाई सुत्नुभयो।", "とりあえず薬を飲んで寝ました。"},
                {"औषधि नखाई सुत्नुभयो।", "絶えず薬を飲んで寝ました。"},
        };
        for (String[] t : noneWrong) check(false, t[0], t[1], TranslationValidator.Kind.NEGATION_LOST);
        // the phrase covers its own negation only
        TranslationValidator.Kind neg = TranslationValidator.Kind.NEGATION_LOST;
        check(true, "いつでも構いませんが、薬は飲まないでください。", "जुनसुकै समय ठिक छ, तर औषधि खानुहोस्।", neg);
        check(true, "遠慮しないで言ってください。一人で立たないでください。", "नहिचकिचाई भन्नुहोस्। एक्लै उठ्नुहोस्।", neg);
        check(true, "痛くないか聞いてください。薬は飲ませないでください。", "दुखेको छ कि भनेर सोध्नुहोस्। औषधि खुवाउनुहोस्।", neg);
        check(true, "窓が開いてないですね。", "झ्याल खुला छ।", neg);
        check(true, "元気がないです。", "स्वस्थ हुनुहुन्छ।", neg);
        check(true, "ご飯を食べました。", "भात खान्छु।", TranslationValidator.Kind.PAST_LOST);
        check(true, "食事はほとんど残していました。", "खाना धेरैजसो बाँकी रहेछ।", null);
        // magi.524: "must not" answers a request not to; a second negation and "he does not" do not
        check(true, "入浴しないでください。", "आज नुहाउनु हुँदैन।", null);
        check(true, "このボタンは押さないでください。", "यो बटन थिच्नु हुँदैन।", null);
        check(true, "外に出ないでください。", "बाहिर निस्कनु हुँदैन।", null);
        check(true, "ここで寝ないでください。", "यहाँ निदाउनु हुँदैन।", null);
        check(true, "窓を開けないでください。", "झ्याल नखोल्नु हुँदैन।", TranslationValidator.Kind.REQUEST_LOST);
        check(true, "窓を閉めないでください。", "झ्याल नबन्द गर्नु हुँदैन।", TranslationValidator.Kind.REQUEST_LOST);
        check(true, "入浴してください。", "नुहाउनु हुँदैन।", TranslationValidator.Kind.REQUEST_LOST);
        check(true, "窓を開けないでください。", "उहाँ झ्याल खोल्नुहुन्न।", TranslationValidator.Kind.REQUEST_LOST);
        check(true, "水をお願いします。", "म पानी पिउँछु।", TranslationValidator.Kind.REQUEST_LOST);
        check(false, "खान नसक्नु स्वाभाविक परिवर्तन हो, जबरजस्ती नखुवाउनुहोस् है।", "食べられなくなるのは自然なこと。無理に食べさせて。", neg);
        check(false, "म औषधि खाँदिन।", "私は薬を飲みます。", neg);
        check(false, "रिंगटा त लागेको छैन नि?", "めまいがします。", neg);
        if (TranslationValidator.neHasNegation("तीन दिन") || TranslationValidator.neHasNegation("जन्मदिन") || TranslationValidator.neHasNegation("सलाउद्दिन")) { failures++; System.out.println("FAIL a day or a name is no negation"); }
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
