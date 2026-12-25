package nie.translator.rtranslator.jane;

/** the tone of a Nepali / Vietnamese sentence in its Japanese, and the endings the model misread (plain Java, run by the release workflow) */
public class JaToneTest {
    static int failures = 0;

    static void eq(String want, String got) {
        boolean ok = want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + got + (ok ? "" : "  (want " + want + ")"));
        if (!ok) failures++;
    }

    static void ne(String source, String ja, String want) { eq(want, JaTone.fit(source, "ne", ja)); }
    static void vi(String source, String ja, String want) { eq(want, JaTone.fit(source, "vi", ja)); }
    static void plain(String polite, String want) { eq(want, String.valueOf(JaTone.plain(polite))); }

    public static void main(String[] args) {
        closingWords();
        closeSpeech();
        plainForms();
        sources();
        dialect();
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }

    /** है, nhé -> ね; नि, không ... đâu -> よ; the です / ます stays */
    static void closingWords() {
        ne("भात खानुहोस् है।", "ご飯を食べてください。", "ご飯を食べてくださいね。");
        ne("म भोलि आउँदिनँ नि।", "明日は来ません。", "明日は来ませんよ。");
        ne("म पानी खान्छु है।", "水を飲みますね。", "水を飲みますね。");
        ne("आज जाडो छ है?", "今日は寒いですか？", "今日は寒いですか？");   // a question stays one
        vi("Uống nước nhé.", "お水を飲んでください。", "お水を飲んでくださいね。");
        vi("Tôi không uống đâu.", "飲みません。", "飲みませんよ。");
        vi("Nhà vệ sinh ở đâu", "トイレはどこですか。", "トイレはどこですか。");
        vi("Cảm ơn em nhiều nha.", "ありがとうございました。", "ありがとうございました。");
        // two sentences: the word belongs to its own
        vi("Bác nằm xuống nhé. Tôi đo huyết áp.", "横になってください。血圧を測ります。", "横になってくださいね。血圧を測ります。");
        vi("Uống nước.", "水を飲んでください。", "水を飲んでください。");
    }

    /** plain Japanese only where the source shows it, and nothing in it is polite */
    static void closeSpeech() {
        ne("तिमी दुई चक्की औषधि खाऊ है।", "お薬を2錠飲んでください。", "お薬を2錠飲んでね。");
        ne("औषधि खायौ?", "薬は飲みましたか。", "薬は飲んだ？");
        ne("औषधि खानुभयो?", "薬は飲みましたか。", "薬は飲みましたか。");
        ne("पानी नखाऊ।", "水を飲まないでください。", "水を飲まないで。");
        ne("हजुर, तिमी भन्नुहोस् है।", "教えてください。", "教えてくださいね。");
        vi("Tớ không đau đâu.", "痛くありません。", "痛くないよ。");
        vi("Cậu ăn cơm chưa?", "ご飯はもう食べましたか。", "ご飯はもう食べた？");
        vi("Bác uống nước chưa?", "お水は飲みましたか。", "お水は飲みましたか。");
        vi("Chân mày bị rách.", "眉が切れました。", "眉が切れました。");   // mày here is the eyebrow
        // an ending not in the tables: all of it stays polite
        vi("Cậu ngồi đi. Bà đến.", "座ってください。おばあさんがいらっしゃいます。", "座ってください。おばあさんがいらっしゃいます。");
    }

    static void plainForms() {
        plain("食事ができません。", "食事ができない。");
        plain("今日は来ませんでした。", "今日は来なかった。");
        plain("ここに来ますか。", "ここに来る？");
        plain("人がたくさんいます。", "人がたくさんいる。");
        plain("電話します。", "電話する。");
        plain("少し話しましょう。", "少し話そう。");
        plain("手伝いましょうか。", "手伝おうか。");
        plain("着てみます。", "着てみる。");
        plain("トイレに行きました。", "トイレに行った。");
        plain("それは私のではありません。", "それは私のじゃない。");
        plain("血圧は120です。", "血圧は120だ。");
        plain("足が痛いです。", "足が痛い。");
        plain("部屋がきれいです。", "部屋がきれいだ。");
        plain("水が飲みたいです。", "水が飲みたい。");
        plain("水が飲みたいですか。", "水が飲みたい？");
        plain("手が冷たいです。", "手が冷たい。");
        plain("行ってみたいです。", "行ってみたい。");
        plain("家に帰りたいです。", "家に帰りたい。");
        plain("一緒に楽しみたいです。", "一緒に楽しみたい。");
        plain("風邪みたいです。", "風邪みたいだ。");
        plain("お休みみたいです。", "お休みみたいだ。");
        plain("起きてください！", "起きて！");
        plain("薬を飲まなければなりません。", "薬を飲まないといけない。");
        plain("もう寝た。", "もう寝た。");
        plain("召し上がりますか。", "null");
        plain("お薬は飲まれましたか。", "null");
        plain("寒いですが、出かけます。", "null");
    }

    /** what the model misread, put into a form it reads right */
    static void sources() {
        eq("पानी खानुहोस् है।", SourceWords.ne("पानी खाऊ है।"));
        eq("पानी खाऊ कि?", SourceWords.ne("पानी खाऊ कि?"));
        eq("पानी खान मन छ।", SourceWords.ne("पानी खान मन छ के।"));
        eq("यो के हो?", SourceWords.ne("यो के हो?"));
        eq("म धेरै थाकेँ।", SourceWords.ne("थकाइले मरेँ।"));
        eq("मेरो बुबा रोगले मरे।", SourceWords.ne("मेरो बुबा रोगले मरे।"));
        eq("Chúng ta uống nước đi.", SourceWords.vi("Mình uống nước đi."));
        eq("Mình ăn được không?", SourceWords.vi("Mình ăn được không?"));
        eq("Giật cả mình!", SourceWords.vi("Hết hồn luôn!"));
        eq("Trời ơi, đau quá.", SourceWords.vi("Trời ơi, đau quá đi."));
    }

    /** Kansai endings: what one does or does not do, never a request or a ban */
    static void dialect() {
        eq("水を飲むよ。", ShinshuDialect.toStandard("水を飲むで。"));
        eq("薬は飲まないよ。", ShinshuDialect.toStandard("薬は飲まへんで。"));
        eq("昨日は眠れなかった。", ShinshuDialect.toStandard("昨日は眠れへんかった。"));
        eq("今日は来ないよ。", ShinshuDialect.toStandard("今日は来えへん。"));
        eq("薬を飲ませないよ。", ShinshuDialect.toStandard("薬を飲ませへんで。"));
        eq("昨日は食べさせなかった。", ShinshuDialect.toStandard("昨日は食べさせへんかった。"));
        eq("一人では行かせないよ。", ShinshuDialect.toStandard("一人では行かせへん。"));
        eq("うまく話せないよ。", ShinshuDialect.toStandard("うまく話せへん。"));
        eq("心配しないよ。", ShinshuDialect.toStandard("心配せえへんで。"));
        eq("今日は入浴しない。", ShinshuDialect.toStandard("今日は入浴せえへん。"));
        eq("होसै गयो।", SourceWords.ne("होसै गयो।"));   // may be somebody who lost consciousness, not "I was startled"
        eq("म त झस्किएँ।", SourceWords.ne("सातो गयो।"));
        eq("痛くないよ。", ShinshuDialect.toStandard("痛くないで。"));
        eq("水を飲まないで。", ShinshuDialect.toStandard("水を飲まないで。"));
        eq("ゆっくり食べてね。", ShinshuDialect.toStandard("ゆっくり食べてや。"));
        eq("走ったらだめだよ。", ShinshuDialect.toStandard("走ったらあかんで。"));
        eq("車で。", ShinshuDialect.toStandard("車で。"));
        eq("二つで。", ShinshuDialect.toStandard("二つで。"));
        eq("部屋で。", ShinshuDialect.toStandard("部屋で。"));
        eq("大変。", ShinshuDialect.toStandard("大変。"));
    }
}
