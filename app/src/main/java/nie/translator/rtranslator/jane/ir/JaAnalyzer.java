package nie.translator.rtranslator.jane.ir;

import nie.translator.rtranslator.jane.Patterns;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import nie.translator.rtranslator.jane.text.KanjiNumber;
import nie.translator.rtranslator.jane.text.Numbers;

/**
 * Japanese Stage 1 analyzer: rules over the surface string, no morphological analyzer yet.
 * Kept separate from NeAnalyzer on purpose (SPEC v2 part 2, 2.1): no rule is shared between languages.
 */
public final class JaAnalyzer {
    private JaAnalyzer() {}

    // --- negation (predicate level). Adjectives that merely end in ない are excluded.
    static final Pattern NEG = Patterns.of(
            "(ない|なかった|なくて|ないで|ません|ませんでした|(?:では|じゃ)なく|(?<=[ぁ-ん一-龯])ず(?=[、。に]|$)|(?<=[さかがたばまらわな])ず(?=[一-龯そすこあ])|ぬ(?=[、。]|$))");
    // adjectives / idioms that end in ない but are not a negated predicate;
    // apology / obligation / conjecture / invitation are not negation either
    static final Pattern NOT_NEGATION = Patterns.of(
            "((?:少|すく|危|あぶ|切|せつ|だらし|つまら|くだら|もったい|勿体|仕方が?|しかたが?|間違い|違い|半端|きた|おさ|はか|儚|ぎこち|情け|なさけ|頼り|たより|物足り|もの足り|ものたり|申し訳|申しわけ|そっけ|素っ気|あどけ|あっけ|呆気|味気|あじけ)な(?:い|く|かっ|さ|け)|汚い|幼い|ない形|必ず|死ぬ|欠かせ(?:ない|ません)|しか[^。！？、]{0,12}?(?:ない|ません|ず|なかっ)|なきゃなり(?:ません|ない)|(?:よく|いいんじゃ)ない(?=？|\\?|。?$)|欠かさ(?:ず|ない)|すみません|すいません|申し訳(あり|ござい)ません|かもしれ(ない|ません|なく|なかっ)|なければ(なら|なり|いけ)(ない|ません)|なくては(なら|なり|いけ)(ない|ません)|ないと(いけ|だめ|ダメ)(ない|ません|なく|なかっ)?|ませんか(?!ら)|(?:じゃ|では)ない(?:です|でしょう)?か(?!も)|ないか(?=[、]?[^。！？]{0,16}?(?:確認|見|観察|チェック|調べ|伸ばし|直し|点検|検査|測))|ないうちに|手が離せ(?:ない|ません)|変わり(?:は)?(?:ない|ありません)|(?<![一-龯])まず|はず|ずつ|ずっと|(?:し)?なきゃ(?:いけ|なら)(?:ない|ません)|ないかどうか|なくちゃ(?:いけ|なら|だめ|ダメ)(?:ない|ません)?|なくはない|ないわけには(?:いか|行か)(?:ない|ず|ん)|ないと(?=[ねな]?[。！]?$|ね)|なかったか(?=[、]?[^。！？]{0,16}?(?:どうか|確認|見|調べ|点検|チェック|測))|ないか(?=[、]?考え)|(?:いただけ|もらえ|くれ)ない(?:(?:でしょうか|ですか|か)(?=[?？。]|$)|(?=[?？]))|ない(?:ですか|でしょうか|の|かな|か)?(?=[?？])|とりあえず|相変わらず|何となく|なんとなく|間もなく|まもなく|遠慮なく|限りなく|(?:少|すく)なからず|ないがしろ)");
    /**
     * 〜くない? / 〜じゃない? / 〜ではない? asks for agreement (こんな早くない? = this is early, isn't it), like the
     * Nepali tag question …होइन र?, which is not read as negation either (device: NEGATION_LOST on a right translation)
     */
    static final Pattern CONFIRM_QUESTION = Patterns.of("(く|じゃ|では|でわ)ない(?:ですか|でしょうか|の|かな|よね|か)?(?=[?？])");
    static final Pattern QUESTION = Patterns.of("(か[。？]?$|？|\\?)");

