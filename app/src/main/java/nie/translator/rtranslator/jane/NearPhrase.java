package nie.translator.rtranslator.jane;

import java.util.regex.Pattern;

/**
 * The key of a sentence said almost as a line of the phrase book: えっと、先に車いすのブレーキかけてもらえますか finds
 * 先に、車椅子のブレーキをかけてください. Only what never changes the meaning is taken away (fillers, commas, を and は
 * behind a thing, how a request ends, kana or kanji); every other letter must be the same, so a negation, a number, a side,
 * an order (前に, てから), how strongly it is said (必ず, ちゃんと) or another person is another key. No similarity score decides this: 飲ませて and 飲ませないで are 0.9 alike.
 */
final class NearPhrase {
    private NearPhrase() {}

    /** a shorter key says too little to be answered by a sentence that is not the same */
    static final int MIN_CHARS = 7;

    private static final String[][] ROWS = {
            {"^(?:(?:えー?っと|ええっ?と|えーと)ー?、?|(?:あの[ーう]?|その[ーう]|まあ|じゃあ?|それじゃあ?|それでは|では|ねえ)、)+", ""},
            {"(?<![0-9])、", ""},
            {"(?<=[てで])(?:くださいませんか|くださいますか|くださいませ|もらえますか|もらえませんか|くれますか|くれませんか|いただけますか|いただけませんか|もらっても?いい(?:です)?か|もらっても?(?:いい|よろしい)でしょうか)\\??$", "ください"},
            {"(?<=[てで])(?:もらえる|くれる)\\?$", "ください"},
            {"(?<=[てで])(?:ほしいです|くれ|ね|よ|よね)$", "ください"},
            {"(?<=[\\u4E00-\\u9FFF])するようにしてください$", "してください"}, {"(?<=ない)ようにしてください$", "でください"}, {"利用者(?:様|さま)", "利用者さん"}, {"(?<=看護師|管理者|責任者|担当者|リーダー|医師|栄養士|職員|家族|本人|全員|上司)へ(?!の)", "に"}, {"確かめて(?=ください$|から)", "確認して"},
            {"車いす", "車椅子"}, {"貰", "もら"}, {"分か(?=[らりるっ])", "わか"}, {"(?<=声)を?掛け", "をかけ"}, {"(?<![0-9])1人", "一人"}, {"ひとり", "一人"},
            {"ゆっくりと(?![しかも])", "ゆっくり"},
            {"利用者(?=[のをにはがへも、])", "利用者さん"},
            {"(?<=[なし悪痛高低多強弱熱赤])かったら(?=.)", "いとき"},
            {"(?<=[がは])あったら(?=.)", "あるとき"},
            {"(?<=[一-鿿]{2})を?(?:してから|した(?:後|あと)(?:に|で|は)?)(?![のもだ])", "後"},
            {"(?<=[一-鿿])後に(?!も)", "後"},
            {"た(?:後|あと)(?:に|で|は)?(?![のもだしかろ])", "てから"},
            {"だ(?:後|あと)(?:に|で|は)?(?![のもだしかろ])", "でから"},
            {"(?<=様子|状態|表情|顔色)を見て(?=ください$)", "を確認して"},
            {"(?<=時刻|時間|場所|内容|状態|様子|事実)を書いて(?=ください$)", "を記録して"},
            {"もう(?:1度|1回|一回)", "もう一度"}, {"すぐに", "すぐ"}, {"すぐ(看護師|管理者|責任者|担当者|リーダー|医師)に(?=報告|連絡|相談|知らせ|伝え)", "$1にすぐ"}, {"(?<=[いるた])時(?![間計々刻代半点期])", "とき"},
            {"(?<=[いるたの])事(?![故務情件実業前態])", "こと"}, {"とろみを付け", "とろみをつけ"},
            // 食事量の変化 = 食事量変化, 理由・希望 = 理由と希望, 動かさずに = 動かさず, 選べるように = 選べるよう
            {"(?<=[\\u4E00-\\u9FFF])の(?=[\\u4E00-\\u9FFF])", ""}, {"(?<=[\\u4E00-\\u9FFF])・(?=[\\u4E00-\\u9FFF])", "と"}, {"(?<=[かがさせたなばまられけべめ]ず)に", ""}, {"(?<=[るい]よう)に", ""},
            // した場合は, したときは, したら are one; ある場合は and あるとき too. Not ときだけ, ときの, ときも, ときから
            {"(?<=た)(?:場合|とき)(?:は|に)?(?![のもだしかま以])", "ら"}, {"(?<=[いる])(?:場合|とき)(?:は|に)?(?![のもだしかま以])", "とき"}, {"(?<=[\\u4E00-\\u9FFF])の前に", "前に"}, {"(?<=[\\u4E00-\\u9FFF])の?(?:後|あと)は?(?![ろかで])", "後"},
            // を and は after a thing; behind a person they say who is meant (利用者さんを見て / 利用者さん、見て)
            {"(?<!さん|さま|くん|ちゃん|たち|[様方人師員長私生者族達君誰])を", ""},
            {"(?<=[\\u4E00-\\u9FFF\\u30A1-\\u30FA\\u30FC])(?<![様方人師員長私生者族達君誰])は", ""},
    };
    private static final Pattern[] P = java.util.Arrays.stream(ROWS).map(r -> Patterns.of(r[0])).toArray(Pattern[]::new);

    // 体温を測って。 is an order; 体温を測って without its end may go on (測ってから)
    private static final Pattern ORDER_END = Patterns.of("[てで][。！!]\\s*$");

    /** The key, or "" when the sentence is too short for one. */
    static String key(String ja) { return MagiText.pick("near", () -> keyJava(ja), ja); }

    private static String keyJava(String ja) {
        String t = PhraseBook.phraseKeyJava(ja);
        if (ORDER_END.matcher(ja).find()) t += "ください";
        for (int i = 0; i < P.length; i++) t = P[i].matcher(t).replaceAll(ROWS[i][1]);
        return t.length() < MIN_CHARS ? "" : t;
    }
}
