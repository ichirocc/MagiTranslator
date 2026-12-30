package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 私は, written in for the translation model where a Japanese speaker leaves himself out and the model then says "you" (everyday talk,
 * RealPersonaChat, 2026-12-24). Only what the model reads; the history keeps what was said.
 * <ul>
 *   <li>the answer to a question about the listener: 何を食べましたか？ 担々麺を食べました came out as "you ate" in 10 of 80 answers (Nepali has
 *       one verb form for each person, and the model copied the one of the question); with 私は 79 of 80 are right;</li>
 *   <li>what one likes, and what one has seen, eaten ... before: ドナルド大好きです came out as "Donald loves me", 好きですよ as "you like".</li>
 * </ul>
 * Not when somebody is named, nor when the talk is about somebody else (a resident: 田中さんは食べましたか？ 食べました).
 */
final class JaSubject {
    private JaSubject() {}

    private static final String PERSON = "(?:彼女?|(?<!たく)さん(?!ま|ぽ|ざん|ご)|さま|(?<![仕模同多異一])様(?![子々式相])|ちゃん|くん|君|先生|母|父|(?<!両)親(?!切|子|指|し|近|戚)|両親|氏(?!名)|兄弟?|弟|姉妹?|妹|夫|妻|主人|旦那|嫁|家内|息子|娘|子ども|子供|こども|赤ちゃん|孫|祖父母?|祖母"
            + "|友達|友人|知人|家族|同僚|上司|部下|後輩|先輩|社長|店長|客|者|スタッフ|職員|看護師|医師|みんな|みな|皆|誰|(?<![一二三四五六1-9])人(?!気|参|生|形|工|口|種|事|混|並|見知|的)|(?<=この|その|あの)方)";
    /** somebody is named as the one spoken of, or the speaker says 私 */
    private static final Pattern SOMEBODY = Patterns.of("私|わたし|あたし|僕|ぼく|俺|おれ|自分|我々|われわれ|我が|弊社|当社|うち(?=は|が|も|の)|あなた|お前|" + PERSON + "(?:たち|達|ら)?(?:は|が|も|って|、|こそ|だけ)");
    private static final Pattern SOMEONE_ELSE = Patterns.of("あなた|お前|" + PERSON + "(?:たち|達|ら)?(?:は|が|も|って|、|こそ|だけ)");
    private static final Pattern OTHERS = Patterns.of(PERSON);
    /** the question is about somebody: 田中さんは何を食べましたか？, お子さんはもう寝ましたか？ (his name may be the listener's own: then the sentence stays as it is) */
    private static final Pattern ASKED_ABOUT = Patterns.of(PERSON + "(?:たち|達|ら)?(?:は|が|も|って|、|こそ|だけ|の(?:具合|調子|体調|様子|容体|容態))");
    /** the words before the sentence proper: はい、 / いえ、 / そうですね。 / もうご覧になったとは思うんですが、 */
    private static final Pattern LEAD = Patterns.of("^(?:(?:はい|いいえ|いえいえ|いえ|いやいや|いや|うんうん|うん|ううん|ええ|えっと|え|あの|あらあら|あら|ああ|あっ|あ|おお|おっ|お|わあ|わぁ|へえ|へぇ|まあ|もちろん|実は|じつは|でも|だけど|だから|それで|あと|ちなみに|そう(?:なん)?(?:です|だ)(?:よね|よ|ね|か)?|(?:です|だ)よね|それから|そして|あとは|やっぱり|やはり|なるほど|確かに|たしかに|そうだな|うーん|んー?)"
            + "[ー～〜~っぁあ]*[、，,。！!…\\s]+|(?:はい|いいえ|いえ|うん|もちろん|実は|でも|確かに|たしかに)(?=[\\p{IsHan}\\p{IsKatakana}])"
            + "|(?:でも(?!い[いか])|それから|そして|あとは|(?:です|だ)よね[ー～〜]+|いや[ー～〜]+)"
            // もうご覧になったとは思うんですが、: this part is about the listener
            + "|[^。、！？]{2,30}(?:、[^。、！？]{2,30})?と(?:は|も)?思(?:うん(?:です|だ)|います|う)(?:が|けど|けれど)[、，])*");
    private static final String END = "(?:よ|ね|けど|が|ので|から|し|な|なあ|なぁ|わ|んです|んですよ|んですけど|んですが|んだ|んだよ|[ー～〜っ])*[。！!…♪\\s]*$";
    private static final String END_FIRM = "(?:よ|けど|が|ので|から|し|んです|んですよ|んですけど|んですが|んだ|んだよ|[ー～〜っ])*[。！!…♪\\s]*$";
    /** 大好きです, 苦手なんです, 嫌いではないです; 好きですね (which may be said of the listener) only after a question */
    private static final String LIKE = "(?:大好き|好き|苦手|大嫌い|嫌い|きらい)(?:(?:じゃ|では)(?:ない|ありません))?(?:です|でした|なんです|なんですよ|なんですけど|だ|だった|なんだ|なのです)?";
    private static final Pattern LIKES = Patterns.of("(?<!物|もの)" + LIKE + END_FIRM), LIKES_ASKED = Patterns.of("(?<!物|もの)" + LIKE + END);
    /** 見たことがあります, 聞いたことないです: of everyday things; 転んだことがあります may be said of the one in care */
    private static final Pattern ONCE = Patterns.of("(?:見|観|聞い|食べ|行っ|読ん|会っ|やっ|し|使っ|乗っ|作っ|買っ|習っ|住ん|泊まっ|登っ|遊ん|飼っ|弾い)(?:た|だ)(?:こと|事)(?:が|は|も)?(?:ある|あります|ない|ないです|ありません|なかったです|ありませんでした|あった|ありました)" + END_FIRM);
    private static final Pattern CARE = Patterns.of("薬|手術|入院|骨折|転|倒れ|注射|点滴|病|怪我|けが|検査|診察|施設|デイ");