    /** stated question words; 何か / 誰も / いつも (indefinites) excluded */
    private static final Object[][] WH = {
            {WhConcept.TIME_OCLOCK, Patterns.of("何時(?![間代])")},
            {WhConcept.COUNT_PERSON, Patterns.of("何人(?!分も(?![らっりどうちとつ]))")},
            {WhConcept.PRICE, Patterns.of("いくら")},
            {WhConcept.WHO, Patterns.of("(?:誰|(?<!よ)だれ|どなた)(?![かも])")},
            {WhConcept.WHERE, Patterns.of("どこ(?![かも])(?!の[^。？?]{0,8}でも)")},
            {WhConcept.WHEN, Patterns.of("いつ(?![かも])(?![^。？?]{0,10}ても)")},
            {WhConcept.WHY, Patterns.of("(?:なぜ|どうして(?!も|い|る)|なんで(?!す|しょう))")},
            {WhConcept.HOW, Patterns.of("(?:どうやって|どのように|どうすれば)")},
            {WhConcept.WHICH, Patterns.of("(?:どれ|(?<![なほ])どの(?!よう|くらい|ぐらい|位)|どちら|どっち)(?![かも])")},
    };
    /** Japanese forms that can render a Nepali question word. For कति a bare 何 is not enough
     *  (これは何ですか for यो कति हो? is the nj04 error): it needs いくら / いくつ / どれくらい or 何 + counter. */
    private static final Object[][] WH_COVER = {
            {WhConcept.QUANTITY, Patterns.of("いくら|幾ら|いくつ|幾つ|どれ(くらい|ぐらい|位)|どの(くらい|ぐらい|位)|何[人個歳回時日本枚台度分秒年月週円階番件杯匹冊着名]|なん(にん|こ|さい|かい|じ|にち|ぼん|まい|だい|ど|ぷん|ふん|ねん)|何(?:センチ|ミリ|割|か月|ヶ月|カ月|キロ|グラム|メートル|リットル)|どれだけ|量")},
            {WhConcept.WHY, Patterns.of("なぜ|何故|どうして|なんで|何で|理由")},
            {WhConcept.WHERE, Patterns.of("どこ|何処|どちら|どっち")},
            {WhConcept.WHEN, Patterns.of("いつ|何時|何日|何曜|タイミング")},
            {WhConcept.HOW, Patterns.of("どう|どのよう|どうやって|如何|何と|なんて|どんな|方[、。はをが]")},
            {WhConcept.WHO, Patterns.of("誰|だれ|どなた|どちら様|どの方")},
            {WhConcept.WHICH, Patterns.of("どれ|(?<![なほ])どの|どちら|どっち|何|どこ|どう")},
    };