    private static final String NOUNS = "仕事|勉強|運動|散歩|料理|掃除|洗濯|旅行|電話|練習|参加|結婚|引っ越し|引越し|買い物|昼寝|寝坊|夜更かし|外食|自炊|ダイエット|ジョギング|ランニング|ウォーキング|筋トレ|読書|ゲーム|バイト|アルバイト|残業|留学|卒業|就職|転職|退職"
            + "|予約|注文|準備|用意|休憩|食事|釣り|登山|キャンプ|ドライブ|水泳|ヨガ|テニス|サッカー|野球|応援|貯金|節約|花見";
    /** what one does oneself, as a statement: 食べました, 寝てます, 習ってました, 弾けますよ, 仕事をしています */
    private static final Pattern DOES = Patterns.of("(?:(?:(?:食べ|寝|起き|見|観|着|始め|続け|やめ|辞め|出かけ|でかけ|済ませ|入れ|忘れ|覚え|借り|過ぎ|すぎ|食べられ|見られ|弾け|行け|飲め|読め|話せ|泳げ|作れ|乗れ|使え|歌え)"
            + "|(?:飲|読|休|住|遊|頼|楽し)み|(?:書|聞|聴|歩|泳|働|弾|行|動|磨)き|(?:買|会|使|習|歌|飼|通|洗|もら)い|(?:作|帰|走|撮|乗|踊|やり|頑張|戻|泊ま|入|座|釣|登)り?|やり|過ごし|話し|出し|探し|(?:" + NOUNS + ")(?:を|は|も)?し|(?<=[をはもにで日回])し"
            + ")(?:ます|ました|ません|ませんでした|たいです|たい)"
            + "|(?:(?:食べ|寝|起き|見|観|着|始め|続け|やめ|辞め|出かけ|でかけ|済ませ|忘れ|覚え|借り)て|(?:飲ん|読ん|休ん|住ん|遊ん|頼ん|楽しん|泳い)で|(?:書い|聞い|聴い|歩い|働い|弾い|行っ|磨い|買っ|会っ|使っ|習っ|歌っ|飼っ|通っ|洗っ|もらっ|作っ|帰っ|走っ|撮っ|乗っ|踊っ|やっ|頑張っ|こもっ|泊まっ|過ごし|話し|出し|探し"
            + "|(?:" + NOUNS + ")(?:を|は|も)?し|(?<=[をはもにで日回])し)て)(?:い)?(?:ます|ました|ません|ませんでした|る|た|ない|なかった)"
            + "|(?:(?:食べ|寝|起き|見|観|着|出かけ|でかけ|忘れ|覚え|食べられ|見られ|弾け|行け|飲め|読め|話せ|泳げ|作れ|乗れ|使え|歌え)|(?:飲|読|休|住|遊|頼|楽し)ま|(?:書|聞|聴|歩|泳|働|弾|行|動|磨)か|(?:買|会|使|習|歌|飼|通|洗|もら)わ"
            + "|(?:作|帰|走|撮|乗|踊|や|頑張|戻|泊ま|入|座|釣|登)ら|(?:過ご|話|出|探)さ|(?:" + NOUNS + ")(?:を|は|も)?し|(?<=[をはもにで日回])し|(?<=全然|全く|まったく|ほとんど|あまり|あんまり|めったに|滅多に)し)な(?:い|かった)(?:ん)?です"
            + "|(?:食べ|寝|起き|見|観|出かけ|済ませ|忘れ|行っ|買っ|会っ|使っ|習っ|作っ|帰っ|走っ|撮っ|乗っ|やっ|泊まっ|過ごし|話し|(?:" + NOUNS + ")(?:を|は|も)?し)た|(?:飲ん|読ん|休ん|遊ん)だ)" + END);
    /** said by somebody else, done for or to somebody, a guess */
    private static final Pattern NOT_MINE = Patterns.of("^(?:なの)?かな|くれ|くださ|下さ|いただけ|もらえ|られま|されま|られて|されて|らしい|みたい|(?<!^)そうです(?=よ|[。！!]|$)|でしょ|だろ|かも|って言|と言|んですか|ますか|ですか|ましたか|ましょう|[？?]");
    /** as a newspaper writes: 国連はその国を非難したことがある */
    private static final Pattern WRITTEN = Patterns.of("(?<![でにとらま])は[^。]*[をと][^。]*(?:(?:こと|事)(?:が|は|も)?(?:ある|ない|あった|なかった)|(?:好き|嫌い|苦手)だ(?:った)?)。?\\s*$");
    private static final Pattern SUBJECT = Patterns.of("が(?![、。！!…\\s]|$)|(?:犬|猫|ペット|鳥)(?:は|も)");

    /** 6時ごろ起きますかね: what one does, said softly */
    private static final Pattern SOFTLY = Patterns.of("(?<=ます)かね(?=[ー～〜。！!…\\s]*$)");

    /** ABCは解散したけど、(今でも好きです): this part speaks of something else, and 私は in front of it made "I have left ABC" of it */
    private static final Pattern OF_SOMETHING = Patterns.of("[^。、！？!?]*[^。、！？!?は][はが][^。、！？!?]+(?:けど|けれど|けれども|が|のに|ので|から|て|で|し)、");

    /** これは私のです。(そちらは？): that one, not you */
    static final String THESE = "(?:これ(?!から|まで)|この(?!前|後|あと|間|頃|ごろ|ところ|辺|へん|まま|くらい|ぐらい|よう|時|とき|年|歳|週|季節))[^。！？!?…]{0,30}[。！？!?…]\\s?";

    /** 元気です。あなたは？: the question back at the end (one utterance in 500 of everyday talk) */
    private static final Pattern BACK = Patterns.of("(?<=[。！？!?…])\\s?(?:ちなみに、?)?(?:あなた|(?<!" + THESE + ")(?:そちら|そっち))は？$");
    static final String AND_YOU = "तपाईं नि?";
    /** an answer that asks back already */
    private static final Pattern ASKS_BACK = Patterns.of("(?:तपाईं|तपाइँ|तपाई|हजुर)\\S*\\s+(?:चाहिँ\\s+)?नि\\s*[?？।]?\\s*$");

    // the question in Nepali: to the listener, or an honorific verb and nobody named
    private static final Pattern TO_YOU = Patterns.of("तपाईं|तपाई|तपाइँ|हजुर(?!आमा|बा|बु)|तिमी|तिम्रो");
    private static final Pattern HONORIFIC = Patterns.of("नु(?:हुन्छ|हुन्न|भयो|भएको|भएन|हुन्थ्यो|हुनेछ|भएर)");
    private static final Pattern OF_OTHERS = Patterns.of("उहाँ|वहाँ|उनी|उनले|उनको|उनलाई|यिनी|बिरामी|छोरा|छोरी|श्रीमान|श्रीमती|बुवा|बुबा|आमा|दाजु|दाइ|दाई|भाइ|दिदी|बहिनी|साथी|डाक्टर|नर्स|मान्छे|मानिस|बच्चा|परिवार|कसले|कसलाई|जना|सान(?=ले|लाई|को|[^\\u0900-\\u097F]|$)|जी(?=\\s|ले|लाई)|हरू");