    // なきゃ / なくちゃ before a negative past in the same sentence is a condition (行かなきゃ会えなかった = had I not gone,
    // I could not have met), not "must"; なきゃいけなかった stays "had to"
    static final Pattern OBLIGATION = Patterns.of("(なければ(なら|なり|いけ)|なくては(なら|なり|いけ)|ないと(いけ|だめ|ダメ)|(?:なきゃ|なくちゃ)(?:(?=いけ|だめ|ダメ|なら|なり)|(?![^。！？!?]{0,24}なかった))|べき)");
    static final Pattern REQUEST = Patterns.of("(ください|下さい|(?:て|(?<!どこ)で)(くれ(?:ませんか|ますか|る(?:[?？]|か(?!ら))|ない(?:[?？]|か(?!ら))|るかな|ないかな|[。！!？?]|$)|ちょうだい|もらえ(?:ませんか|ますか|る(?:[?？]|か(?!ら))|ない(?:[?？]|か(?!ら))|るかな|ないかな)|いただけ(?:ませんか|ますか|る(?:[?？]|か(?!ら))|ない(?:[?？]|か(?!ら))|るかな|ないかな))|(?<!よろしく)お願い(?!し(?:まし|てい|た)|する(?:か|の)|でき(?:ます|る)(?![か?？])))");
    static final Pattern CONJECTURE = Patterns.of("(でしょう(?!か)|だろう|かもしれ|と思い|と思う|みたい|らしい|はず)");
    static final Pattern PERMISSION = Patterns.of("[てで]も(いい|良い|よい|大丈夫|かまわ|構わ)");
    /** sentence-final past/perfect predicate (ました・でした・かった・〜た). あなた etc. excluded by the kana before た. */
    // past in form only: set phrases (ありがとうございました, お疲れさまでした, かしこまりました ...) and the explanatory
    // -nda (苦手なんだよね, あるんだよ), which a Nepali present renders correctly. Mirrors metrics.JA_PAST_NOT
    static final Pattern PAST_NOT = Patterns.of("(?:ありがとう(?:ございました)?|お疲れ(?:さま|様)でした|ご苦労(?:さま|様)でした|申し訳(?:あり|ござい)ませんでした|すみませんでした|失礼(?:いた)?しました|かしこまりました|承知(?:いた)?しました|(?:わか|分か)り?ました|(?:わか|分か)った|やった|お邪魔しました|お待たせ(?:いた)?しました|ごちそう(?:さま|様)でした|お世話になりました)(?:よ|ね|よね)?[。！!？?]?$|^(?:ありがとう(?:ございました)?|お疲れ(?:さま|様)でした|ご苦労(?:さま|様)でした|申し訳(?:あり|ござい)ませんでした|すみませんでした|失礼(?:いた)?しました|かしこまりました|承知(?:いた)?しました|(?:わか|分か)り?ました|(?:わか|分か)った|やった|お邪魔しました|お待たせ(?:いた)?しました|ごちそう(?:さま|様)でした|お世話になりました)|(?:な|る|う|く|す|つ|ぬ|む|い)んだ(?:よ|ね|よね|けど)?[。！!？?]?$");
    static final Pattern PAST = Patterns.of("(ました|でした|かった(です)?|[っんいきしちにびみりえけせてねべめれげ]た|[っん]だ)(よ|ね|よね|か)?[。！!？?]?$");

    private static final Pattern RUPEE = Patterns.of("ルピー");
    private static final Pattern YEN = Patterns.of("[0-9０-９〇一二三四五六七八九十百千万億]\\s*円|円(?![滑満形熟周])");
    private static final Pattern DOLLAR = Patterns.of("(?<![ァ-ヶー])ドル");   // not ハンドル / アイドル
    private static final Pattern DEMONYM = Patterns.of("(ネパール|日本|インド|中国|アメリカ)(脳炎|語|人|料理|食|風|式|製|酒|茶|の方)|インドネシア");
    /** 昨日本屋に行きました: yesterday + 本屋, no 日本 (今日本 can be 今 + 日本, so it is left alone) */
    private static final Pattern DAY_THEN_HON = Patterns.of("(?<=[昨明毎翌])日(?=本)");   //magi.433: no 先 (留学先日本で = 日本)
    // a katakana word of 2+ chars immediately repeated (ネパールネパール): degenerate output
    // a loop: a unit of 3+ kana repeated, or a 2-kana unit repeated 3 times, or doubled when it is not a mimetic word
    // (バタバタ, ソワソワ, サラサラ, ゼロゼロ end in ラ/カ/タ/サ-row, ワ, ン or パ-row; ラムラム does not). Same as metrics.py
    static final Pattern KATAKANA_REPEAT = Patterns.of("([\\u30A1-\\u30FAー]{3,})\\1|([\\u30A1-\\u30FAー]{2})\\2\\2"
            + "|([\\u30A1-\\u30FA](?![ラリルレロカキクケコタチツテトサシスセソワンパピプペポッ])[\\u30A1-\\u30FAー])\\3");
    /** a doubled katakana that is more than a 2-letter echo word (ドキドキ): a 3+ letter unit, or 3 times */
    public static final Pattern KATAKANA_LOOP = Patterns.of("([\\u30A1-\\u30FAー]{3,})\\1|([\\u30A1-\\u30FAー]{2})\\2\\2");
    private static final Pattern KATAKANA_WORD = Patterns.of("[\\u30A1-\\u30FAー]{2,}");