    /**
     * {@code ja} for the model. {@code q}: the Japanese of the question the other speaker just asked, or null; {@code turns}: the conversation,
     * oldest first ({japanese, nepali}), with that question as its last turn.
     */
    static String add(String ja, String q, List<String[]> turns) {
        if (ja == null || ja.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.jaSubject", "true"))) return ja;
        List<String> fields = new ArrayList<>(java.util.Arrays.asList(ja, q == null ? "" : q));
        if (turns != null) for (String[] t : turns) java.util.Collections.addAll(fields, t[0], t[1]);
        return fields.contains(null) ? addJava(ja, q, turns) : MagiText.pick("subj", () -> addJava(ja, q, turns), fields.toArray(new String[0]));
    }

    private static String addJava(String ja, String q, List<String[]> turns) {
        if (SOMEBODY.matcher(ja).find()) return ja;
        int n = turns == null ? 0 : turns.size() - (q == null ? 0 : 1);
        boolean others = false;   // the last two turns spoke of somebody else
        for (int i = Math.max(0, n - 2); i < n; i++) others |= OTHERS.matcher(turns.get(i)[0]).find();
        if (q != null) {
            if (n < 0 || !turns.get(n)[0].equals(q)) return ja;   // the question was not kept: whom it asked about is not known
            String ne = turns.get(n)[1];
            if (ASKED_ABOUT.matcher(q).find()) return ja;
            if (OF_OTHERS.matcher(ne).find() || !TO_YOU.matcher(ne).find() && (others || !HONORIFIC.matcher(ne).find())) return ja;
        } else if (others) return ja;
        int from = 0;
        for (String s : ja.split("(?<=[。！!？?])")) {
            String said = q == null ? s : SOFTLY.matcher(s).replaceFirst("ね");
            if (says(said, q != null)) {
                Matcher lead = LEAD.matcher(said);
                int at = lead.find() ? lead.end() : 0;
                Matcher part = OF_SOMETHING.matcher(said);
                while (part.region(at, said.length()).lookingAt() && !says(said.substring(at, part.end() - 1), q != null)) {
                    at = part.end();
                    Matcher next = LEAD.matcher(said.substring(at));   // クリームは苦手で、でも(私は)シュークリームは好きです
                    if (next.find()) at += next.end();
                }
                return ja.substring(0, from) + said.substring(0, at) + "私は" + said.substring(at) + ja.substring(from + s.length());
            }
            from += s.length();
        }
        return ja;
    }

    private static final Pattern ROUND = Patterns.of("(?<=^|[。！!？?])([^。！!？?]{0,12}(?:巡視|巡回|見回り|ラウンド)"
            + "(?:(?:の|した|に行った)?(?:とき|時|際)に?は?|では|したら|すると|に行くと|に行ったら))、?"
            + "([^。！!？?]{0,16}(?:眠って(?:い|お|ら)|寝て(?:い|お|ら)|入眠(?:中|され|して)|良眠|起きて(?:い|お|ら)|目を覚まして|覚醒して|休まれて|お休み))");

    /**
     * A round in a care home finds the resident asleep or awake: 巡視のときは眠っていました came out as "I was asleep" in Nepali and Vietnamese
     * (public model, measured in the Windows version, its rewrite::subject::on_a_round, 2026-12-26). Not 巡視のあと寝ました nor 巡視中に寝てしまいました,
     * which the staff say of themselves. 利用者さんは after the comma: in front of 見回りに行ったら it was the resident who went.
     */
    static String onARound(String ja) {
        return ROUND.matcher(ja).replaceAll(m -> Matcher.quoteReplacement(SOMEBODY.matcher(m.group(1) + m.group(2)).find() ? m.group() : m.group(1) + "、利用者さんは" + m.group(2)));
    }

    static boolean namesSomebody(String ja) { return SOMEBODY.matcher(ja).find(); }

    private static final Pattern ALONE = Patterns.of("(?<=^|[。！!？?])((?:夜中|夜間|夜|朝|昼間|日中)?に?、?)"
            + "((?:一|1|１)人で(?![^。、！!？?]{0,14}(?:夜勤|早番|遅番|日勤|当直|勤務|出勤|通勤|仕事|担当|対応|出張|帰国|帰省|引っ越))[^。、！!？?]{1,14}可能性があ(?:る|り))");

    /**
     * Who may do something alone is the resident: 一人で立ち上がる可能性があります, as {@link SourceWords} writes 〜かもしれません and 〜ないとは限りません,
     * came out as "I can stand up alone" in Nepali and as "I" in Vietnamese (public model, 2026-12-27; the Windows version's rewrite::subject::alone_may).
     * Only at the head of a sentence that names nobody, and not of work, which the staff say of themselves.
     */
    static String aloneMay(String ja) {
        if (!ja.contains("可能性があ")) return ja;
        return ALONE.matcher(ja).replaceAll(m -> Matcher.quoteReplacement(SOMEBODY.matcher(m.group(2)).find() ? m.group() : m.group(1) + "利用者さんが" + m.group(2)));
    }

    private static final Pattern TAKES = Patterns.of("(?<=^|[。！!？?])([^。、！!？?]{0,20}?(?:薬|剤|ワーファリン|ワルファリン|インスリン)を(?:飲んで|のんで|服用して)(?:い|お)(?:る|ます)(?:ので|から|ため))");

    /**
     * Who takes the medicine is the resident: 血をさらさらにする薬を飲んでいるので、ぶつけないように and ワーファリンを飲んでいるので、納豆は食べられません
     * came out as "I take" in Nepali (fix_1 in the app's form, 2026-12-28; Vietnamese said "Bác" already). Only at the head of a sentence that names nobody.
     */
    // 風邪薬を飲んでいるので、眠いです / お酒は飲めません / 運転できません / 早く帰ります: staff about themselves
    private static final Pattern OWN = Patterns.of("(?:風邪|かぜ|カゼ|花粉症|頭痛|生理痛)の?薬|^[^。！!？?]{0,25}(?:眠い|眠く|眠たい|だるい|運転|お酒|酒|飲み会|帰り|帰ります|帰る|休み|休む|仕事)");

    static String takesMedicine(String ja) {
        if (!ja.contains("を") || !(ja.contains("飲んで") || ja.contains("のんで") || ja.contains("服用"))) return ja;
        return TAKES.matcher(ja).replaceAll(m -> Matcher.quoteReplacement(SOMEBODY.matcher(m.group(1)).find() || OWN.matcher(m.group(1)).find() || OWN.matcher(ja.substring(m.end())).find() ? m.group() : "利用者さんは" + m.group(1)));
    }

    private static final Pattern FOUND = Patterns.of("(?<=^|[。！!？?])((?:(?:今朝|昨夜|昨日|夜中|夜間|夜|朝|昼|夕方|さっき|先ほど)に?、?)?)"
            + "([^。、！!？?はがもを]{0,8}(?:前|横|そば|脇|隣|近く|廊下|床|部屋|居室|トイレ|お手洗い|浴室|お?風呂場?|脱衣所|洗面所|玄関|食堂|ホール|階段|の下)[にで]"
            + "(?:座り込んで|倒れて|転んで|転倒して|うずくまって)(?:いました|いた|おられました|おられた|います(?!か)|いて(?=、))"
            // any other place (庭で, 101号室で), but not a cause: 熱で倒れていました is often said of oneself
            + "|[^。、！!？?はがもを]{1,10}(?<!熱|風邪|かぜ|風|雪|雨|地震|台風|病気|症|炎|過労|貧血|疲れ|疲労|暑さ|寒さ|めまい|事故|夢|仕事|ショック|痛み?|痛|ストレス|寝不足|睡眠不足|低血糖|低血圧|高血圧|発作|酒|インフルエンザ|コロナ|ノロ|せい|それ|これ)[にで](?:(?:倒れて|うずくまって|座り込んで)(?:いました|いた|おられました|おられた|います(?!か)|いて(?=、))|(?:転んで|転倒して)(?:います(?!か)|いて(?=、))))");

    /**
     * Who was found on the floor is the resident: 廊下で倒れていました came out as "I was lying in the corridor" (public model, 2026-12-27; the Windows
     * version's rewrite::subject::found_down). Only with a place at the head of a sentence that names nobody; 台風で倒れていました tells a cause and stays.
     */
    static String foundDown(String ja) {
        return FOUND.matcher(ja).replaceAll(m -> Matcher.quoteReplacement(SOMEBODY.matcher(m.group(2)).find() ? m.group() : m.group(1) + "利用者さんが" + m.group(2)));
    }

    private static final Pattern WATCHED = Patterns.of("(?<=^|[。！!？?])((?:(?:今朝|昨夜|昨日|今日|夜中|夜間|夜|朝|昼|夕方|さっき|先ほど|食事中|食事のとき|昼食中|朝食中|夕食中)に?、?)?)"
            + "((?:[^。、！!？?はが]{1,12}を|[^。、！!？?はがを]{1,8}の?を)嫌がって(?:い(?:ます|ました|る|た)|ます|る|た)"
            + "|[^。、！!？?はがを]{0,8}[でに]?むせて(?:いました|いた)"
            + "|(?:車いす|車椅子|椅子|いす|ベッド|ソファー?)からずり落ちそうに(?:なって(?:いました|いた|います)|なりました)"
            + "|手すりに(?:つかまらずに|つかまらないで)歩いて(?:いました|いた|います)"
            + "|(?:転んだ|転倒した|倒れた|落ちた)瞬間(?=[はを]見て)"
            // a wish said again and again (ne reading, own sentences, 2026-12-30): 家に帰りたいと何度も言っています came out as "I keep saying"
            // what staff must watch for (own sentences, 2026-12-30): 起き上がろうとしたら、声をかけてください came out as "if you get up, call me" in Vietnamese
            + "|[^。、！!？?は]{1,16}(?<=[おこそとのほもよろごぞどぼぽ])うとしたら、?(?=(?:止めて|とめて|制止して|声をかけて|知らせて|教えて|呼んで)(?:ください|下さい|ね))"
            + "|[^。、！!？?はがを]{1,16}たい(?:と|って)(?:何度も|何回も|しきりに|繰り返し|ずっと)(?:言って|訴えて)(?:い|おられ)ます(?!か)"
            // how much of a meal was eaten (own sentences, 2026-12-29): おかゆ、八割食べました came out as "I ate" in 100 of 160 (Nepali)
            // and 140 of 160 (Vietnamese); with 利用者さんが right in both. A sentence that names who ate (私は…) does not start with the meal; no bare ご飯 (朝ごはん would be cut after 朝)
            + "|(?:朝食|昼食|夕食|(?:朝|昼|夕|晩)(?:ご飯|ごはん)|お昼|おやつ|汁物|主食|副食|おかず|おかゆ|お粥|みそ汁|味噌汁|スープ|ゼリー|果物|牛乳|お茶|パン|デザート)"
            + "(?:は|、|を)(?:半分|全部|[一二三四五六七八九十0-9０-９]+割|少し(?:だけ)?|ほとんど|三分の一|[0-9０-９一二三四]分の[0-9０-９一二三]|一口も|1口も|おかわり)"
            // the eater's own taste (おいしかった, お腹いっぱい) says it is the speaker
            + "(?:くらい|ぐらい|ほど)?(?![^。！!？?]*(?:おいしかった|美味しかった|うまかった|まずかった|お腹いっぱい|おなかいっぱい|満腹))(?=食べ|飲み|飲ん|残し|召し上が|し(?:ました|た)))");

    /**
     * What staff watch in a resident: 薬を飲むのを嫌がっています came out as "I do not like taking medicine", お茶でむせていました as "I was choking"
     * (public model, 2026-12-27). Only at the head of a sentence that names nobody.
     */
    static String watched(String ja) {
        return WATCHED.matcher(ja).replaceAll(m -> Matcher.quoteReplacement(SOMEBODY.matcher(m.group(2)).find() ? m.group() : m.group(1) + "利用者さんが" + m.group(2)));
    }

    /** what is given, up to the verb: 昼の薬を, 薬を2錠; what stands before it (食後に, 起きたら) is no part of it */
    static final String AMOUNT = "[0-9０-９.．]{1,6}(?:mg|ｍｇ|ミリグラム|ml|mL|ｍｌ|cc|ｃｃ|ミリリットル|ミリ)(?:ずつ)?";
    private static final String THING = "(?:[^。、！!？?にはでがもら]{0,10}を[^。、！!？?にて]{0,14})?";
    private static final Pattern GIVEN = Patterns.of("(?<=^|[。！!？?])([^。！!？?]*?)(" + THING + ")(飲ませて(?:あげて)?(?=ください|下さい)|飲ませましたか"
            + "|食べさせて(?:あげて)?(?=ください|下さい)|(?<=薬を|軟膏を|湿布を)(?:さして|差して|塗って|貼って)あげて(?=ください|下さい))");
    /** only what the staff say to one another: a medicine, an amount (200ml, 5mg), or a meal with the care it takes; 水を飲ませてください may be the resident's own wish */
    private static final Pattern CARED = Patterns.of(AMOUNT + "|薬|ブドウ糖|ぶどう糖|砂糖水|(?:解熱|下|漢方|鎮痛|抗生|眠)剤|とろみ|起こして(?:から)?、?|ベッドを上げて(?:から)?、?|座らせて(?:から)?、?|あげて$");
    private static final Pattern CHECKED = Patterns.of("(?<=^|[。、！!？?])([^。、！!？?にはがもを]{0,8}薬を(?:飲んだ|のんだ|服用した)か(?:どうか)?、?を?(?:確認して|確かめて|見て|聞いて|チェックして)(?=ください|下さい|くれ|もらえ|いただけ))");
    private static final Pattern RAISED = Patterns.of("(?:体|身体|からだ|上半身|頭)を起こして");
    private static final Pattern ANIMAL = Patterns.of("犬|猫|ペット|私|わたし|僕|自分");

    /**
     * Who is given the medicine is the resident: 食後に薬を飲ませてください came out as "give me the medicine" in Nepali and Vietnamese, 体を起こしてから
     * 食べさせてください as "stand up, then let me eat", 薬を飲んだか確認してください as "whether you took it" (public model, 2026-12-28). Only in a sentence
     * that names nobody.
     */
    static String givenTo(String ja) {
        if (!ja.contains("飲") && !ja.contains("のんだ") && !ja.contains("食べさせ") && !ja.contains("あげて") && !ja.contains("服用")) return ja;
        String t = GIVEN.matcher(ja).replaceAll(m -> Matcher.quoteReplacement(namesNobody(m.group()) && CARED.matcher(m.group()).find()
                ? RAISED.matcher(m.group(1)).find() ? RAISED.matcher(m.group()).replaceFirst("利用者さんの$0") : m.group(1) + "利用者さんに" + m.group(2) + m.group(3) : m.group()));
        return CHECKED.matcher(t).replaceAll(m -> Matcher.quoteReplacement(namesNobody(t.substring(0, m.end())) ? "利用者さんが" + m.group() : m.group()));
    }

    private static boolean namesNobody(String s) { return !OTHERS.matcher(s).find() && !ANIMAL.matcher(s).find(); }

    private static final String NOT_A_NAME = "(?!皆|客|奥|娘|息子|嫁|婿|孫|兄|姉|母|父|主人|看護師|先生|運転手|大家|隣|叔[母父]|伯[母父])";
    private static final Pattern NAMED = Patterns.of("(?<!\\p{IsHan})" + NOT_A_NAME + "\\p{IsHan}{1,3}さん");
    /** the one a turn speaks of: 森さんは, 森さんの様子, 森さんについて; not 森さんの娘さんが (the daughter) */
    private static final Pattern TALKED_OF = Patterns.of("(?<!\\p{IsHan})(" + NOT_A_NAME + "\\p{IsHan}{1,3}さん)(?=は|が|も|の(?:\\p{IsHan}{1,3}の)?(?:様子|状態|こと)|について)"),
            KIN = Patterns.of("さんの(?:娘|息子|ご?家族|奥|ご主人|お?孫|お?嫁)");
    /**
     * eating and sleeping in honorific words (召し上がる, お休みになる), what the staff tell of the one in care; おっしゃる, いらっしゃる, なさる
     * and お〜になる are as often said of a doctor or a visitor, and the passive (呼ばれました) of the staff themselves
     */
    private static final Pattern HONOURS = Patterns.of("召し上が(?:り|っ|ら|る|れ)|お休みにな(?:り|っ|ら|る)");
    /** what the staff say of themselves (work, private life, a wish, their own body), or to the listener */
    private static final Pattern STAFF_OWN = Patterns.of("夜勤|日勤|早番|遅番|明け|休憩|休み(?!にな)|上が(?:ります|る)|出勤|通勤|残業|記録|申し送り|片付け|準備|介助|誘導|担当|連絡|報告|薬局|家に|家で|財布|忘れてきました"
            + "|交換|対応|洗浄|見守り|受付|吸引|練習|確認|配[りっ]|手伝|替え|押して|に追われ|いただ|頂戴|伺|参りま|お持ちし|お運びし|お聞きし|いたし|おります"
            + "|たい(?:です)?[。！!]?$|ましょう|てきます|てもいいですか|させてもら|ください|下さい|よね|でしょう|ませんか|どうぞ|か[ね。！!]?$|か[。！!]?(?=\\s)|ますよ|ましたよ|ませ$|ませ[。！!]"
            + "|(?:(?:腰|足|頭|手|肩|お腹|首)(?:を痛め|が痛い|痛がひどい)|(?:痛|眠|寒|暑|だる|つら)いです|疲れ|走り回|頭痛)(?![^。！!？?]{0,3}と(?:おっしゃ|言))");

    /**
     * The resident the last two turns spoke of, written in front of a sentence that names nobody and says something of
     * somebody with an honorific verb (お昼は召し上がりませんでした after 森さんの様子です。): the model took it as "I" or "you". Only
     * with one person named in those turns, and never when the sentence speaks of the staff's work or of the speaker;
     * the passive (呼ばれました, 注意されました) is said of the staff, so される/られる are no sign. Off unless jane.jaSubjectTalk
     * (made-up conversations, 2026-12-31: 0 of 1,000+ staff sentences changed; about 6 in 10 honorific ones about the
     * resident got the name).
     */
    static String fromTalk(String ja, List<String[]> turns) {
        if (ja == null || ja.isEmpty() || turns == null || turns.isEmpty() || SOMEBODY.matcher(ja).find()) return ja;
        StringBuilder said = new StringBuilder();
        for (int i = Math.max(0, turns.size() - 2); i < turns.size(); i++) said.append(turns.get(i)[0]).append('\n');
        java.util.Set<String> names = new java.util.TreeSet<>();
        for (Matcher m = NAMED.matcher(said); m.find(); ) names.add(m.group());
        Matcher of = TALKED_OF.matcher(said);
        if (names.size() != 1 || !of.find() || KIN.matcher(said).find()) return ja;
        int from = 0;
        for (String s : ja.split("(?<=[。！!？?])")) {
            if (HONOURS.matcher(s).find()) {
                if (s.contains("？") || s.contains("?") || STAFF_OWN.matcher(s).find()) return ja;
                return ja.substring(0, from) + of.group(1) + "は" + s + ja.substring(from + s.length());
            }
            from += s.length();
        }
        return ja;
    }

    /** {@link #fromTalk} when the switch jane.jaSubjectTalk is on; {@code turns}: the conversation, oldest first ({japanese, nepali}) */
    static String withTalk(String ja, List<String[]> turns) {
        if (ja == null || turns == null || !Boolean.parseBoolean(System.getProperty("jane.jaSubjectTalk", "false"))) return ja;
        List<String> fields = new ArrayList<>(java.util.Collections.singletonList(ja));
        for (String[] t : turns) java.util.Collections.addAll(fields, t[0], t[1]);
        return fields.contains(null) ? fromTalk(ja, turns) : MagiText.pick("talk", () -> fromTalk(ja, turns), fields.toArray(new String[0]));
    }

    /**
     * {@code ja} without the question back at its end. The model read 元気です。あなたは？ as "where are you?", "who are you?" (half of 14 answers); with
     * a hint it sometimes left the question out. So it translates the rest alone, and {@link #AND_YOU} is written after its answer.
     */
    static String withoutBack(String ja) { return MagiText.pick("back", () -> withoutBackJava(ja), ja); }

    private static String withoutBackJava(String ja) {
        return Boolean.parseBoolean(System.getProperty("jane.jaSubject", "true")) ? BACK.matcher(ja).replaceFirst("") : ja;
    }

    /** the Nepali answer to such a sentence with {@link #AND_YOU} after it, once */
    static String withBack(String ne) { return MagiText.pick("withback", () -> withBackJava(ne), ne); }

    private static String withBackJava(String ne) { return ne.isEmpty() || ASKS_BACK.matcher(ne).find() ? ne : ne + " " + AND_YOU; }

    /** whether the sentence of {@code ja} around the index {@code at} names somebody other than the speaker as the one who acts */
    static boolean someoneElse(String ja, int at) {
        int from = 0;
        for (String s : ja.split("(?<=[。！!？?])")) {
            if (at < from + s.length()) return SOMEONE_ELSE.matcher(s).find();
            from += s.length();
        }
        return false;
    }

    private static boolean says(String s, boolean asked) {
        if (NOT_MINE.matcher(s).find() || WRITTEN.matcher(s).find()) return false;
        if ((asked ? LIKES_ASKED : LIKES).matcher(s).find()) return true;
        if (ONCE.matcher(s).find() && !CARE.matcher(s).find()) return true;
        return asked && !SUBJECT.matcher(s).find() && DOES.matcher(s).find();
    }
}