    public static boolean hasNegation(String ja) {
        String t = IrText.nfkc(ja);
        t = NOT_NEGATION.matcher(t).replaceAll("");
        t = CONFIRM_QUESTION.matcher(t).replaceAll("$1");
        return NEG.matcher(t).find();
    }

    static String lastSentence(String ja) {
        String t = ja.trim();
        String[] parts = t.split("(?<=[。！!？?])");
        for (int i = parts.length - 1; i >= 0; i--) if (!parts[i].trim().isEmpty()) return parts[i].trim();
        return t;
    }

    public static LanguageIR analyze(String text) {
        String raw = text == null ? "" : text;
        String ja = IrText.nfkc(raw);

        LinkedHashMap<WhConcept, String> wh = new LinkedHashMap<>();
        for (Object[] r : WH) {
            Matcher m = ((Pattern) r[1]).matcher(ja);
            if (m.find()) wh.put((WhConcept) r[0], m.group());
        }
        EnumSet<WhConcept> cover = EnumSet.noneOf(WhConcept.class);
        for (Object[] r : WH_COVER) if (((Pattern) r[1]).matcher(ja).find()) cover.add((WhConcept) r[0]);

        EnumSet<Modality> mod = EnumSet.noneOf(Modality.class);
        if (OBLIGATION.matcher(ja).find()) mod.add(Modality.OBLIGATION);
        if (REQUEST.matcher(ja).find()) mod.add(Modality.REQUEST);
        if (CONJECTURE.matcher(ja).find()) mod.add(Modality.CONJECTURE);
        if (PERMISSION.matcher(ja).find()) mod.add(Modality.PERMISSION);

        String last = lastSentence(ja);
        Tense tense = PAST.matcher(last).find() && !PAST_NOT.matcher(last).find() ? Tense.PAST : Tense.NON_PAST;

        EnumSet<Currency> cur = EnumSet.noneOf(Currency.class);
        if (RUPEE.matcher(ja).find()) cur.add(Currency.RUPEE);
        if (YEN.matcher(ja).find()) cur.add(Currency.YEN);
        if (DOLLAR.matcher(ja).find()) cur.add(Currency.DOLLAR);

        String placeText = DAY_THEN_HON.matcher(ja).replaceAll("日、");
        String asPlaceText = DEMONYM.matcher(placeText).replaceAll("");
        LinkedHashSet<String> places = new LinkedHashSet<>(), asPlace = new LinkedHashSet<>();
        for (String[] p : Places.TABLE) {
            if (placeText.contains(p[0])) places.add(p[0]);
            if (asPlaceText.contains(p[0])) asPlace.add(p[0]);
        }
        List<String> names = new ArrayList<>();
        Matcher k = KATAKANA_WORD.matcher(ja);
        while (k.find()) if (!places.contains(k.group()) && !names.contains(k.group())) names.add(k.group());

        return new LanguageIR("ja", raw, hasNegation(raw), QUESTION.matcher(ja.trim()).find(), wh, cover,
                mod, EnumSet.noneOf(Modality.class), tense,
                Numbers.numbers(raw), Numbers.numbers(KanjiNumber.toDigits(raw)), cur,
                places, asPlace, names, KATAKANA_REPEAT.matcher(raw).find());
    }
}
